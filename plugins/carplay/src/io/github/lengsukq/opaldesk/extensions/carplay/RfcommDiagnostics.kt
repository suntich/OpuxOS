package io.github.lengsukq.opaldesk.extensions.carplay

import java.io.IOException

internal enum class RfcommDialStep(val code: String) { CREATE("s"), CONNECT("c") }

/** One attempt. Export only fixed categories and bounded Android error codes, never peer data. */
internal class RfcommDiagnostics {
    private enum class Probe(val code: String) { UNAVAILABLE("u"), LISTENING("l"), SEEN("s"), FAILED("f") }

    @Volatile private var dialDetail = ""
    @Volatile private var probe = Probe.UNAVAILABLE

    fun dialFailed(step: RfcommDialStep, error: Exception, androidCode: Int?) {
        val kind = when {
            error is SecurityException -> "permission"
            androidCode != null && androidCode in 0..255 -> "bt$androidCode"
            error is IOException -> "io"
            else -> "other"
        }
        dialDetail = "_${step.code}_$kind"
    }

    fun probeListening() { probe = Probe.LISTENING }

    /** The published CarPlay UUID is only a capability announcement, not an iAP2 data path. */
    fun <T : AutoCloseable> drainProbes(accept: () -> T, isSelectedPeer: (T) -> Boolean, active: () -> Boolean) {
        try {
            while (active()) {
                val socket = accept()
                try {
                    if (active() && isSelectedPeer(socket)) probe = Probe.SEEN
                } finally {
                    runCatching { socket.close() }
                }
            }
        } catch (_: Exception) {
            if (active() && probe != Probe.SEEN) probe = Probe.FAILED
        }
    }

    fun failureCode(reason: String) = "$reason${dialDetail}_p${probe.code}"
}
