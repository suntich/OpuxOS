package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchTracker
import io.github.lengsukq.opaldesk.prefs.HomeWorkspaceLaunchModes
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import org.junit.Assert.*
import org.junit.Test

class DesktopStartupModeLockTest {
    private fun lock(
        phase: DesktopSessionPhase = DesktopSessionPhase.IDLE,
        starting: Boolean = false,
        pendingExternal: Boolean = false,
        external: Boolean = false,
        cast: RemoteStreamStatus = RemoteStreamStatus(),
        current: WorkspaceLaunchMode? = null,
    ) = DesktopStartupModeLock.resolve(phase, starting, pendingExternal, external, cast.hasActiveDesktopCast, current)

    @Test fun activeLocalWiredAndWirelessUseRendererModeInsteadOfHomeChoice() {
        val live = WorkspaceLaunchMode.MULTITASK
        val local = lock(phase = DesktopSessionPhase.ACTIVE, current = live)
        val wiredOrMiracast = lock(external = true, current = live)
        val wireless = lock(cast = RemoteStreamStatus(connected = true, desktopDisplayId = 42), current = live)
        listOf(local, wiredOrMiracast, wireless).forEach {
            assertTrue(it.locked)
            assertEquals(live, it.liveMode)
        }
        assertEquals(WorkspaceLaunchMode.STAGE, lock(phase = DesktopSessionPhase.ACTIVE, current = WorkspaceLaunchMode.STAGE).liveMode)
    }

    @Test fun mirrorStandaloneAppAndLanListeningAreNotDesktopOwners() {
        assertFalse(lock(cast = RemoteStreamStatus(wifiEnabled = true)).locked)
        assertFalse(lock(cast = RemoteStreamStatus(connected = true, desktopDisplayId = -1)).locked)
        assertFalse(lock(cast = RemoteStreamStatus(connected = true, activeStandalonePackages = setOf("sample.app"))).locked)
    }

    @Test fun rebuildingHomeDuringLaunchDrainOrRecoveryCannotUnlockOrShowAStaleSelection() {
        val picked = WorkspaceLaunchMode.STAGE
        val launching = lock(starting = true, current = picked)
        assertEquals(DesktopSessionPhase.STARTING, launching.phase)
        assertNull(launching.liveMode)
        for (phase in listOf(DesktopSessionPhase.STARTING, DesktopSessionPhase.STOPPING, DesktopSessionPhase.RECOVERING)) {
            assertTrue(lock(phase = phase).locked)
        }
        assertTrue(lock(pendingExternal = true).locked)
        assertEquals(picked, lock(phase = DesktopSessionPhase.STOPPING, current = picked).liveMode)
        assertFalse(lock().locked)
        assertNull(lock(current = picked).liveMode)
    }

    @Test fun homeSelectionCannotBeChangedOrClearedEvenAfterAnotherScreenIsShown() {
        var phase = DesktopSessionPhase.IDLE
        val home = HomeWorkspaceLaunchModes { !lock(phase = phase).locked }
        assertTrue(home.choose(0, WorkspaceLaunchMode.STAGE))
        for (step in DesktopSessionPhase.entries.filterNot { it == DesktopSessionPhase.IDLE }) {
            phase = step
            assertFalse(home.choose(0, null))
            assertFalse(home.choose(1, WorkspaceLaunchMode.MULTITASK))
            assertEquals(WorkspaceLaunchMode.STAGE, home.selected(0))
            assertNull(home.selected(1))
        }
        phase = DesktopSessionPhase.IDLE
        assertTrue(home.choose(0, WorkspaceLaunchMode.DESKTOP))
    }

    @Test fun localAndRemoteTicketsAreReservedBeforeAdmissionAndStaleCallbacksCannotUnlockNewAttempt() {
        val starts = DesktopPendingStarts()
        for (target in DesktopStartTarget.entries) {
            val initial = starts.begin(target)
            assertTrue(lock(starting = starts.pending.value.isNotEmpty()).locked)
            assertEquals(-1L, starts.begin(target))
            starts.finish(target, initial)
            assertFalse(lock(starting = starts.pending.value.isNotEmpty()).locked)
            val retry = starts.begin(target)
            starts.finish(target, initial)
            assertTrue(starts.matches(target, retry))
            starts.finish(target, retry)
            assertFalse(starts.matches(target, retry))
        }
    }

    @Test fun physicalRetryCleansPendingOnFailureRetainsItDuringFallbackAndIgnoresOtherDisplays() {
        val tracker = ExternalAutoLaunchTracker { 0L }
        val first = tracker.beginLaunch(12, true, WorkspaceLaunchMode.MULTITASK)
        assertTrue(tracker.pending.value)
        tracker.onDisplayRemoved(14)
        assertTrue(tracker.pending.value)
        val fallback = tracker.beginFallback(12, first)
        assertTrue(tracker.pending.value)
        assertFalse(tracker.failLaunch(12, first))
        assertTrue(tracker.failLaunch(12, fallback))
        assertFalse(tracker.pending.value)
        val new = tracker.beginLaunch(12, true)
        assertTrue(tracker.markReady(12, new))
        assertTrue(lock(external = true, pendingExternal = tracker.pending.value).locked)
        tracker.markUserDismissed(12)
        assertFalse(tracker.pending.value)
    }

    @Test fun slotDefaultsCannotSwitchAnActiveRendererButAnExplicitInDesktopRestoreCan() {
        val actual = WorkspaceLaunchMode.MULTITASK
        val saved = WorkspaceLaunchMode.STAGE
        assertEquals(saved, WorkspaceLaunchMode.forRenderer(null, saved, null, false))
        assertEquals(actual, WorkspaceLaunchMode.forRenderer(null, saved, actual, false))
        assertEquals(WorkspaceLaunchMode.STAGE, WorkspaceLaunchMode.forRenderer(null, saved, actual, true))
        assertEquals(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.forRenderer(WorkspaceLaunchMode.DESKTOP, saved, actual, false))
    }
}
