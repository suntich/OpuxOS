package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.DaemonVersionState
import org.junit.Assert.*
import org.junit.Test

class ExternalDesktopExitTest {
    @Test fun queuedRestoreIsSkippedOnlyAfterObservedWake() {
        val awake = DaemonStatus(connected = true, hostScreenOff = false)
        assertTrue(redundantHostRestore(true, true, awake))
        assertFalse(redundantHostRestore(true, true, awake.copy(hostScreenOff = true)))
        assertFalse(redundantHostRestore(true, true, awake.copy(connected = false)))
        assertFalse(redundantHostRestore(true, true, awake.copy(versionState = DaemonVersionState.RESTART_REQUIRED)))
        assertFalse(redundantHostRestore(true, false, awake))
        assertFalse(redundantHostRestore(false, true, awake))
    }

    @Test fun unplugThenPauseAndDestroyDoesNotRebindOrWakeTwice() {
        val exit = ExternalDesktopExit()
        var wakeRequests = 0
        assertTrue(exit.canRoute(finishing = false, ownsDaemon = true))
        exit.releaseOnce(ownsDaemon = true) { wakeRequests++ }
        assertFalse(exit.canRoute(finishing = false, ownsDaemon = true))
        exit.releaseOnce(ownsDaemon = true) { wakeRequests++ }
        assertEquals(1, wakeRequests)
    }

    @Test fun directDesktopDestroyWithoutPresentationStillReleases() {
        val exit = ExternalDesktopExit()
        assertFalse(exit.canRoute(finishing = true, ownsDaemon = true))
        var releases = 0
        exit.releaseOnce(true) {
            assertTrue(exit.closed)
            exit.releaseOnce(true) { releases++ }
            releases++
        }
        assertEquals(1, releases)
    }

    @Test fun replacedSessionCannotChangeTheNewOwnersRoutes() {
        val exit = ExternalDesktopExit()
        assertFalse(exit.canRoute(finishing = false, ownsDaemon = false))
        exit.releaseOnce(false) { fail("Not the session owner") }
        exit.releaseOnce(true) { fail("Already dismissed") }
        assertTrue(exit.closed)
    }
}
