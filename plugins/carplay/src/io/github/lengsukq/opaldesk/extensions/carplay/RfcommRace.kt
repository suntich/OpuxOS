package io.github.lengsukq.opaldesk.extensions.carplay

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class RfcommTimeout(val code: String) : TimeoutException()

/** A phone can dial the receiver or accept its callback. Keep the surviving path active. */
internal class RfcommRace<T : AutoCloseable> {
    private val result = CompletableFuture<T>()
    private var dialFailed = false
    private var listenFailed = false

    val finished get() = result.isDone

    fun connected(socket: T) {
        if (!result.complete(socket)) runCatching { socket.close() }
    }

    @Synchronized fun incomingFailed(error: Throwable) {
        listenFailed = true
        if (dialFailed) result.completeExceptionally(error)
    }

    @Synchronized fun outgoingFailed(error: Throwable) {
        dialFailed = true
        if (listenFailed) result.completeExceptionally(error)
    }

    fun dial(
        socket: T,
        cancelInquiry: () -> Unit,
        connect: () -> Unit,
        onFailure: (Exception) -> Unit = {},
    ) {
        try {
            if (finished) return
            // Android discovery is adapter-wide: the scan may have been started outside this plugin.
            // Stopping inquiry needs SCAN, not CONNECT. The secure socket still enforces CONNECT.
            runCatching { cancelInquiry() }.getOrElse { if (it !is RuntimeException) throw it }
            if (finished) return
            connect()
            connected(socket)
        } catch (error: Exception) {
            runCatching { socket.close() }
            if (!finished) onFailure(error)
            outgoingFailed(error)
        }
    }

    @Synchronized private fun timeoutCode() = when {
        dialFailed -> "rfcomm_inbound_timeout"
        listenFailed -> "rfcomm_dial_timeout"
        else -> "rfcomm_timeout"
    }

    fun await(timeout: Long, unit: TimeUnit): T {
        try {
            return result.get(timeout, unit)
        } catch (_: TimeoutException) {
            throw RfcommTimeout(timeoutCode())
        } finally {
            // Unblock late callbacks even if the selecting thread is interrupted.
            result.cancel(false)
        }
    }
}
