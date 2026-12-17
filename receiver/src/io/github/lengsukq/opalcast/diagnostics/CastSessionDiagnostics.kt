package io.github.lengsukq.opalcast.diagnostics

import java.util.ArrayDeque

internal enum class CastSessionPhase { CONNECTING, APPROVAL, AUTHENTICATED }
internal enum class CastSessionEnd { PEER_EOF, LOCAL_STOP, DESKTOP_ENDED, AUTH_REJECTED, TIMEOUT, TLS, IO, UNEXPECTED }

/** Stores only enumerated states, with no network, credential, or payload data. */
internal class CastSessionDiagnostics {
    private val entries = ArrayDeque<String>()

    @Synchronized
    fun record(phase: CastSessionPhase, end: CastSessionEnd, udp: Boolean, elapsedMs: Long) {
        if (entries.size == 20) entries.removeFirst()
        entries.addLast("OpalCastSession: phase=$phase end=$end udp=$udp elapsedMs=$elapsedMs")
    }

    @Synchronized
    fun snapshot(): List<String> = entries.toList()

    companion object {
        val recent = CastSessionDiagnostics()
    }
}

internal class CastSessionTrace(private val startMs: Long) {
    private var phase = CastSessionPhase.CONNECTING
    private var end = CastSessionEnd.PEER_EOF

    fun waitingForApproval() { phase = CastSessionPhase.APPROVAL }

    fun authResult(status: Byte?) {
        when (status?.toInt()) {
            null -> Unit
            0 -> end = CastSessionEnd.AUTH_REJECTED
            else -> phase = CastSessionPhase.AUTHENTICATED
        }
    }

    fun failed(error: Throwable): String {
        if (end != CastSessionEnd.AUTH_REJECTED) {
            end = when (error) {
                is java.net.SocketTimeoutException -> CastSessionEnd.TIMEOUT
                is javax.net.ssl.SSLException -> CastSessionEnd.TLS
                is java.io.IOException -> CastSessionEnd.IO
                else -> CastSessionEnd.UNEXPECTED
            }
        }
        return "Cast session error: phase=$phase end=$end"
    }

    fun finish(desktopEnded: Boolean, localStop: Boolean, udp: Boolean, nowMs: Long) {
        val cause = when {
            desktopEnded -> CastSessionEnd.DESKTOP_ENDED
            end == CastSessionEnd.AUTH_REJECTED -> end
            localStop -> CastSessionEnd.LOCAL_STOP
            else -> end
        }
        CastSessionDiagnostics.recent.record(phase, cause, udp, nowMs - startMs)
    }
}
