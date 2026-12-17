package io.github.lengsukq.opaldesk.notifications

import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.notificationAccessDescription
import org.junit.Assert.*
import org.junit.Test

class NotificationListenerRecoveryTest {
    private class Phone : NotificationListenerRecovery.Host {
        val engine = NotificationListenerRecovery<Any>(this)
        var granted = true
        var now = 0L
        var state = NotificationConnectionState.NOT_GRANTED
        val requests = mutableListOf<Pair<Int, Long>>()
        val timeouts = mutableListOf<Int>()
        var pending: Runnable? = null
        var deadline = 0L
        override fun nowMs() = now
        override fun hasGrant() = granted
        override fun schedule(task: Runnable, delayMs: Long): Boolean {
            check(pending == null) { "Duplicate timer" }
            pending = task
            deadline = now + delayMs
            return true
        }

        override fun cancel(task: Runnable) {
            check(task === pending)
            pending = null
        }

        override fun request(attempt: Int) { requests += attempt to now }
        override fun timedOut(attempt: Int) { timeouts += attempt }
        override fun stateChanged(state: NotificationConnectionState) { this.state = state }

        fun tick() {
            val task = checkNotNull(pending)
            now = deadline
            pending = null
            task.run()
        }

        fun exhaust() {
            repeat(6) { tick() }
            assertNull(pending)
            assertEquals(NotificationConnectionState.DISCONNECTED, state)
        }
    }

    @Test fun grantOffBlocksStartupReconnectAndLateCallbacks() {
        val phone = Phone()
        phone.granted = false
        assertFalse(phone.engine.refresh())
        assertFalse(phone.engine.refresh(manual = true))
        assertFalse(phone.engine.refresh(desktopOwner = Any()))
        assertFalse(phone.engine.connected(Any()))
        assertNull(phone.pending)
        assertNull(phone.engine.service)
        assertEquals(NotificationConnectionState.NOT_GRANTED, phone.state)
    }

    @Test fun revokedDuringTimerOrTimeoutCannotRequestAnotherBinding() {
        val phone = Phone()
        phone.engine.refresh()
        phone.granted = false
        phone.tick()
        assertTrue(phone.requests.isEmpty())
        assertNull(phone.pending)
        phone.granted = true
        phone.engine.refresh()
        phone.tick()
        phone.granted = false
        phone.tick()
        assertEquals(1, phone.requests.size)
        assertTrue(phone.timeouts.isEmpty())
        assertNull(phone.pending)
    }

    @Test fun revokeInvalidatesConnectedListenerAndRetiredTimer() {
        val phone = Phone()
        phone.engine.refresh()
        val lostTimer = checkNotNull(phone.pending)
        val listener = Any()
        assertTrue(phone.engine.connected(listener))
        assertEquals(NotificationConnectionState.CONNECTED, phone.state)
        phone.granted = false
        assertFalse(phone.engine.refresh())
        assertNull(phone.engine.service)
        assertFalse(phone.engine.disconnected(listener))
        lostTimer.run()
        assertTrue(phone.requests.isEmpty())
        assertNull(phone.pending)
        assertEquals(NotificationConnectionState.NOT_GRANTED, phone.state)
    }

    @Test fun explicitRetryAfterThreeTimeoutsRespectsCooldownAndWaitsForRealListener() {
        val phone = Phone()
        phone.engine.refresh()
        phone.exhaust()
        assertEquals(listOf(1 to 1500L, 2 to 31500L, 3 to 91500L), phone.requests)
        assertEquals(listOf(1, 2, 3), phone.timeouts)
        repeat(50) { phone.engine.refresh() }
        assertNull(phone.pending)
        repeat(50) { phone.engine.refresh(manual = true) }
        assertEquals(121500L, phone.deadline)
        phone.tick()
        assertEquals(1 to 121500L, phone.requests.last())
        assertEquals(NotificationConnectionState.CONNECTING, phone.state)
        val timeout = checkNotNull(phone.pending)
        val bound = Any()
        assertTrue(phone.engine.connected(bound))
        timeout.run()
        repeat(20) { phone.engine.refresh(manual = true) }
        assertNull(phone.pending)
        assertSame(bound, phone.engine.service)
        assertEquals(NotificationConnectionState.CONNECTED, phone.state)
    }

    @Test fun onlyNewAdmittedDesktopCanRearmExhaustedListener() {
        val phone = Phone()
        val first = Any()
        phone.engine.refresh(desktopOwner = first)
        phone.exhaust()
        repeat(20) {
            phone.engine.refresh(desktopOwner = first)
            phone.engine.refresh()
        }
        assertNull(phone.pending)
        val second = Any()
        repeat(20) { phone.engine.refresh(desktopOwner = second) }
        phone.exhaust()
        assertEquals(listOf(1, 2, 3, 1, 2, 3), phone.timeouts)
        assertEquals(121500L, phone.requests[3].second)
        phone.engine.refresh(desktopOwner = second)
        assertNull(phone.pending)
    }

    @Test fun desktopChangesDoNotRestartInFlightRecovery() {
        val phone = Phone()
        phone.engine.refresh()
        repeat(6) {
            phone.engine.refresh(desktopOwner = Any())
            phone.engine.refresh(manual = true)
            phone.tick()
        }
        assertEquals(listOf(1, 2, 3), phone.timeouts)
        assertNull(phone.pending)
    }

    @Test fun staleDisconnectCannotRemoveReplacementServiceOrClearItsTimer() {
        val phone = Phone()
        val old = Any()
        val current = Any()
        assertTrue(phone.engine.connected(old))
        assertTrue(phone.engine.disconnected(old))
        val retired = checkNotNull(phone.pending)
        assertTrue(phone.engine.connected(current))
        assertFalse(phone.engine.disconnected(old))
        retired.run()
        assertSame(current, phone.engine.service)
        assertNull(phone.pending)
        assertTrue(phone.requests.isEmpty())
    }

    @Test fun oldCallbacksCannotPopulateANewBindingOrRevokedCache() {
        val phone = Phone()
        val first = Any()
        val replacement = Any()
        val published = mutableListOf<String>()
        phone.engine.connected(first)
        phone.engine.connected(replacement)
        assertFalse(phone.engine.publishIfCurrent(first) { published += "first" })
        assertTrue(phone.engine.publishIfCurrent(replacement) { published += "second" })
        phone.granted = false
        phone.engine.refresh()
        assertFalse(phone.engine.publishIfCurrent(replacement) { published += "revoked" })
        assertEquals(listOf("second"), published)
    }

    @Test fun settingsNeverReportAConnectionJustFromPermission() {
        assertEquals(R.string.settings_notif_sub_granted, notificationAccessDescription(NotificationConnectionState.CONNECTED))
        assertEquals(R.string.settings_notif_sub_connecting, notificationAccessDescription(NotificationConnectionState.CONNECTING))
        assertEquals(R.string.settings_notif_sub_disconnected, notificationAccessDescription(NotificationConnectionState.DISCONNECTED))
        assertEquals(R.string.settings_notif_sub_denied, notificationAccessDescription(NotificationConnectionState.NOT_GRANTED))
    }
}
