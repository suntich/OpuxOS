package io.github.lengsukq.opaldesk.cast

import android.annotation.SuppressLint
import io.github.lengsukq.opaldesk.net.Ipv6TlsPinStore
import java.io.OutputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import io.github.lengsukq.opaldesk.cast.OpalCastPeerClient.Companion.MAX_TX_BATCH
import io.github.lengsukq.opaldesk.cast.OpalCastPeerClient.Companion.TYPE_REQUEST_IDR
import io.github.lengsukq.opaldesk.cast.OpalCastPeerClient.Companion.TYPE_PING
import io.github.lengsukq.opaldesk.cast.OpalCastPeerClient.Companion.safeUptimeMillis
import io.github.lengsukq.opaldesk.cast.OpalCastPeerClient.Companion.openConnectedTlsSocket

@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
internal fun OpalCastPeerClient.openTlsSocket(): Pair<SSLSocket, String> {
    val trustAll = arrayOf<TrustManager>(
        object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        },
    )
    val ctx = SSLContext.getInstance("TLS")
    ctx.init(null, trustAll, SecureRandom())
    val ssl = openConnectedTlsSocket(
        sslSocketFactory = ctx.socketFactory,
        targetHost = host,
        targetPort = port,
        boundSocketFactory = targetNetwork?.socketFactory,
        targetAddress = Ipv6TlsPinStore.resolveEnrolledDomainEndpoint(pinContext, host, port),
    )
    try {
        ssl.soTimeout = 10_000
        ssl.startHandshake()
        val peerCert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
        val fp = if (peerCert != null) frameCodec.sha256Hex(peerCert.encoded) else ""
        if (usbAdbFingerprint.isNotEmpty() && (host != "127.0.0.1" ||
                !io.github.lengsukq.opaldesk.net.UsbAdbReceiverLaunch.validSecret(usbAdbSecret) ||
                !io.github.lengsukq.opaldesk.net.UsbAdbReceiverLaunch.validFingerprint(usbAdbFingerprint) ||
                !usbAdbFingerprint.equals(fp, ignoreCase = true))) {
            throw javax.net.ssl.SSLHandshakeException("USB sender certificate mismatch")
        }
        effectiveAuthToken = if (usbAdbFingerprint.isNotEmpty()) "" else
            Ipv6TlsPinStore.validateBeforeAuth(pinContext, host, ssl, fp, savedAuthToken)
        ssl.soTimeout = 70_000
        return ssl to fp
    } catch (t: Throwable) {
        try { ssl.close() } catch (_: Throwable) {}
        throw t
    }
}


internal fun OpalCastPeerClient.sendLoop(out: OutputStream) {
    var lastPingMs = safeUptimeMillis()
    var pingSeq = 1L
    val rawBatch = ArrayList<OpalPeerUplinkFrame>(MAX_TX_BATCH)
    val coalescedBatch = ArrayList<OpalPeerUplinkFrame>(MAX_TX_BATCH)
    val pingPayload = ByteArray(8)
    try {
        while (running.get() && !closed.get()) {
            val first = outQueue.poll(1000L, TimeUnit.MILLISECONDS)
            var wroteAny = false
            coalescedBatch.clear()
            if (first != null) {
                rawBatch.clear()
                rawBatch.add(first)
                outQueue.drainTo(rawBatch, MAX_TX_BATCH - 1)
                OpalPeerUplinkCoalescer.coalesceBatch(rawBatch, coalescedBatch)
                for (i in 0 until coalescedBatch.size) {
                    val pkt = coalescedBatch[i]
                    frameCodec.writeFrame(out, pkt.type, pkt.flags, pkt.tsUs, pkt.payload)
                }
                wroteAny = true
            }
            val now = safeUptimeMillis()
            // Control request bypasses the bounded input queue; VIDEO_CONFIG acknowledges it.
            if (!stopping.get()) when (av1FallbackRetry.poll(now)) {
                io.github.lengsukq.opaldesk.net.Av1FallbackRetry.Action.SEND -> {
                    frameCodec.writeFrame(out, TYPE_REQUEST_IDR,
                        io.github.lengsukq.opaldesk.net.Av1DecoderCapabilities.DOWNGRADE_FLAG, now * 1000L, ByteArray(0))
                    wroteAny = true
                }
                io.github.lengsukq.opaldesk.net.Av1FallbackRetry.Action.TIMEOUT -> {
                    listener.onError("AV1 codec downgrade timed out")
                    runCatching { socket?.close() }
                    runCatching { usbPipe?.close() }
                    break
                }
                else -> Unit
            }
            val idleMs = now - lastRxActivityMs.get()
            val pingIntervalMs = if (idleMs >= 3_500L) 4_000L else 10_000L
            if (now - lastPingMs >= pingIntervalMs && !stopping.get()) {
                lastPingMs = now
                val id = pingSeq++
                pingPayload[0] = ((id ushr 56) and 0xFF).toByte()
                pingPayload[1] = ((id ushr 48) and 0xFF).toByte()
                pingPayload[2] = ((id ushr 40) and 0xFF).toByte()
                pingPayload[3] = ((id ushr 32) and 0xFF).toByte()
                pingPayload[4] = ((id ushr 24) and 0xFF).toByte()
                pingPayload[5] = ((id ushr 16) and 0xFF).toByte()
                pingPayload[6] = ((id ushr 8) and 0xFF).toByte()
                pingPayload[7] = (id and 0xFF).toByte()
                frameCodec.writeFrame(out, TYPE_PING, 0, now * 1000L, pingPayload)
                wroteAny = true
            }
            if (wroteAny) {
                out.flush()
                for (i in 0 until coalescedBatch.size) {
                    coalescedBatch[i].onFlushed?.invoke()
                }
            }
        }
    } catch (_: Throwable) {
    } finally {
        for (i in 0 until coalescedBatch.size) {
            coalescedBatch[i].onFlushed?.invoke()
        }
        while (true) {
            val pending = outQueue.poll() ?: break
            pending.onFlushed?.invoke()
        }
    }
}
