package io.github.lengsukq.opaldesk.notifications

/**
 * Grant, listener identity and a single bounded recovery cycle. The desktop owner is an opaque
 * per-admission token, not a display ID (the latter can be reused across sessions).
 */
internal class NotificationListenerRecovery<S : Any>(private val host: Host) {
    interface Host {
        fun nowMs(): Long
        fun hasGrant(): Boolean
        fun schedule(task: Runnable, delayMs: Long): Boolean
        fun cancel(task: Runnable)
        fun request(attempt: Int)
        fun timedOut(attempt: Int)
        fun stateChanged(state: NotificationConnectionState)
    }

    @Volatile var service: S? = null
        private set
    private var granted = false
    private var attempts = 0
    private var lastAttemptMs: Long? = null
    private var lastDesktopOwner: Any? = null
    private var pending: Runnable? = null

    @Synchronized
    fun refresh(manual: Boolean = false, desktopOwner: Any? = null): Boolean {
        val firstEntry = desktopOwner != null && lastDesktopOwner !== desktopOwner
        if (firstEntry) lastDesktopOwner = desktopOwner
        // Passive permission reads, recompositions and repeated renderer acks never refill the budget.
        if ((manual || firstEntry) && pending == null && service == null) attempts = 0
        if (verifyAccess()) recover()
        publish()
        return granted
    }

    @Synchronized
    fun connected(source: S): Boolean {
        if (!verifyAccess()) {
            publish()
            return false
        }
        service = source
        cancelPending()
        attempts = 0
        publish()
        return true
    }

    /** Check identity and publish as one operation: parsing can race a revoke or a replacement. */
    @Synchronized
    fun publishIfCurrent(source: S, action: () -> Unit): Boolean {
        if (source !== service) return false
        action()
        return true
    }

    @Synchronized
    fun disconnected(source: S): Boolean {
        if (source !== service) return false
        service = null
        refresh()
        return true
    }

    private fun verifyAccess(): Boolean {
        granted = host.hasGrant()
        if (!granted) {
            cancelPending()
            attempts = 0
            service = null
        }
        return granted
    }

    private fun recover() {
        if (service != null || pending != null || !granted) return
        val delay = NotificationRebindPolicy.nextDelayMs(attempts, lastAttemptMs, host.nowMs()) ?: return
        schedule(delay) {
            if (verifyAccess() && service == null) {
                lastAttemptMs = host.nowMs()
                host.request(++attempts)
                // A successful request does NOT establish a listener. Only connected() does.
                if (service == null && granted) schedule(NotificationRebindPolicy.CONNECTION_TIMEOUT_MS) {
                    if (verifyAccess() && service == null) {
                        host.timedOut(attempts)
                        recover()
                    }
                }
            }
        }
    }

    private fun schedule(delayMs: Long, action: () -> Unit) {
        val task = object : Runnable {
            override fun run() {
                synchronized(this@NotificationListenerRecovery) {
                    if (pending !== this) return
                    pending = null
                    action()
                    publish()
                }
            }
        }
        pending = task
        if (!host.schedule(task, delayMs)) pending = null
    }

    private fun cancelPending() {
        pending?.let(host::cancel)
        pending = null
    }

    private fun publish() {
        host.stateChanged(NotificationRebindPolicy.state(granted, service != null, pending != null))
    }
}
