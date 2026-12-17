package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.util.Arrays
import java.util.concurrent.atomic.AtomicBoolean

/**
 * UDP NTP timing responder for AirPlay mirroring sessions.
 * Answers 32-byte timing requests (payload type 0xD2) with 32-byte timing replies (0xD3)
 * carrying 64-bit NTP 32.32 timestamps.
 */
internal class AirPlayTimingServer(
    private val allowedPeer: InetAddress? = null,
    private val socketFactory: () -> DatagramSocket = { DatagramSocket(0) },
) : Closeable {
    private val running = AtomicBoolean(false)
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var thread: Thread? = null

    val port: Int
        get() = socket?.localPort ?: 0

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return false
        return try {
            val s = socketFactory()
            s.soTimeout = 1000
            socket = s
            thread = Thread({ serveLoop(s) }, "airplay-timing").apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: IOException) {
            running.set(false)
            false
        }
    }

    private fun serveLoop(s: DatagramSocket) {
        val buf = ByteArray(64)
        val packet = DatagramPacket(buf, buf.size)
        while (running.get()) {
            try {
                packet.length = buf.size
                s.receive(packet)
                if (allowedPeer != null && packet.address != allowedPeer) continue
                if (packet.length < 32) continue
                val receiveNtp = currentNtpTimestamp()
                val reply = buildTimingReply(buf, receiveNtp, currentNtpTimestamp()) ?: continue
                s.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
            } catch (_: IOException) {
                // Socket timeout or closed
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        thread?.interrupt()
        thread = null
    }

    companion object {
        private const val NTP_EPOCH_OFFSET_SECS = 2_208_988_800L

        internal fun currentNtpTimestamp(nowMs: Long = System.currentTimeMillis()): Long {
            val secs = (nowMs / 1000L) + NTP_EPOCH_OFFSET_SECS
            val frac = ((nowMs % 1000L) shl 32) / 1000L
            return (secs shl 32) or (frac and 0xFFFF_FFFFL)
        }

        internal fun buildTimingReply(request: ByteArray, receiveNtp: Long, transmitNtp: Long): ByteArray? {
            if (request.size < 32) return null
            val payloadType = request[1].toInt() and 0x7F
            if (payloadType != 0x52) return null // 0xD2 & 0x7F == 0x52
            val out = ByteArray(32)
            out[0] = 0x80.toByte()
            out[1] = 0xD3.toByte()
            out[2] = request[2]
            out[3] = request[3]
            // Copy client transmit timestamp (24..31) into reference timestamp (8..15)
            System.arraycopy(request, 24, out, 8, 8)
            val bb = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
            bb.putLong(16, receiveNtp)
            bb.putLong(24, transmitNtp)
            return out
        }
    }
}

/**
 * UDP AirPlay type-100 48 kHz 16-bit stereo PCM RTP audio sender.
 * Only available with a pairing-derived encryption key.
 */
internal class AirPlayAudioSender(
    private val peer: InetAddress,
    private val remotePort: Int,
    audioKey: ByteArray,
    socketFactory: () -> DatagramSocket = { DatagramSocket(0) },
) : Closeable {
    private val socket: DatagramSocket = socketFactory()
    private val keyCopy: ByteArray = audioKey.clone()
    private val closed = AtomicBoolean(false)
    private var seq = 0
    private var timestamp = 0L
    private var ssrc = 0x4F50414C // "OPAL"
    private var nonceCounter = 0L

    val localPort: Int get() = socket.localPort

    fun sendPcm(pcm: ByteArray, length: Int): Boolean {
        if (closed.get() || length <= 0 || length > pcm.size) return false
        // Split into 352-frame (1408-byte) chunks for AirPlay RTP compatibility
        var offset = 0
        while (offset < length && !closed.get()) {
            val chunk = minOf(length - offset, CHUNK_BYTES)
            val packet = buildRtpPacket(pcm, offset, chunk)
            try {
                socket.send(DatagramPacket(packet, packet.size, peer, remotePort))
            } catch (_: IOException) {
                return false
            }
            offset += chunk
        }
        return true
    }

    internal fun buildRtpPacket(pcm: ByteArray, offset: Int, length: Int): ByteArray {
        val header = ByteArray(12)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        header[0] = 0x80.toByte()
        header[1] = 0x60.toByte() // dynamic payload type 96 (L16)
        bb.putShort(2, (seq++ and 0xFFFF).toShort())
        bb.putInt(4, (timestamp and 0xFFFF_FFFFL).toInt())
        bb.putInt(8, ssrc)
        val frames = length / 4
        timestamp += frames

        val payload = pcm.copyOfRange(offset, offset + length)
        val key = keyCopy
        val aad = header.copyOfRange(4, 12)
        val nonce = AirPlayCrypto.nonce64(nonceCounter++)
        val sealed = try {
            AirPlayCrypto.chachaSeal(key, nonce, payload, aad)
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException("Audio ChaCha20 encryption failed", e)
        }
        val out = ByteArray(header.size + sealed.size + 8)
        System.arraycopy(header, 0, out, 0, header.size)
        System.arraycopy(sealed, 0, out, header.size, sealed.size)
        System.arraycopy(nonce, 4, out, header.size + sealed.size, 8)
        return out
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        Arrays.fill(keyCopy, 0)
        runCatching { socket.close() }
    }

    companion object {
        private const val CHUNK_BYTES = 352 * 4 // 352 stereo 16-bit frames
    }
}
