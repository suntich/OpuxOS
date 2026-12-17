package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceSnapshotPolicyTest {
    private val desktop = WorkspaceLaunchMode.DESKTOP
    private val stage = WorkspaceLaunchMode.STAGE
    private val multi = WorkspaceLaunchMode.MULTITASK
    private val area = WindowRect(0, 0, 1600, 1200)
    private fun window(id: Int, user: Int = 0, instance: Int = 0) = CompositorWindow(
        id, "app.pkg$id", "app.Main", "Title", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, WindowRect(160, 120, 960, 720), 800, 600, 240,
        id + 100, id + 200, id, false, 1L, false, userId = user, geometryInstanceSlot = instance,
        independentTask = instance > 0,
    )
    private fun scene(vararg windows: CompositorWindow) =
        CompositorScene(5L, area.width, area.height, windows = windows.toList())
    private fun entry(id: Int) = SavedLayoutWindow("app.pkg$id", "app.Main", zOrder = id)

    @Test fun activityTicketIsSingleUseAndDoesNotGrantRecreationOrExternalAutoLaunch() {
        val ticket = WorkspaceLaunchRequest(1, stage)
        assertTrue(ticket.claim()!!.allowAutomatic)
        assertNull(ticket.claim())
        assertFalse(WorkspaceLaunchRequest(2, null, allowAutomatic = false).claim()!!.allowAutomatic)
        assertTrue(WorkspaceLaunchRequest(3, desktop).claim()!!.allowAutomatic)
    }

    @Test fun interruptedHydrationDoesNotBlockSavingButPartialReplayProtectsItsExactSlotAndMode() {
        val memory = WorkspaceUiState(0L).memory
        val key = WorkspaceMemoryKey(1, desktop)
        memory.onInput()
        memory.guardInterrupted(key, null)
        assertFalse(memory.protected(key))
        memory.guardInterrupted(key, WorkspaceSnapshot(desktop, windows = listOf(entry(1))))
        assertTrue(memory.protected(key))
        assertFalse(memory.protected(WorkspaceMemoryKey(2, desktop)))
        assertFalse(memory.protected(WorkspaceMemoryKey(1, stage)))
        memory.guard(key, false)
        assertFalse(memory.protected(key))
    }

    @Test fun warmFreezeExpiresOnResizeMinimizeTaskReuseAndMembershipChanges() {
        val w = window(1)
        val hold = WarmWorkspace(WorkspaceMode.MULTITASK, scene(w))
        assertTrue(hold.matches(WorkspaceMode.MULTITASK, scene(w.copy(title = "next"))))
        assertFalse(hold.matches(WorkspaceMode.MULTITASK, scene(w).copy(canvasWidth = 900)))
        assertFalse(hold.matches(WorkspaceMode.MULTITASK, scene(w.copy(state = BridgeProtocol.WinState.MINIMIZED))))
        assertFalse(hold.matches(WorkspaceMode.MULTITASK, scene(w.copy(taskId = 400))))
        assertFalse(hold.matches(WorkspaceMode.MULTITASK, scene(w, window(2))))
        assertFalse(hold.matches(WorkspaceMode.STAGE, scene(w)))
    }

    @Test fun anyOccupiedSlotRequiresReadOnlyReattachmentEvenIfNoVisibleTask() {
        val live = window(1)
        val parked = live.copy(stageParked = true)
        val minimized = live.copy(state = BridgeProtocol.WinState.MINIMIZED)
        val sleeping = live.copy(state = BridgeProtocol.WinState.HIBERNATED)
        for (w in listOf(live, minimized, sleeping)) {
            assertEquals(desktop, WorkspaceSnapshotPolicy.reattachMode(scene(w), desktop, false))
            assertNull(WorkspaceSnapshotPolicy.reattachMode(scene(w), desktop, true))
        }
        assertEquals(stage, WorkspaceSnapshotPolicy.reattachMode(scene(parked), desktop, false))
        assertEquals(multi, WorkspaceSnapshotPolicy.reattachMode(scene(live.copy(multitaskFrame = true)), desktop, false))
        assertNull(WorkspaceSnapshotPolicy.reattachMode(scene(), desktop, false))
    }

    @Test fun explicitShortcutOutranksStaleOwnershipButNeverTriggersWarmReplay() {
        val old = scene(window(1).copy(stageFrame = true))
        val explicit = WorkspaceSnapshotPolicy.entry(old, desktop, multi, manual = false, explicitMode = true)
        assertEquals(multi, explicit.mode)
        assertEquals(stage, explicit.attached)
        assertTrue(explicit.switchesOwner)
        val reconnect = WorkspaceSnapshotPolicy.entry(old, desktop, multi, manual = false, explicitMode = false)
        assertEquals(stage, reconnect.mode)
        assertFalse(reconnect.switchesOwner)
        assertNull(WorkspaceSnapshotPolicy.entry(scene(), desktop, multi, false, true).attached)
        assertNull(WorkspaceSnapshotPolicy.entry(old, desktop, multi, true, false).attached)
    }

    @Test fun adoptedTransientFrameCannotBecomeADesktopLayout() {
        val w = window(1).copy(multitaskFrame = true)
        val fit = MultitaskFit(1, w.appKey, w.frame, 77)
        val state = MultitaskState()
        state.originals = mapOf(1 to MultitaskOriginal(fit, w.frame, w.presentation, hasDesktopFrame = false))
        assertEquals(listOf(2), state.desktopScene(scene(w, window(2))).windows.map { it.windowId })
    }

    @Test fun stageIdentityUsesProfileInstanceAndTaskKindNotOnlyPackageOrActivity() {
        val w = window(1)
        val base = entry(1)
        assertTrue(StageSlotPolicy.matchesInstance(w, base))
        assertFalse(StageSlotPolicy.matchesInstance(w.copy(userId = 999), base))
        assertFalse(StageSlotPolicy.matchesInstance(w.copy(geometryInstanceSlot = 2), base))
        assertFalse(StageSlotPolicy.matchesInstance(w.copy(independentTask = true), base))
        val clone = window(1, 999, 2)
        assertTrue(StageSlotPolicy.matchesInstance(clone, base.copy(userId = 999, geometryInstanceSlot = 2, independentTask = true)))
    }

    @Test fun stageActiveGroupWinsDuplicateIdentityWhileDormantGroupsStayLazy() {
        val active = SavedStageGroup(8, "Work", listOf(entry(1), entry(2).copy(minimized = true),
            entry(3).copy(hibernated = true)))
        val later = SavedStageGroup(2, "Later", listOf(entry(1), entry(4)))
        val saved = SavedStageWorkspace(true, groups = listOf(later, active), activeGroupId = 8)
        assertEquals(listOf(entry(1)), WorkspaceSnapshotPolicy.requests(WorkspaceSnapshot(stage, stage = saved)))
        val plan = StageSlotPolicy.prepare(saved, scene(window(1), window(2).copy(state = BridgeProtocol.WinState.MINIMIZED)),
            area, null, preserveDormant = true) { "Group $it" }
        assertEquals(listOf(2, 8), plan.groups.groups.map { it.id })
        assertEquals(setOf(1, 2), plan.groups.active.windows)
        assertTrue(plan.groups.groups.first().windows.isEmpty())
        assertTrue(plan.groups.transition(8, setOf(1))!!.restore.isEmpty())
    }

    @Test fun stageParkingIsNotUserMinimizationAndFullGroupOrderSurvives() {
        val parked = window(1).copy(stageParked = true, stageFrame = true)
        val minimized = window(2).copy(state = BridgeProtocol.WinState.MINIMIZED)
        val sleeping = window(3).copy(state = BridgeProtocol.WinState.HIBERNATED)
        val groups = StageTaskGroups(listOf(StageTaskGroup(9, "A", setOf(1)),
            StageTaskGroup(8, "B", setOf(2, 3), listOf(entry(4)))), 8)
        val saved = StageSlotPolicy.capture(groups, scene(parked, minimized, sleeping), area, emptyMap(), StageModeConfig())
        assertEquals(listOf(9, 8), saved.groups.map { it.id })
        assertEquals(8, saved.activeGroupId)
        assertFalse(saved.groups.first().windows.single().minimized)
        assertTrue(saved.groups.last().windows[0].minimized)
        assertTrue(saved.groups.last().windows[1].hibernated)
        assertEquals("app.pkg4", saved.groups.last().windows[2].pkg)
    }

    @Test fun dexUsesNormalizedOrientationBaseAndClampsToCurrentCanvas() {
        val w = window(7, 999, 2).copy(orientationBaseFrame = WindowRect(320, 240, 1120, 960), focused = true)
        val saved = WorkspaceSnapshotPolicy.capture(scene(w), desktop)!!
        val entry = saved.windows.single()
        assertEquals(entry.geometryMemoryKey, saved.focusKey)
        assertEquals(WindowRect(200, 320, 700, 1280), WorkspaceSnapshotPolicy.desktopFrame(entry,
            CompositorScene(canvasWidth = 1000, canvasHeight = 1600)))
        assertEquals(WindowRect(0, 0, 1600, 1200), WorkspaceSnapshotPolicy.desktopFrame(
            entry.copy(leftRatio = -.3f, rightRatio = 1.4f, topRatio = 0f, bottomRatio = 1.1f), scene(w)))
    }

    @Test fun dexRejectsTemporaryFramesEmptyScenesAndUnverifiedShells() {
        val w = window(1)
        assertNull(WorkspaceSnapshotPolicy.capture(scene(), desktop))
        for (bad in listOf(w.copy(stageFrame = true), w.copy(stageParked = true), w.copy(multitaskFrame = true),
            w.copy(taskVerified = false), w.copy(displayId = -1))) {
            assertNull(WorkspaceSnapshotPolicy.capture(scene(bad), desktop))
        }
        assertNotNull(WorkspaceSnapshotPolicy.capture(scene(w), desktop))
    }

    @Test fun captureIgnoresSeqTitleSurfaceAndTimeChurnButPreservesLogicalChanges() {
        val w = window(1)
        val initial = WorkspaceSnapshotPolicy.capture(scene(w), desktop)
        val changed = scene(w.copy(title = "new", snapshotVersion = 99, hasSnapshot = true)).copy(seq = 500)
        assertEquals(initial, WorkspaceSnapshotPolicy.capture(changed, desktop))
        assertNotEquals(initial, WorkspaceSnapshotPolicy.capture(
            scene(w.copy(frame = WindowRect(100, 200, 800, 900))), desktop))
    }

    @Test fun multiPersistsRequestedNotDegradedPresetAndUsesCurrentAnchorCapacity() {
        val ids = (1..12).toList()
        val compact = MultitaskLayoutPolicy.plan(400, 850, 1f, 0f, ids, 2, MultitaskPreset.GRID6)!!
        assertNotEquals(MultitaskPreset.GRID6, compact.preset)
        val scene = scene(*ids.map { window(it).copy(multitaskFrame = true) }.toTypedArray())
        val saved = WorkspaceSnapshotPolicy.capture(scene, multi, preset = MultitaskPreset.GRID6, layout = compact)!!
        assertEquals("GRID6", saved.preset)
        assertEquals(ids.map { entry(it).geometryMemoryKey }, saved.order)
        val anchor = compact.slots.keys.first { !compact.isMain(it) }
        assertEquals(entry(anchor).geometryMemoryKey, saved.pageAnchor)
        fun onTablet(page: Int) = MultitaskLayoutPolicy.plan(2400, 1600, 1f, 0f, ids, page, MultitaskPreset.GRID6)
        val newPage = WorkspaceSnapshotPolicy.anchoredPage(saved, anchor, ::onTablet)
        assertTrue(anchor in onTablet(newPage)!!.slots)
        assertTrue(saved.windows.all { it.leftRatio == 0f && it.rightRatio == 1f && it.bottomRatio == 1f })
    }

    @Test fun multiMapsTwinPrimariesToNewIdsBeforeRailAndDoesNotDropExtraWindows() {
        val saved = WorkspaceSnapshot(multi, windows = (1..5).map(::entry), preset = "TWIN",
            order = listOf(3, 2, 4, 1, 5).map { entry(it).geometryMemoryKey })
        val current = scene(window(1).copy(windowId = 101), window(2).copy(windowId = 102),
            window(3).copy(windowId = 103), window(9))
        assertEquals(listOf(103, 102, 101, 9), WorkspaceSnapshotPolicy.restoreOrder(saved, current))
        assertEquals(listOf(3, 2, 4, 1, 5).map(::entry), WorkspaceSnapshotPolicy.requests(saved))
        assertEquals(listOf(9), WorkspaceSnapshotPolicy.restoreOrder(saved, scene(window(9))))
    }

    @Test fun sleepingEntriesSurviveWithoutBeingRelaunchedOrDuplicated() {
        val asleep = entry(2).copy(hibernated = true)
        val collapsed = entry(3).copy(minimized = true)
        val capture = WorkspaceSnapshotPolicy.capture(scene(window(1)), desktop, dormant = listOf(asleep, collapsed))!!
        assertEquals(3, capture.members.size)
        assertEquals(listOf("app.pkg1"), WorkspaceSnapshotPolicy.requests(capture).map { it.pkg })
        val awake = WorkspaceSnapshotPolicy.capture(scene(window(1), window(2)), desktop, dormant = listOf(asleep))!!
        assertEquals(2, awake.members.size)
        assertTrue(awake.windows.none { it.hibernated })
    }

    @Test fun onlyExplicitLastCloseInSameModeBeforeTimeoutCanClear() {
        assertNull(WorkspaceCloseEvidence.record(desktop, emptySet(), emptySet(), 100))
        assertNull(WorkspaceCloseEvidence.record(desktop, setOf(1, 2), setOf(1), 100))
        val evidence = WorkspaceCloseEvidence.record(desktop, setOf(1, 2), setOf(1, 2), 100)!!
        assertFalse(evidence.confirms(desktop, scene(window(1)), 200))
        assertFalse(evidence.confirms(stage, scene(), 200))
        assertFalse(evidence.confirms(desktop, scene(), 6000))
        assertTrue(evidence.confirms(desktop, scene(), 200))
    }

    @Test fun modeSwitchCancelsOldInputEpochAndChangingSlotResetsOnlySessionOwnedOrder() {
        val ui = WorkspaceUiState(0L)
        ui.memory.moveToSlot(1)
        ui.multitask.order = listOf(11, 22)
        ui.multitask.page = 1
        val before = ui.memory.epoch
        ui.switchWorkspace(WorkspaceMode.MULTITASK)
        assertTrue(ui.memory.epoch > before)
        ui.memory.moveToSlot(1)
        assertEquals(listOf(11, 22), ui.multitask.order)
        ui.memory.moveToSlot(3)
        assertTrue(ui.multitask.order.isEmpty())
        assertEquals(0, ui.multitask.page)
    }
}
