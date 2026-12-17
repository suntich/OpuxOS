package io.github.lengsukq.opaldesk.update

import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** One cancellation scope per download, including the connection/redirect handshake. */
internal class UpdateDownloadCancellation(
    private val dispatchClose: (() -> Unit) -> Unit = { close ->
        Thread({ close() }, "OpalUpdateCancel").start()
    },
) {
    private val cancelled = AtomicBoolean(false)
    private val connection = AtomicReference<HttpURLConnection?>(null)
    val isCancelled: Boolean get() = cancelled.get()

    fun checkActive() {
        if (isCancelled) throw InterruptedException("cancelled")
    }

    fun attach(value: HttpURLConnection) {
        connection.set(value)
        checkActive()
    }

    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) return
        // disconnect() may block on the networking implementation; keep it off the UI thread.
        val active = connection.get() ?: return
        dispatchClose { runCatching { active.disconnect() } }
    }
}
