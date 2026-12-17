package io.github.lengsukq.opalcast.net

import android.annotation.SuppressLint
import io.github.lengsukq.opaldesk.net.Ipv6TlsPinStore
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import io.github.lengsukq.opalcast.policy.UplinkCoalescer
import io.github.lengsukq.opalcast.policy.UplinkFrame
import java.io.OutputStream
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import io.github.lengsukq.opalcast.net.OpalCastClient.Companion.MAX_TX_BATCH
import io.github.lengsukq.opalcast.net.OpalCastClient.Companion.safeUptimeMillis
import io.github.lengsukq.opalcast.net.OpalCastClient.Companion.openConnectedTlsSocket

@SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
internal fun OpalCastClient.openTlsSocket(): Pair<SSLSocket, String> {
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
        val secureProtocols = ReceiverPolicy.filterSecureTlsProtocols(ssl.supportedProtocols)
        if (secureProtocols.isNotEmpty()) ssl.enabledProtocols = secureProtocols
        ssl.soTimeout = 10_000
        ssl.startHandshake()
        val peerCert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
        val fp = if (peerCert != null) OpalCastWireCodec.sha256Hex(peerCert.encoded) else ""
        if (usbAdbFingerprint.isNotEmpty() && (host != "127.0.0.1" ||
                !io.github.lengsukq.opaldesk.net.UsbAdbReceiverLaunch.validSecret(usbAdbSecret) ||
                !io.github.lengsukq.opaldesk.net.UsbAdbReceiverLaunch.validFingerprint(usbAdbFingerprint) ||
                !usbAdbFingerprint.equals(fp, ignoreCase = true))) {
            throw javax.net.ssl.SSLHandshakeException("USB sender certificate mismatch")
        }
        if (expectedDeviceFingerprint.isNotBlank() && !expectedDeviceFingerprint.equals(fp, ignoreCase = true)) {
            val message = "Device certificate mismatch"
            listener.onAuthenticationRejected(message)
            throw javax.net.ssl.SSLHandshakeException(message)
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


internal fun OpalCastClient.sendLoop(out: OutputStream) {
    var lastPingMs = safeUptimeMillis()
    var pingSeq = 1L
    val rawBatch = ArrayList<UplinkFrame>(MAX_TX_BATCH)
    val coalescedBatch = ArrayList<UplinkFrame>(MAX_TX_BATCH)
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
                UplinkCoalescer.coalesceBatch(rawBatch, coalescedBatch)
                for (i in 0 until coalescedBatch.size) {
                    val pkt = coalescedBatch[i]
                    wireCodec.writeFrame(out, pkt.type, pkt.flags, pkt.tsUs, pkt.payload)
                }
                wroteAny = true
            }
            val now = safeUptimeMillis()
            // Control request bypasses the bounded input queue; VIDEO_CONFIG acknowledges it.
            if (!stopping.get()) when (av1FallbackRetry.poll(now)) {
                io.github.lengsukq.opaldesk.net.Av1FallbackRetry.Action.SEND -> {
                    wireCodec.writeFrame(out, OpalCastWireCodec.TYPE_REQUEST_IDR,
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
                OpalCastWireCodec.writePingId(pingPayload, id)
                wireCodec.writeFrame(out, OpalCastWireCodec.TYPE_PING, 0, now * 1000L, pingPayload)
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
