package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchTracker
import io.github.lengsukq.opaldesk.prefs.HomeWorkspaceLaunchModes
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.resolveExternalWorkspaceLaunchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalAutoLaunchTrackerTest {
    @Test
    fun failedLaunchRetriesAreBoundedAndStaleCallbacksCannotCancelNewLaunch() {
        var now = 0L
        val tracker = ExternalAutoLaunchTracker { now }
        repeat(3) {
            val token = tracker.beginLaunch(22, false)
            assertTrue(token > 0)
            assertTrue(tracker.failLaunch(22, token))
            assertFalse(tracker.failLaunch(22, token))
            assertFalse(tracker.shouldAutoProject(22, true))
            now += ExternalAutoLaunchTracker.RETRY_DELAY_MS
        }
        assertFalse(tracker.shouldAutoProject(22, true))
        val manual = tracker.beginLaunch(22, true)
        assertTrue(tracker.markReady(22, manual))
        assertFalse(tracker.failLaunch(22, manual))
        val fallback = tracker.beginFallback(22, manual)
        assertTrue(fallback > manual)
        assertFalse(tracker.failLaunch(22, manual))
        assertTrue(tracker.failLaunch(22, fallback))
        now += ExternalAutoLaunchTracker.RETRY_DELAY_MS
        assertTrue(tracker.shouldAutoProject(22, true))
    }

    @Test
    fun manualTapsCannotReplacePendingReservationOrResetAutomaticFailureBudget() {
        var now = 0L
        val tracker = ExternalAutoLaunchTracker { now }
        repeat(3) {
            val token = tracker.beginLaunch(38, true)
            assertTrue(token > 0)
            assertEquals(-1L, tracker.beginLaunch(38, true))
            assertEquals(-1L, tracker.beginLaunch(39, true))
            assertTrue(tracker.isPending(38, token))
            assertTrue(tracker.failLaunch(38, token))
            now += ExternalAutoLaunchTracker.RETRY_DELAY_MS
        }
        assertFalse(tracker.shouldAutoProject(38, true))
        val other = tracker.beginLaunch(39, false)
        assertTrue(tracker.failLaunch(39, other))
        now += ExternalAutoLaunchTracker.RETRY_DELAY_MS
        assertFalse(tracker.shouldAutoProject(38, true))
        tracker.onDisplayRemoved(38)
        assertTrue(tracker.shouldAutoProject(38, true))
    }

    @Test
    fun unrelatedVirtualDisplayRemovalDoesNotInvalidatePhysicalLaunch() {
        val tracker = ExternalAutoLaunchTracker()
        val token = tracker.beginLaunch(22, false)
        tracker.onDisplayRemoved(99)
        assertTrue(tracker.isLaunchTokenActive(22, token))
        assertFalse(tracker.isLaunchTokenActive(99, token))
        tracker.onNoPrimaryExternalDisplay()
        assertTrue(tracker.isLaunchTokenActive(22, token))
        assertEquals(-1L, tracker.beginLaunch(22, false))
        tracker.onDisplayRemoved(22)
        assertFalse(tracker.isLaunchTokenActive(22, token))
        assertTrue(tracker.shouldAutoProject(22, true))
    }

    @Test
    fun `user dismissal suppresses subsequent auto-projection and invalidates in-flight tokens until display removed`() {
        val tracker = ExternalAutoLaunchTracker()

        assertTrue(tracker.shouldAutoProject(primaryDisplayId = 2, autoExternalEnabled = true))
        val firstToken = tracker.beginLaunch(displayId = 2, userInitiated = false)
        assertTrue(firstToken > 0L)
        assertTrue(tracker.isLaunchTokenActive(displayId = 2, token = firstToken))
        assertFalse(tracker.shouldAutoProject(primaryDisplayId = 2, autoExternalEnabled = true))

        // User taps Exit DeX -> blocks auto relaunch & invalidates in-flight async/delayed tokens
        tracker.markUserDismissed(displayId = 2)
        assertFalse(tracker.isLaunchTokenActive(displayId = 2, token = firstToken))
        assertFalse(tracker.shouldAutoProject(primaryDisplayId = 2, autoExternalEnabled = true))
        assertEquals(-1L, tracker.beginLaunch(displayId = 2, userInitiated = false))

        // Brief no-primary scan must NOT wipe out explicit user dismissal
        tracker.onNoPrimaryExternalDisplay()
        assertFalse(tracker.shouldAutoProject(primaryDisplayId = 2, autoExternalEnabled = true))

        // Unplugging the external monitor (onDisplayRemoved) resets dismissal for next plug-in
        tracker.onDisplayRemoved(displayId = 2)
        assertTrue(tracker.shouldAutoProject(primaryDisplayId = 2, autoExternalEnabled = true))
    }

    @Test
    fun `manual launch from MainActivity clears user dismissal and escalation without dismiss keeps token active`() {
        val tracker = ExternalAutoLaunchTracker()

        // Manual launch starts projection on displayId=3
        val manualToken = tracker.beginLaunch(displayId = 3, userInitiated = true)
        assertTrue(manualToken > 0L)
        assertTrue(tracker.isLaunchTokenActive(displayId = 3, token = manualToken))
        // Escalation captures currentLaunchToken without dismissing -> token remains active
        assertEquals(manualToken, tracker.currentLaunchToken())
        assertTrue(tracker.isLaunchTokenActive(displayId = 3, token = tracker.currentLaunchToken()))

        // User dismisses while connected -> auto-relaunch blocked
        tracker.markUserDismissed(displayId = 3)
        assertFalse(tracker.isLaunchTokenActive(displayId = 3, token = manualToken))
        assertFalse(tracker.shouldAutoProject(primaryDisplayId = 3, autoExternalEnabled = true))

        // Explicit manual launch from MainActivity overrides dismissal and records active display
        val relaunchToken = tracker.beginLaunch(displayId = 3, userInitiated = true)
        assertTrue(relaunchToken > manualToken)
        assertTrue(tracker.isLaunchTokenActive(displayId = 3, token = relaunchToken))
        // Already projected from MainActivity -> background auto scan doesn't double launch
        assertFalse(tracker.shouldAutoProject(primaryDisplayId = 3, autoExternalEnabled = true))
    }

    @Test
    fun `markUserDismissed with unresolved displayId falls back to lastProjectedDisplayId`() {
        val tracker = ExternalAutoLaunchTracker()
        tracker.beginLaunch(displayId = 4, userInitiated = false)

        tracker.markUserDismissed(displayId = 0)
        assertEquals(4, tracker.snapshotDismissedDisplayId())
        assertFalse(tracker.shouldAutoProject(primaryDisplayId = 4, autoExternalEnabled = true))
    }

    @Test fun localPhysicalAndWirelessDesktopTakeSameHomeChoiceBeforeTargetSlotMatching() {
        val home = HomeWorkspaceLaunchModes()
        val currentSlot = 0
        val targetDefaults = listOf(WorkspaceLaunchMode.STAGE, WorkspaceLaunchMode.MULTITASK, WorkspaceLaunchMode.DESKTOP)
        WorkspaceLaunchMode.entries.forEach { mode ->
            val tracker = ExternalAutoLaunchTracker()
            home.choose(currentSlot, mode)
            val local = home.selected(currentSlot)
            val direct = tracker.beginLaunch(99, userInitiated = true, workspaceMode = local)
            val physical = resolveExternalWorkspaceLaunchMode(null, 99, direct, false, tracker::workspaceModeForLaunch) {
                error("Physical entry may not consult the UI after its launch has been reserved")
            }
            val remote = resolveExternalWorkspaceLaunchMode(null, 100, 0, true, tracker::workspaceModeForLaunch) {
                home.selected(currentSlot)
            }
            listOf(local, physical, remote).zip(targetDefaults).forEach { (explicit, slotDefault) ->
                assertEquals(mode, WorkspaceLaunchMode.resolve(explicit, slotDefault, false))
            }
            assertNull(home.selected(currentSlot + 1))
        }
    }

    @Test fun presentationAndDirectFallbackKeepOriginalChoiceAcrossNewReservations() {
        val tracker = ExternalAutoLaunchTracker()
        val token = tracker.beginLaunch(9, userInitiated = true, workspaceMode = WorkspaceLaunchMode.MULTITASK)
        val fallback = tracker.beginFallback(9, token)
        val lookup = tracker::workspaceModeForLaunch
        val newChoice = { WorkspaceLaunchMode.STAGE }
        val mode = resolveExternalWorkspaceLaunchMode(null, 9, fallback, false, lookup, newChoice)
        assertEquals(WorkspaceLaunchMode.MULTITASK, mode)
        assertNull(resolveExternalWorkspaceLaunchMode(null, 9, token, false, lookup, newChoice))
        assertNull(resolveExternalWorkspaceLaunchMode(null, 10, fallback, false, lookup, newChoice))
        tracker.markUserDismissed(9)
        assertNull(lookup(9, fallback))
        val reconnect = tracker.beginLaunch(9, userInitiated = true)
        assertNull(resolveExternalWorkspaceLaunchMode(null, 9, reconnect, false, lookup, newChoice))
    }

    @Test fun existingTrackpadIntentDoesNotPickANewModeAndExplicitShortcutWins() {
        val tracker = ExternalAutoLaunchTracker()
        val lookUp = tracker::workspaceModeForLaunch
        assertNull(resolveExternalWorkspaceLaunchMode(null, 10, 0, false, lookUp) {
            error("Foreground and trackpad intents are not a new cast session")
        })
        assertEquals(WorkspaceLaunchMode.STAGE, resolveExternalWorkspaceLaunchMode("STAGE", 10, 0, true, lookUp) {
            WorkspaceLaunchMode.MULTITASK
        })
        assertNull(resolveExternalWorkspaceLaunchMode(null, 10, 0, true, lookUp) { null })
    }
}
