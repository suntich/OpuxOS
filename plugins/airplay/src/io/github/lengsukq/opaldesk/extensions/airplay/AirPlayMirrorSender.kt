package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.util.Arrays
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AirPlay screen mirroring TCP video stream sender.
 * Frames H.264 Annex-B bitstreams into 128-byte AirPlay mirroring packets (avcC config + AVCC frames),
 * patches SPS level_idc >= 4.0 when needed, supports ChaCha20-Poly1305 and AES-128-CTR
 * modes, and sends 1-second keepAlive packets with rolling stats.
 */
internal class AirPlayMirrorSender(
    private val socket: Socket,
    private val width: Int,
    private val height: Int,
    private val cipherMode: CipherMode,
    private val onFailure: () -> Unit = {},
) : Closeable {

    sealed class CipherMode {
        class ChaCha20(val key: ByteArray) : CipherMode()
        class AesCtr(val key: ByteArray, val iv: ByteArray) : CipherMode()
    }

    private val out: OutputStream = BufferedOutputStream(socket.getOutputStream(), 131_072)
    private val closed = AtomicBoolean(false)
    private val framesSent = AtomicLong(0)
    private val bytesSent = AtomicLong(0)
    private val keepAliveExec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "airplay-video-ka").apply { isDaemon = true }
    }

    private var chachaCounter = 0L
    private var aesCipher: Cipher? = null
    private var configSent = false
    private var lastSps: ByteArray? = null
    private var lastPps: ByteArray? = null

    init {
        socket.tcpNoDelay = true
        if (cipherMode is CipherMode.AesCtr) {
            aesCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(cipherMode.key, "AES"), IvParameterSpec(cipherMode.iv))
            }
        }
        keepAliveExec.scheduleWithFixedDelay({ sendKeepAliveSafe() }, 1, 1, TimeUnit.SECONDS)
    }

    val totalFrames: Long get() = framesSent.get()
    val totalBytes: Long get() = bytesSent.get()

    @Synchronized
    fun sendAnnexBFrame(annexB: ByteArray, length: Int, keyFrame: Boolean, ptsUs: Long): Boolean {
        if (closed.get() || length <= 0 || length > annexB.size) return false
        val nals = parseAnnexBNals(annexB, length)
        if (nals.isEmpty()) return false

        var sps: ByteArray? = null
        var pps: ByteArray? = null
        val vclNals = ArrayList<ByteArray>(nals.size)
        for (nal in nals) {
            if (nal.isEmpty()) continue
            when (nal[0].toInt() and 0x1F) {
                7 -> sps = patchSpsLevel(nal)
                8 -> pps = nal
                else -> vclNals.add(nal)
            }
        }

        if (sps != null) lastSps = sps
        if (pps != null) lastPps = pps

        try {
            val activeSps = lastSps
            val activePps = lastPps
            if ((sps != null || pps != null || !configSent) && activeSps != null && activePps != null) {
                val avcc = buildAvcC(activeSps, activePps)
                writePacket(opcode = OPCODE_CONFIG, payload = avcc, ptsUs = ptsUs, encrypt = false)
                configSent = true
            }
            if (!configSent || vclNals.isEmpty()) return true
            val body = packAvccNals(vclNals)
            writePacket(opcode = OPCODE_FRAME, payload = body, ptsUs = ptsUs, encrypt = true)
            framesSent.incrementAndGet()
            bytesSent.addAndGet(body.size.toLong())
            return true
        } catch (_: IOException) {
            fail()
            return false
        } catch (_: GeneralSecurityException) {
            fail()
            return false
        }
    }

    @Synchronized
    private fun sendKeepAliveSafe() {
        if (closed.get()) return
        try {
            val stats = buildKeepAliveStats(framesSent.get(), bytesSent.get())
            writePacket(opcode = OPCODE_KEEPALIVE_STATS, payload = stats, ptsUs = 0L, encrypt = false)
        } catch (_: IOException) {
            fail()
        } catch (_: GeneralSecurityException) {
            fail()
        }
    }

    private fun writePacket(opcode: Int, payload: ByteArray, ptsUs: Long, encrypt: Boolean) {
        val ntp = if (ptsUs > 0L) microsToNtp(ptsUs) else AirPlayTimingServer.currentNtpTimestamp()
        val header = buildHeader(
            bodyLength = payload.size,
            opcode = opcode,
            encrypted = encrypt && cipherMode is CipherMode.ChaCha20,
            ntpTimestamp = ntp,
            width = if (opcode == OPCODE_CONFIG) width else 0,
            height = if (opcode == OPCODE_CONFIG) height else 0,
        )
        when {
            !encrypt -> {
                out.write(header)
                if (payload.isNotEmpty()) out.write(payload)
            }
            cipherMode is CipherMode.ChaCha20 -> {
                val sealed = AirPlayCrypto.chachaSeal(
                    key = cipherMode.key,
                    nonce = AirPlayCrypto.nonce64(chachaCounter++),
                    plaintext = payload,
                    aad = header,
                )
                out.write(header)
                out.write(sealed)
            }
            cipherMode is CipherMode.AesCtr -> {
                val cipher = checkNotNull(aesCipher)
                val encrypted = cipher.update(payload) ?: ByteArray(0)
                out.write(header)
                if (encrypted.isNotEmpty()) out.write(encrypted)
            }
        }
        out.flush()
    }

    private fun fail() {
        close()
        onFailure()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        keepAliveExec.shutdownNow()
        when (cipherMode) {
            is CipherMode.ChaCha20 -> Arrays.fill(cipherMode.key, 0)
            is CipherMode.AesCtr -> {
                Arrays.fill(cipherMode.key, 0)
                Arrays.fill(cipherMode.iv, 0)
            }
        }
        runCatching { socket.close() }
    }

    companion object {
        const val HEADER_SIZE = 128
        const val OPCODE_FRAME = 0
        const val OPCODE_CONFIG = 1
        const val OPCODE_KEEPALIVE = 2
        const val OPCODE_KEEPALIVE_STATS = 5
        const val FLAG_ENCRYPTED = 0x04

        internal fun buildHeader(
            bodyLength: Int,
            opcode: Int,
            encrypted: Boolean,
            ntpTimestamp: Long,
            width: Int = 0,
            height: Int = 0,
        ): ByteArray {
            val header = ByteArray(HEADER_SIZE)
            val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            bb.putInt(0, bodyLength)
            bb.putShort(4, opcode.toShort())
            bb.putShort(6, if (encrypted) FLAG_ENCRYPTED.toShort() else 0)
            bb.putLong(8, ntpTimestamp)
            if (opcode == OPCODE_CONFIG && width > 0 && height > 0) {
                bb.putFloat(16, width.toFloat())
                bb.putFloat(20, height.toFloat())
                bb.putFloat(40, width.toFloat())
                bb.putFloat(44, height.toFloat())
            }
            return header
        }

        internal fun buildKeepAliveStats(frames: Long, bytes: Long): ByteArray {
            val buf = ByteArray(16)
            val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
            bb.putLong(0, frames)
            bb.putLong(8, bytes)
            return buf
        }

        internal fun microsToNtp(ptsUs: Long): Long {
            val secs = ptsUs / 1_000_000L
            val remUs = ptsUs % 1_000_000L
            val frac = (remUs shl 32) / 1_000_000L
            return (secs shl 32) or (frac and 0xFFFF_FFFFL)
        }

        /** Splits an H.264 Annex-B byte buffer into raw NAL units (without start codes). */
        internal fun parseAnnexBNals(data: ByteArray, length: Int = data.size): List<ByteArray> {
            val nals = ArrayList<ByteArray>()
            var i = 0
            var nalStart = -1
            while (i < length) {
                val startCodeLen = startCodeLengthAt(data, i, length)
                if (startCodeLen > 0) {
                    if (nalStart >= 0 && i > nalStart) {
                        nals.add(data.copyOfRange(nalStart, i))
                    }
                    i += startCodeLen
                    nalStart = i
                } else {
                    i++
                }
            }
            if (nalStart >= 0 && length > nalStart) {
                nals.add(data.copyOfRange(nalStart, length))
            } else if (nalStart < 0 && length > 0) {
                // Already a single raw NAL without start code
                nals.add(data.copyOfRange(0, length))
            }
            return nals
        }

        private fun startCodeLengthAt(data: ByteArray, pos: Int, limit: Int): Int {
            if (pos + 3 <= limit && data[pos] == 0.toByte() && data[pos + 1] == 0.toByte()) {
                if (data[pos + 2] == 1.toByte()) return 3
                if (pos + 4 <= limit && data[pos + 2] == 0.toByte() && data[pos + 3] == 1.toByte()) return 4
            }
            return 0
        }

        /** Ensures SPS level_idc >= 40 (Level 4.0) for Apple TV / AirPlay receiver decoder compatibility. */
        internal fun patchSpsLevel(sps: ByteArray): ByteArray {
            if (sps.size < 4 || (sps[0].toInt() and 0x1F) != 7) return sps
            val level = sps[3].toInt() and 0xFF
            if (level >= 40) return sps
            val copy = sps.clone()
            copy[3] = 40.toByte()
            return copy
        }

        /** Builds an ISO/IEC 14496-15 AVCDecoderConfigurationRecord (avcC) from raw SPS and PPS NALs. */
        internal fun buildAvcC(sps: ByteArray, pps: ByteArray): ByteArray {
            require(sps.size >= 4 && pps.isNotEmpty()) { "Invalid SPS/PPS for avcC" }
            val out = ByteArrayOutputStream(11 + sps.size + pps.size)
            out.write(1) // configurationVersion
            out.write(sps[1].toInt() and 0xFF) // AVCProfileIndication
            out.write(sps[2].toInt() and 0xFF) // profile_compatibility
            out.write(sps[3].toInt() and 0xFF) // AVCLevelIndication
            out.write(0xFF) // lengthSizeMinusOne = 3 (4-byte NAL length)
            out.write(0xE1) // numOfSequenceParameterSets = 1
            out.write((sps.size ushr 8) and 0xFF)
            out.write(sps.size and 0xFF)
            out.write(sps)
            out.write(1) // numOfPictureParameterSets = 1
            out.write((pps.size ushr 8) and 0xFF)
            out.write(pps.size and 0xFF)
            out.write(pps)
            return out.toByteArray()
        }

        /** Packs raw NAL units with 4-byte big-endian AVCC length prefixes. */
        internal fun packAvccNals(nals: List<ByteArray>): ByteArray {
            val total = nals.sumOf { 4 + it.size }
            val out = ByteArray(total)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
            var pos = 0
            for (nal in nals) {
                bb.putInt(pos, nal.size)
                pos += 4
                System.arraycopy(nal, 0, out, pos, nal.size)
                pos += nal.size
            }
            return out
        }
    }
}
