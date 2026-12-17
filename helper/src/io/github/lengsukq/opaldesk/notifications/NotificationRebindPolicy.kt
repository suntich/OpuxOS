package io.github.lengsukq.opaldesk.notifications

enum class NotificationConnectionState { NOT_GRANTED, DISCONNECTED, CONNECTING, CONNECTED }

internal object NotificationRebindPolicy {
    const val MIN_INTERVAL_MS = 30_000L
    const val INITIAL_DELAY_MS = 1_500L
    const val CONNECTION_TIMEOUT_MS = 15_000L
    const val MAX_ATTEMPTS = 3

    fun shouldRequest(granted: Boolean, connected: Boolean, lastAttemptMs: Long?, nowMs: Long): Boolean =
        granted && !connected &&
            (lastAttemptMs == null || nowMs - lastAttemptMs >= MIN_INTERVAL_MS)

    fun nextDelayMs(attempts: Int, lastAttemptMs: Long?, nowMs: Long): Long? {
        if (attempts >= MAX_ATTEMPTS) return null
        val interval = MIN_INTERVAL_MS * (1L shl (attempts - 1).coerceAtLeast(0))
        return if (lastAttemptMs == null) INITIAL_DELAY_MS
        else (interval - (nowMs - lastAttemptMs)).coerceAtLeast(INITIAL_DELAY_MS)
    }

    fun state(granted: Boolean, connected: Boolean, recovering: Boolean): NotificationConnectionState = when {
        !granted -> NotificationConnectionState.NOT_GRANTED
        connected -> NotificationConnectionState.CONNECTED
        recovering -> NotificationConnectionState.CONNECTING
        else -> NotificationConnectionState.DISCONNECTED
    }
}
