package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import org.junit.Assert.*
import org.junit.Test

class MultitaskGridPlannerTest {
    private fun grid(
        spec: MultitaskGrid? = null, w: Int = 2560, h: Int = 1600, d: Float = 2f,
        count: Int = 12, page: Int = 0, preset: MultitaskPreset = MultitaskPreset.TWIN,
    ) = MultitaskLayoutPolicy.plan(w, h, d, 28f, (1..count).toList(), page, preset, custom = spec)!!

    private fun scene(focus: Int, ids: List<Int> = (1..12).toList()): CompositorScene = CompositorScene(
        windows = ids.map { i -> CompositorWindow(i, "example.pkg$i", "Main", "Test",
            BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING,
            WindowRect(0, 0, 900, 1300), 900, 1300, 320, i, i, i, i == focus, 0L, false,
            multitaskFrame = false, taskVerified = true) })

    @Test fun tabletTwinUsesTwoColumnsAndTenSlotsWithoutChangingMainAspectOrPaging() {
        val plan = grid()
        assertEquals(1, plan.pages)
        assertEquals(10, plan.railCapacity)
        assertEquals(listOf(1, 2), plan.mainIds)
        val previews = plan.slots.filterKeys { !plan.isMain(it) }.values
        assertEquals(2, previews.map { it.left }.distinct().size)
        assertEquals(5, previews.map { it.top }.distinct().size)
        for (r in previews) {
            val (w, h) = MultitaskLayoutPolicy.contentFit(plan.main.width, plan.main.height, r.width, r.height)
            assertTrue(r.width - w <= 2 && r.height - h <= 2)
        }
    }

    @Test fun eightSlotsPageOnlyWhenNecessaryAndLeavingOnePaneDoesNotLeaveBlankCards() {
        val spec = MultitaskGrid(railRows = 4)
        val first = grid(spec)
        val last = grid(spec, page = 10)
        assertEquals(8, first.railCapacity)
        assertEquals(2, first.pages)
        assertEquals(1, last.page)
        assertEquals(listOf(1, 2, 11, 12), last.slots.keys.toList())
        assertEquals(first.main, last.main)
        assertEquals(1, grid(spec, count = 10).pages)
        assertEquals(0, grid(spec, count = 9, page = 1).page)
        assertEquals(1, grid(spec, count = 1).slots.size)
    }

    @Test fun fourSidesHonorInsetsAndMinTouchSizeOnSmallLargeAndUltrawideDisplays() {
        val displays = listOf(Triple(720, 1600, 3f), Triple(3200, 1440, 3.5f), Triple(1440, 3200, 3.5f),
            Triple(2560, 1600, 2f), Triple(3440, 1440, 1.25f), Triple(1920, 1080, 1.5f))
        for ((w, h, density) in displays) for (edge in MultitaskRailEdge.entries) {
            for (spec in listOf(MultitaskGrid(2, 2, 5, 2, edge), MultitaskGrid(5, 2, 2, 5, edge))) {
                for (n in 1..22) for (p in 0..1) {
                    val layout = grid(spec, w, h, density, n, p)
                    val areas = layout.slots.values
                    assertTrue(StageVacancyPolicy.disjoint(areas))
                    assertTrue(areas.all { it.top >= layout.toolbar.bottom && it.left >= 0 && it.right <= w && it.bottom <= h })
                    assertEquals(w.toLong() * (h - layout.toolbar.bottom), areas.sumOf { it.width.toLong() * it.height })
                    assertTrue(areas.all { minOf(it.width, it.height) >= 48 * density })
                    assertEquals(n.coerceAtMost(layout.mainCapacity), layout.mainIds.size)
                    assertTrue(layout.primary in layout.mainIds)
                    assertTrue(layout.railCapacity in 1..10)
                    assertTrue(areas.size <= layout.mainCapacity + layout.railCapacity)
                }
            }
        }
    }

    @Test fun sameTabletWithFourOrFivePreviewsDoesNotReserveAnEmptySecondColumn() {
        for (count in listOf(4, 5, 6, 8, 10)) {
            val plan = grid(count = 2 + count)
            assertEquals(10, plan.railCapacity)
            assertEquals(1, plan.pages)
            val previews = plan.slots.filterKeys { !plan.isMain(it) }.values
            assertEquals(count, previews.size)
            assertEquals(if (count <= 5) 1 else 2, previews.map { it.left }.distinct().size)
            for (r in previews) {
                val (w, h) = MultitaskLayoutPolicy.contentFit(plan.main.width, plan.main.height, r.width, r.height)
                assertTrue("count=$count rect=$r fit=$w x $h", r.width - w <= 2 && r.height - h <= 2)
            }
        }
        assertEquals(grid(count = 2).newAppRail, grid(count = 3).slots[3])
    }

