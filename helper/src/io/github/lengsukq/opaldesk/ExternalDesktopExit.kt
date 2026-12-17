package io.github.lengsukq.opaldesk

/** Display removal, trackpad exit and Activity destruction all run on the UI thread. */
internal class ExternalDesktopExit {
    var closed = false
        private set

    fun canRoute(finishing: Boolean, ownsDaemon: Boolean) = !closed && !finishing && ownsDaemon

    fun releaseOnce(ownsDaemon: Boolean, release: () -> Unit) {
        if (closed) return
        closed = true
        if (ownsDaemon) release()
    }
}
