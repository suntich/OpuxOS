package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.util.Arrays
import java.util.Locale

/** Parsed RTSP/1.0 response message. */
internal data class AirPlayRtspResponse(
    val statusCode: Int,
    val reason: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    fun header(name: String): String? = headers[name.lowercase(Locale.US)]
}

/**
 * RTSP/1.0 client for AirPlay control connections.
 * Starts in plaintext for /info and /pair-*, then upgrades in-place to HAP ChaCha20-Poly1305
 * length-prefixed framing once /pair-verify or transient /pair-setup completes.
 */
internal class AirPlayRtspClient(
    private val socket: Socket,
    private val sessionId: String,
    private val clientInstance: String,
    private val timeoutMs: Int = 5_000,
) : Closeable {
    private val rawIn: InputStream = BufferedInputStream(socket.getInputStream(), 16_384)
    private val rawOut: OutputStream = BufferedOutputStream(socket.getOutputStream(), 16_384)
    private var encOut: HapEncryptedOutputStream? = null
    private var encIn: HapEncryptedInputStream? = null
    private var cseq = 0
    @Volatile private var closed = false

    init {
        socket.soTimeout = timeoutMs
    }

    @Synchronized
    fun enableEncryption(writeKey: ByteArray, readKey: ByteArray) {
        encOut?.close()
        encIn?.close()
        encOut = HapEncryptedOutputStream(rawOut, writeKey)
        encIn = HapEncryptedInputStream(rawIn, readKey)
    }

    @Synchronized
    @Throws(IOException::class)
    fun request(
        method: String,
        uri: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray = ByteArray(0),
        contentType: String? = null,
    ): AirPlayRtspResponse {
        if (closed) throw IOException("RTSP client closed")
        cseq++
        val sb = StringBuilder(256)
        sb.append(method).append(' ').append(uri).append(" RTSP/1.0\r\n")
        sb.append("CSeq: ").append(cseq).append("\r\n")
        sb.append("User-Agent: AirPlay/550.10\r\n")
        sb.append("X-Apple-Session-ID: ").append(sessionId).append("\r\n")
        sb.append("DACP-ID: ").append(clientInstance).append("\r\n")
        sb.append("Active-Remote: 1986535575\r\n")
        for ((k, v) in headers) {
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        if (contentType != null) {
            sb.append("Content-Type: ").append(contentType).append("\r\n")
        }
        if (body.isNotEmpty() || contentType != null) {
            sb.append("Content-Length: ").append(body.size).append("\r\n")
        }
        sb.append("\r\n")
        val headerBytes = sb.toString().toByteArray(StandardCharsets.US_ASCII)
        val out = encOut ?: rawOut
        out.write(headerBytes)
        if (body.isNotEmpty()) out.write(body)
        out.flush()
        return readResponse(encIn ?: rawIn)
    }

    fun postTlv(path: String, payload: ByteArray, extraHeaders: Map<String, String> = emptyMap()): AirPlayRtspResponse =
        request("POST", path, extraHeaders, payload, "application/octet-stream")

    fun postPlist(path: String, root: Map<String, Any?>, extraHeaders: Map<String, String> = emptyMap()): AirPlayRtspResponse =
        request("POST", path, extraHeaders, BinaryPlist.encode(root), "application/x-apple-binary-plist")

    fun setupPlist(uri: String, root: Map<String, Any?>): AirPlayRtspResponse =
        request("SETUP", uri, emptyMap(), BinaryPlist.encode(root), "application/x-apple-binary-plist")

    fun getInfo(): AirPlayRtspResponse =
        request("GET", "/info", mapOf("X-Apple-ProtocolVersion" to "1"))

    fun record(uri: String): AirPlayRtspResponse = request("RECORD", uri)

    fun feedback(): AirPlayRtspResponse = request("POST", "/feedback")

    fun teardown(uri: String, body: Map<String, Any?>? = null): AirPlayRtspResponse =
        if (body == null) request("TEARDOWN", uri)
        else request("TEARDOWN", uri, emptyMap(), BinaryPlist.encode(body), "application/x-apple-binary-plist")

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { encOut?.close() }
        runCatching { encIn?.close() }
        runCatching { socket.close() }
    }

    companion object {
        private const val MAX_HEADER_BYTES = 16_384
        private const val MAX_BODY_BYTES = 2 * 1024 * 1024

        @Throws(IOException::class)
        internal fun readResponse(input: InputStream): AirPlayRtspResponse {
            val headerBlock = readHeaderBlock(input)
            val lines = headerBlock.split("\r\n")
            if (lines.isEmpty()) throw IOException("Empty RTSP response")
            val statusParts = lines[0].split(' ', limit = 3)
            if (statusParts.size < 2 || (!statusParts[0].startsWith("RTSP/") && !statusParts[0].startsWith("HTTP/"))) {
                throw IOException("Invalid RTSP status line: ${lines[0]}")
            }
            val code = statusParts[1].toIntOrNull() ?: throw IOException("Invalid RTSP status code: ${lines[0]}")
            val reason = statusParts.getOrElse(2) { "" }
            val headers = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                throw IOException("Invalid RTSP Content-Length: $contentLength")
            }
            val body = ByteArray(contentLength)
            if (contentLength > 0) readFully(input, body, 0, contentLength)
            return AirPlayRtspResponse(code, reason, headers, body)
        }

        private fun readHeaderBlock(input: InputStream): String {
            val buf = ByteArrayOutputStream(512)
            var matched = 0
            while (buf.size() < MAX_HEADER_BYTES) {
                val b = input.read()
                if (b < 0) throw EOFException("RTSP peer closed connection")
                buf.write(b)
                matched = when {
                    matched == 0 && b == '\r'.code -> 1
                    matched == 1 && b == '\n'.code -> 2
                    matched == 2 && b == '\r'.code -> 3
                    matched == 3 && b == '\n'.code -> 4
                    b == '\r'.code -> 1
                    else -> 0
                }
                if (matched == 4) {
                    val raw = buf.toByteArray()
                    return String(raw, 0, raw.size - 4, StandardCharsets.US_ASCII)
                }
            }
            throw IOException("RTSP header exceeded $MAX_HEADER_BYTES bytes")
        }

        internal fun readFully(input: InputStream, dest: ByteArray, offset: Int, length: Int) {
            var pos = offset
            val end = offset + length
            while (pos < end) {
                val read = input.read(dest, pos, end - pos)
                if (read < 0) throw EOFException("Unexpected EOF while reading $length bytes")
                pos += read
            }
        }
    }
}