    @Test fun placementMenuTargetsOnlyExistingPanesAndDoesNotInventEmptyPreviewTransactions() {
        val partial = grid(count = 1)
        assertNull(partial.previewTarget(null))
        assertFalse(partial.isRailDestination(MultitaskLayout.NEW_RAIL_TARGET))
        val full = grid(count = 2)
        assertNull(full.previewTarget(1))
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, full.previewTarget(null))
        assertTrue(full.isRailDestination(MultitaskLayout.NEW_RAIL_TARGET))
        assertFalse(full.isRailDestination(1))
        val page = grid(count = 16, page = 1)
        assertEquals(13, page.previewTarget(2))
        assertNull(page.previewTarget(14))
        assertEquals(MultitaskDrop.Activate(13, 1), page.placeExisting(2, 13))
        assertEquals(MultitaskDrop.Activate(6, 0), page.placeExisting(6, 1))
        assertNull(page.placeExisting(99, 2))
        assertNull(page.placeExisting(3, 4))
        assertNull(page.placeExisting(1, 1))
        val swapped = (page.placeExisting(1, 2) as MultitaskDrop.Reorder).order
        assertEquals(listOf(2, 1), swapped.take(2))
        assertEquals(page.order.drop(2), swapped.drop(2))
        val added = MultitaskLayoutPolicy.insertLaunchedApp(page.order, 17, 13, 2)
        assertEquals(listOf(1, 2), added.take(2))
        assertEquals(listOf(17, 13, 14), added.drop(12).take(3))
    }

    @Test fun switchingModesOrSlotsCancelsPlacementWithoutErasingSavedGeometry() {
        val ui = WorkspaceUiState(0)
        ui.multitaskRequested = true
        val state = ui.multitask
        state.applyPreset(MultitaskGrid(1, 2, 5, 2).key())
        val key = state.requestedKey
        state.launchHoldPrimary = 4
        state.launchInProgress = true
        state.pendingMainTarget = MultitaskDrop.Activate(2, 1)
        val generation = state.modeGeneration
        ui.stageRequested = true
        assertTrue(state.modeGeneration > generation)
        assertNull(state.launchHoldPrimary)
        assertNull(state.pendingMainTarget)
        assertFalse(state.launchInProgress)
        assertEquals(key, state.requestedKey)
        ui.multitaskRequested = true
        ui.memory.moveToSlot(0)
        state.launchHoldPrimary = 1
        state.launchInProgress = true
        ui.memory.moveToSlot(1)
        assertNull(state.launchHoldPrimary)
        assertFalse(state.launchInProgress)
        assertNull(state.overrideKey)
    }

    @Test fun pointerLiftCommitsOnceAndCancellationNeverDispatchesADrop() {
        val controller = io.github.lengsukq.opaldesk.ui.SpotlightDragController(holdForContext = true)
        val calls = mutableListOf<String>()
        controller.onStart = { calls += "start:" + it.appKey }
        controller.onMove = { calls += "move" }
        controller.onCancel = { calls += "cancel" }
        controller.onDrop = { calls += "commit:" + it.appKey }
        controller.start("a", "App", null, Offset.Zero)
        controller.start("b", "App 2", null, Offset.Zero)
        controller.move(Offset(300f, 40f))
        controller.end(Offset(420f, 600f))
        controller.cancel()
        controller.start("b", "App 2", null, Offset.Zero)
        controller.cancel()
        controller.end(Offset(200f, 900f))
        assertEquals(listOf("start:a", "move", "commit:a", "start:b", "cancel"), calls)
    }

    @Test fun focusMovesOnlyTheChosenPaneAndMultiPaneDragUsesActualSlot() {
        val layout = grid(MultitaskGrid(2, 2))
        assertEquals(4, layout.mainCapacity)
        val r = layout.slots.getValue(4)
        val point = Offset(r.left + .5f * r.width, r.top + .5f * r.height)
        val drop = MultitaskDrop.Activate(7, 3)
        assertEquals(drop, layout.drop(7, point))
        assertEquals(4, layout.launchTarget(point))
        val updated = MultitaskLayoutPolicy.reconcilePanes(layout.order, scene(7), 4, 2, requested = drop)
        assertEquals(listOf(1, 2, 3, 7, 5, 6, 4, 8, 9, 10, 11, 12), updated)
        assertEquals(updated, MultitaskLayoutPolicy.reconcilePanes(updated, scene(3), 4, 7))
        val closed = MultitaskLayoutPolicy.reconcilePanes(updated, scene(7, layout.order - 2), 4, 7)
        assertEquals(listOf(1, 5, 3, 7), closed.take(4))
    }

    @Test fun previewCapacityDoesNotOverrideDisplayQuotaOrWakeSleepingApps() {
        val layout = grid()
        val src = scene(1).copy(maxVdCount = 6, softVdBudget = 3)
        val sleeping = src.copy(windows = src.windows.map {
            if (it.windowId == 3) it.copy(state = BridgeProtocol.WinState.HIBERNATED) else it })
        val fits = multitaskFitTargets(sleeping, layout, 88)
        assertEquals(listOf(1, 2, 4), fits.map { it.id })
        assertEquals(listOf(1, 2), multitaskFitTargets(src.copy(resourceProtected = true), layout, 88).map { it.id })
        assertTrue(multitaskFitTargets(src.copy(maxVdCount = 1), layout, 88).size <= 1)
    }

    @Test fun portableWorkspaceSnapshotRestoresSavedDimensionsEvenWhenNamedPresetWasRemoved() {
        val spec = MultitaskGrid(2, 2, 4, 2, MultitaskRailEdge.LEFT)
        val layout = grid(spec)
        val saved = WorkspaceSnapshotPolicy.capture(scene(1), WorkspaceLaunchMode.MULTITASK, layout = layout)!!
        assertEquals(spec, MultitaskGrid.fromKey(saved.preset))
        val restored = grid(MultitaskGrid.fromKey(saved.preset))
        assertEquals(layout.slots, restored.slots)
        assertEquals(layout.order, WorkspaceSnapshotPolicy.restoreOrder(saved, scene(1)))
    }
}
