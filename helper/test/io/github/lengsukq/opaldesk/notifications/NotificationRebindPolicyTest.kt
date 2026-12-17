package io.github.lengsukq.opaldesk.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRebindPolicyTest {
    @Test fun onlyRebindGrantedDisconnectedListener() {
        assertTrue(NotificationRebindPolicy.shouldRequest(true, false, null, 0L))
        assertFalse(NotificationRebindPolicy.shouldRequest(false, false, null, 0L))
        assertFalse(NotificationRebindPolicy.shouldRequest(true, true, null, 0L))
    }

    @Test fun retryIsRateLimited() {
        assertFalse(NotificationRebindPolicy.shouldRequest(true, false, 10L, 30_009L))
        assertTrue(NotificationRebindPolicy.shouldRequest(true, false, 10L, 30_010L))
    }

    @Test fun recoveryUsesBoundedBackoffAndRespectsCooldown() {
        assertEquals(1_500L, NotificationRebindPolicy.nextDelayMs(0, null, 0L))
        assertEquals(15_000L, NotificationRebindPolicy.nextDelayMs(1, 1_000L, 16_000L))
        assertEquals(45_000L, NotificationRebindPolicy.nextDelayMs(2, 31_000L, 46_000L))
        assertNull(NotificationRebindPolicy.nextDelayMs(3, 91_000L, 106_000L))
        assertEquals(30_000L, NotificationRebindPolicy.nextDelayMs(0, 100L, 100L))
    }

    @Test fun grantConnectionAndRecoveryAreIndependent() {
        assertEquals(NotificationConnectionState.NOT_GRANTED, NotificationRebindPolicy.state(false, false, true))
        assertEquals(NotificationConnectionState.DISCONNECTED, NotificationRebindPolicy.state(true, false, false))
        assertEquals(NotificationConnectionState.CONNECTING, NotificationRebindPolicy.state(true, false, true))
        assertEquals(NotificationConnectionState.CONNECTED, NotificationRebindPolicy.state(true, true, true))
    }
}