/** HAP ChaCha20-Poly1305 encrypted control stream writer (max 1024-byte blocks). */
internal class HapEncryptedOutputStream(
    private val downstream: OutputStream,
    key: ByteArray,
) : OutputStream() {
    private val keyCopy = key.clone()
    private var counter = 0L
    private val single = ByteArray(1)

    override fun write(b: Int) {
        single[0] = b.toByte()
        write(single, 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var pos = off
        var remaining = len
        while (remaining > 0) {
            val chunk = minOf(remaining, BLOCK_LIMIT)
            val aad = byteArrayOf((chunk and 0xFF).toByte(), ((chunk ushr 8) and 0xFF).toByte())
            val plain = b.copyOfRange(pos, pos + chunk)
            val sealed = try {
                AirPlayCrypto.chachaSeal(keyCopy, AirPlayCrypto.nonce64(counter++), plain, aad)
            } catch (e: GeneralSecurityException) {
                throw IOException("HAP control encryption failed", e)
            }
            downstream.write(aad)
            downstream.write(sealed)
            pos += chunk
            remaining -= chunk
        }
    }

    override fun flush() = downstream.flush()

    override fun close() {
        Arrays.fill(keyCopy, 0)
    }

    companion object {
        private const val BLOCK_LIMIT = 1024
    }
}

/** HAP ChaCha20-Poly1305 encrypted control stream reader. */
internal class HapEncryptedInputStream(
    private val upstream: InputStream,
    key: ByteArray,
) : InputStream() {
    private val keyCopy = key.clone()
    private var counter = 0L
    private var buffer = ByteArray(0)
    private var offset = 0

    override fun read(): Int {
        if (!ensureBuffered()) return -1
        return buffer[offset++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!ensureBuffered()) return -1
        val toCopy = minOf(len, buffer.size - offset)
        System.arraycopy(buffer, offset, b, off, toCopy)
        offset += toCopy
        return toCopy
    }

    private fun ensureBuffered(): Boolean {
        if (offset < buffer.size) return true
        val lenBytes = ByteArray(2)
        val first = upstream.read()
        if (first < 0) return false
        lenBytes[0] = first.toByte()
        val second = upstream.read()
        if (second < 0) throw EOFException("Truncated HAP encrypted length header")
        lenBytes[1] = second.toByte()
        val blockLen = (lenBytes[0].toInt() and 0xFF) or ((lenBytes[1].toInt() and 0xFF) shl 8)
        if (blockLen <= 0 || blockLen > 2048) throw IOException("Invalid HAP block length $blockLen")
        val cipherAndTag = ByteArray(blockLen + 16)
        AirPlayRtspClient.readFully(upstream, cipherAndTag, 0, cipherAndTag.size)
        buffer = try {
            AirPlayCrypto.chachaOpen(keyCopy, AirPlayCrypto.nonce64(counter++), cipherAndTag, lenBytes)
        } catch (e: GeneralSecurityException) {
            throw IOException("HAP control decryption failed", e)
        }
        offset = 0
        return true
    }

    override fun close() {
        Arrays.fill(keyCopy, 0)
    }
}
