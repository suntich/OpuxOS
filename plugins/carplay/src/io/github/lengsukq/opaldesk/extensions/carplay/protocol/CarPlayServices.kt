package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Android's legacy NSD resolver permits one outstanding request. Retain a bounded set of
 * other discoveries while that request is running; service names never determine trust. */
internal class CarPlayServices<T>(
    private val resolve: (T, (Int?) -> Unit) -> Unit,
) : AutoCloseable {
    private class Candidate<T>(val name: String, val info: T, var lost: Boolean = false)
    private val pending = linkedMapOf<String, Candidate<T>>()
    private var active: Candidate<T>? = null
    private val resolved = CompletableFuture<Int>()
    @Volatile private var closed = false

    @Synchronized fun offer(name: String, info: T) {
        if (resolved.isDone || (active?.name == name && active?.lost == false)) return
        if (pending.size < MAX_PENDING) pending[name] = Candidate(name, info)
        next()
    }

    @Synchronized fun lost(name: String) {
        pending.remove(name)
        active?.takeIf { it.name == name }?.lost = true
    }

    private fun next() {
        if (active != null || resolved.isDone) return
        val request = pending.values.firstOrNull() ?: return
        pending.remove(request.name)
        active = request
        try {
            resolve(request.info) { finish(request, it) }
        } catch (_: RuntimeException) {
            finish(request, null)
        }
    }

    @Synchronized private fun finish(request: Candidate<T>, port: Int?) {
        if (request !== active || resolved.isDone) return
        active = null
        if (!request.lost && port != null && port in 1024..65535) {
            pending.clear()
            resolved.complete(port)
        } else next()
    }

    /** Control invitations and registration failures do not announce a port. Wait for the
     * actual iAP2 or peer-scoped mDNS result, never use an unrelated service as the peer. */
    fun port(announced: CompletableFuture<Int>, fallback: String?, timeoutMs: Long = 5000): Int? {
        try {
            CompletableFuture.anyOf(announced, resolved).get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            // Only after the discovery window expires may we use the manually configured port.
        }
        if (closed) return null
        val manual = fallback?.trim().orEmpty().ifBlank { "5000" }
        return announced.getNow(0).takeIf { it in 1024..65535 }
            ?: resolved.getNow(0).takeIf { it in 1024..65535 }
            ?: manual.toIntOrNull()?.takeIf { it in 1024..65535 }
    }

    @Synchronized override fun close() {
        closed = true
        active = null
        pending.clear()
        resolved.complete(0)
    }

    private companion object {
        const val MAX_PENDING = 16
    }
}
