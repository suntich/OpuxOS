package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.prefs.StageModeConfig
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class StageGroupRemovalTest {
    private val area = WindowRect(0, 0, 1200, 800)
    private val ids = setOf(1, 2, 3)
    private val keys = mapOf(1 to "chat", 2 to "chat", 3 to "mail")
    private val initial = StageTaskGroups(listOf(StageTaskGroup(5, "Docs", setOf(1)),
        StageTaskGroup(7, "Mail", setOf(2, 3))), 5, setOf(2), 8)

    private fun window(id: Int) = CompositorWindow(windowId = id, displayId = id, taskId = id,
        pkg = "app.$id", activityClass = ".Main", title = "App $id", presentation = BridgeProtocol.Presentation.FLOATING,
        state = if (id == 3) BridgeProtocol.WinState.MINIMIZED else BridgeProtocol.WinState.LIVE,
        focused = id == 1, zOrder = id, frame = area, contentWidth = 1200, contentHeight = 800, contentDpi = 240,
        stageParked = id == 2, snapshotVersion = 0L, hasSnapshot = false)

    @Test fun removesOnlySelectedCardWithoutMergingDuplicateApplicationsOrClosingWindows() {
        val next = initial.removeGroup(7)!!
        assertEquals(initial.active, next.active)
        assertEquals(setOf(2, 3), next.detached)
        assertEquals(setOf(2), next.hiddenByStage)
        assertEquals(StageTransition(emptySet(), emptySet()), next.transition(5, setOf(1)))
        assertEquals(next, next.reconcileDesktop(ids, setOf(1), 1, keys) { "G" }.first)
        assertEquals(next, next.reconcile(ids, setOf(1)))
        assertTrue(next.coversScene(ids, setOf(1)))
        assertFalse(next.coversScene(ids, setOf(1, 2)))
        assertFalse(next.coversScene(ids + 4, setOf(1)))
        assertFalse(next.coversScene(ids - 2, setOf(1)))
    }

    @Test fun removalOfCurrentGroupUsesNormalSwitchAndDoesNotWakeManuallyMinimizedMembers() {
        val next = initial.removeGroup(5)!!
        assertEquals(7, next.activeId)
        val switch = next.transition(7, setOf(1))!!
        assertEquals(setOf(1), switch.minimize)
        assertEquals(setOf(2), switch.restore)
        val applied = next.applied(7, switch.minimize, switch.restore)
        assertEquals(setOf(1), applied.hiddenByStage)
        assertEquals(setOf(1), applied.detached)
        assertEquals(applied, applied.reconcileDesktop(ids, setOf(2), 2, keys) { "G" }.first)
        assertEquals(5, initial.activeId) // Failed IPC can keep the untouched original state.
    }

    @Test fun missingOrOnlyGroupCannotBeRemovedAndLiveFallbackBeatsDormant() {
        assertNull(initial.removeGroup(6))
        assertNull(initial.removeGroup(7)!!.removeGroup(5))
        assertNull(StageTaskGroups.start("Only", setOf(1)).create("Empty").removeGroup(1))
        val three = initial.copy(groups = listOf(initial.active, StageTaskGroup(6, "Sleeping", setOf(3)),
            StageTaskGroup(7, "Live", setOf(2))))
        assertEquals(7, three.removeGroup(5)!!.activeId)
    }

    @Test fun explicitFocusReusesOnlySelectedWindowThenDeletesStaleSessionIds() {
        val next = initial.removeGroup(7)!!
        val ui = WorkspaceUiState(0)
        ui.stageRequested = true
        ui.stage.groups = next
        WorkspaceWindowActions.focus(ui, window(2))
        assertEquals(StageGroupSwitchRequest(StageTaskGroups.NEW_GROUP_TARGET, 2), ui.stage.switchRequest)
        val reopened = next.openSingle(2, keys) { "G$it" }
        assertEquals(setOf(3), reopened.detached)
        assertEquals(setOf(2), reopened.groups.single { it.id == 8 }.windows)
        assertEquals(StageTransition(setOf(1), setOf(2)), reopened.transition(8, setOf(1)))
        assertTrue(reopened.reconcileDesktop(ids - 3, setOf(1), 1) { "G" }.first.detached.isEmpty())
        val (external, target) = next.reconcileDesktop(ids, setOf(1, 2), 2, keys) { "G" }
        assertEquals(8, target)
        assertEquals(setOf(3), external.detached)
        assertEquals(setOf(2), external.groups.last().windows)
    }

    @Test fun explicitDropCanJoinOneDetachedWindowWithoutChangingSiblings() {
        val next = initial.removeGroup(7)!!
        val joined = next.moveWindow(3, 5)
        assertEquals(setOf(2), joined.detached)
        assertEquals(setOf(1, 3), joined.active.windows)
        assertEquals(joined, next.joinUnassigned(setOf(2, 3), keys))
        assertEquals(next, next.moveWindow(3, 999))
    }

    @Test fun slotCaptureExcludesRemovedGroupingAndNeverEditsExistingTemplate() {
        val scene = CompositorScene(windows = ids.map(::window))
        val old = StageSlotPolicy.capture(initial, scene, area, emptyMap(), StageModeConfig())
        val next = initial.removeGroup(7)!!
        val snapshot = StageSlotPolicy.capture(next, scene, area, emptyMap(), StageModeConfig())
        assertEquals(listOf(5), snapshot.groups.map { it.id })
        assertEquals(listOf(5, 7), old.groups.map { it.id })
        val rebound = StageSlotPolicy.prepare(snapshot, scene, area, next, true) { "G" }.groups
        assertEquals(listOf(5), rebound.groups.map { it.id })
        assertEquals(setOf(2, 3), rebound.detached)
        val explicit = StageSlotPolicy.prepare(old, scene, area, next, true) { "G" }.groups
        assertEquals(setOf(2, 3), explicit.groups.single { it.id == 7 }.windows)
        assertTrue(explicit.detached.isEmpty())
    }

    @Test fun deferredEntriesAreDroppedOnlyFromSelectedGroupWithoutLaunchingTasks() {
        val deferred = SavedLayoutWindow(pkg = "example.deferred", activityClass = ".Main", leftRatio = 0f,
            topRatio = 0f, rightRatio = 1f, bottomRatio = 1f)
        val state = initial.copy(groups = initial.groups + StageTaskGroup(9, "Later", emptySet(), listOf(deferred)))
        assertEquals(initial, state.removeGroup(9))
        assertEquals(listOf(deferred), state.groups.last().deferred)
    }

    @Test fun aDormantSuccessorHasAManualReturnWithoutAnAutomaticLaunch() {
        val dormant = initial.copy(hiddenByStage = emptySet()).removeGroup(5)!!
        assertTrue(dormant.transition(7, setOf(1))!!.restore.isEmpty())
        assertEquals(StageGroupSwitchRequest(7, 2), dormant.resumeCurrentRequest(emptySet()))
        assertNull(dormant.resumeCurrentRequest(setOf(3)))
        val saved = SavedLayoutWindow(pkg = "example.deferred", activityClass = ".Main", leftRatio = 0f,
            topRatio = 0f, rightRatio = 1f, bottomRatio = 1f)
        val deferred = StageTaskGroups(listOf(StageTaskGroup(8, "Later", emptySet(), listOf(saved))), 8)
        assertEquals(StageGroupSwitchRequest(8), deferred.resumeCurrentRequest(emptySet()))
        assertNull(StageTaskGroups.start("Empty", emptySet()).resumeCurrentRequest(emptySet()))
    }

    @Test fun lateSwitchCannotReinstallPreviousGroupsOrPendingLaunchesAcrossSlotChange() {
        val ui = WorkspaceUiState(0)
        ui.memory.moveToSlot(1)
        val stage = ui.stage.apply {
            slotRevision = 9L
            groups = initial
            switchRequest = StageGroupSwitchRequest(7)
            deferredPermit = 7
            mergeRequest = 7
            joinNextAppKey = "old.app"
            managedWindows.add(2)
        }
        assertTrue(stage.ownsTransition(initial, 9L, 9L))
        // Profile changed, but the local coordinator has not run yet.
        assertFalse(stage.ownsTransition(initial, 9L, 10L))
        ui.memory.moveToSlot(2)
        assertFalse(stage.ownsTransition(initial, 9L, 9L))
        assertNull(stage.groups)
        assertNull(stage.switchRequest)
        assertNull(stage.deferredPermit)
        assertNull(stage.mergeRequest)
        assertNull(stage.joinNextAppKey)
        assertEquals(setOf(2), stage.managedWindows)
        stage.slotRevision = 10L
        stage.groups = initial.copy()
        assertFalse(stage.ownsTransition(initial, 9L, 10L))
        assertFalse(stage.ownsTransition(initial, 10L, 10L))
        assertTrue(stage.ownsTransition(requireNotNull(stage.groups), 10L, 10L))
    }

    @Test fun staleSelectionOrSlotAndConcurrentCommandsCannotDeleteAnotherGroup() {
        val session = StageSessionState().apply { groups = initial; slotRevision = 9L; menuGroupId = 7 }
        assertTrue(session.canEditGroup(initial, 7, 9L))
        assertFalse(session.canEditGroup(initial, 5, 9L))
        assertFalse(session.canEditGroup(initial, 7, 10L))
        assertFalse(session.canEditGroup(initial.rename(7, "Other"), 7, 9L))
        session.switchRequest = StageGroupSwitchRequest(7)
        assertFalse(session.canEditGroup(initial, 7, 9L))
        session.clearTransientRequests()
        assertFalse(session.canEditGroup(initial, 7, 9L))
        session.menuGroupId = 7
        session.busy = true
        assertFalse(session.canEditGroup(initial, 7, 9L))
    }

    @Test fun dismissalBlocksKeyboardShortcutsButKeepsRailMountedAndNeverRemoves() {
        val ui = WorkspaceUiState(0)
        ui.stageRequested = true
        ui.stage.groups = initial
        ui.stage.menuGroupId = 7
        assertTrue(ui.hasAnyOpenOverlay())
        assertTrue(ui.localOverlayNeedsFocus(false))
        assertTrue(StageOverlayPolicy.from(ui, true, false).visible)
        assertFalse(StageOverlayPolicy.from(ui, true, false).interactive)
        assertTrue(ui.dismissAnyOpenOverlay())
        assertFalse(ui.hasAnyOpenOverlay())
        assertEquals(initial, ui.stage.groups)
        ui.stage.menuGroupId = 5
        ui.switchWorkspace(WorkspaceMode.MULTITASK)
        assertNull(ui.stage.menuGroupId)
    }

    @Test fun controlsShareBoundedHitAreasWithoutConsumingAnotherPhonePreview() {
        for ((w, h) in listOf(411 to 914, 914 to 411, 1280 to 760, 1920 to 1080, 100 to 58)) {
            for (edge in StageRailPosition.entries) {
                val rail = StageRailPlan.resolve(w, h, 1f, w < 600, StageModeConfig(railPosition = edge), 0f, 0f, 0f, 0f)
                val buttons = StageRailActionLayout.resolve(rail)
                assertTrue(buttons.touchDp in 40f..48f)
                if (buttons.stacked) assertTrue(buttons.touchDp * 2 + StageRailActionLayout.GAP_DP <= rail.depthDp)
                if (w == 411 && rail.horizontal) assertTrue(buttons.stacked)
            }
        }
    }
}
