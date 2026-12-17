package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import org.junit.Assert.*
import org.junit.Test

class MultitaskSplitTest {
    private val stacked = MultitaskPreset.STACKED
    private val right = MultitaskPreset.STACKED_RIGHT
    private val ids = (1..12).toList()

    private fun plan(
        w: Int = 1440, h: Int = 3200, density: Float = 3.5f, preset: MultitaskPreset = stacked,
        ratio: Int = 0, order: List<Int> = ids, page: Int = 0, focus: Int = 1,
    ) = MultitaskLayoutPolicy.plan(w, h, density, 28f, order, page, preset, focus, splitPermille = ratio)!!

    private fun scene(focus: Int = 1, members: List<Int> = ids) = CompositorScene(
        windows = members.map { i -> CompositorWindow(i, "sample.app$i", "Home", "Sample",
            BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING,
            WindowRect(0, 0, 900, 1300), 900, 1300, 320, i, i, i, i == focus, 0L, false,
            multitaskFrame = false, taskVerified = true) })

    private fun WindowRect.center() = Offset(left + width / 2f, top + height / 2f)

    @Test fun phoneEntryOffersPinnedVideoAboveControlsAndASecondAppBesidePreviews() {
        assertTrue(stacked in MultitaskLayoutPolicy.availablePresets(365f, 680f))
        assertTrue(right in MultitaskLayoutPolicy.availablePresets(365f, 680f))
        val layout = plan()
        val upper = layout.slots.getValue(1)
        val lower = layout.slots.getValue(2)
        val rail = layout.slots.getValue(3)
        assertEquals(WindowRect(0, 98, 1440, 908), upper)
        assertEquals(upper.bottom, layout.toolbar.top)
        assertEquals(168, layout.toolbar.height)
        assertEquals(layout.toolbar.bottom, lower.top)
        assertEquals(lower.top, rail.top)
        assertEquals(0, rail.left)
        assertEquals(rail.right, lower.left)
        assertEquals(1440, lower.right)
        assertEquals(3200, lower.bottom)
        val mirrored = plan(preset = right)
        assertEquals(upper, mirrored.main)
        assertEquals(0, mirrored.slots.getValue(2).left)
        assertEquals(1440, mirrored.slots.getValue(3).right)
        assertEquals(layout.main, plan(page = 1).main)
        assertEquals(lower, plan(page = 1).slots[2])
    }

    @Test fun noApplicationIsCreatedToFillASecondPaneAndARealAppCanBeDroppedThere() {
        val empty = plan(order = emptyList())
        assertTrue(empty.slots.isEmpty())
        assertEquals(2, empty.mainCapacity)
        val one = plan(order = listOf(1))
        assertNotNull(one.split)
        assertEquals(one.toolbar.top, one.main.bottom)
        assertEquals(one.toolbar.bottom, one.emptyLower!!.top)
        assertEquals(listOf(1), one.slots.keys.toList())
        assertNull(one.drop(1, one.emptyLower!!.center()))
        assertEquals(listOf(1), multitaskFitTargets(scene(1, listOf(1)), one, 1).map { it.id })
        val two = plan(order = listOf(1, 2))
        assertNull(two.emptyLower)
        assertEquals(one.main, two.main)
        assertEquals(one.newAppRail, two.slots[2])
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, one.launchTarget(one.newAppRail!!.center()))
        assertFalse(one.isRailDestination(MultitaskLayout.NEW_RAIL_TARGET))
        assertEquals(listOf(1, 2), one.reconcile(scene(2, listOf(1, 2)), 1))
        assertEquals(1, two.launchTarget(two.main.center()))
        assertEquals(2, two.launchTarget(two.slots.getValue(2).center()))
        assertNull(two.launchTarget(two.toolbar.center()))
    }

    @Test fun onlyExplicitPlacementCanDisplaceTheTopApp() {
        val layout = plan(order = ids.take(4))
        assertEquals(listOf(1, 3, 2, 4), layout.reconcile(scene(3, ids.take(4)), 1))
        assertEquals(listOf(1, 5, 2, 3, 4), layout.reconcile(scene(5, ids.take(5)), 1))
        assertEquals(listOf(1, 3, 4), layout.reconcile(scene(3, listOf(1, 3, 4)), 1))
        val replaceUpper = layout.placeExisting(3, 1) as MultitaskDrop.Activate
        assertEquals(0, replaceUpper.mainIndex)
        assertEquals(listOf(3, 2, 1, 4), MultitaskLayoutPolicy.reconcilePanes(layout.order,
            scene(3, ids.take(4)), 2, 2, requested = replaceUpper, pinFirst = true))
        assertEquals(listOf(3, 2, 4), layout.reconcile(scene(2, listOf(2, 3, 4)), 2))
    }

    @Test fun draggingEitherAppOntoTheOtherExchangesOnceWithoutReorderingPreviews() {
        val layout = plan()
        for ((source, target) in listOf(1 to 2, 2 to 1)) {
            val drag = MultitaskDrag(layout, source, layout.toolbar.center())
            assertNull(drag.target)
            drag.move(layout.slots.getValue(target).center())
            assertEquals(target, drag.target)
            val result = drag.release() as MultitaskDrop.Reorder
            assertEquals(listOf(2, 1) + ids.drop(2), result.order)
            assertNull(drag.release())
            val swapped = plan(order = result.order)
            assertEquals(layout.main, swapped.slots[2])
            assertEquals(layout.slots[2], swapped.slots[1])
            assertEquals(result.order, swapped.reconcile(scene(1), 1))
        }
        assertNull(layout.drop(1, layout.toolbar.center()))
        assertNull(layout.drop(1, Offset(-10f, 10f)))
        assertNull(layout.drop(1, Offset(Float.NaN, 1f)))
    }

    @Test fun resizeMovesOnlyPreviewThenCommitsOnceAndKeepsNativeQuota() {
        val layout = plan()
        val state = MultitaskState().apply { order = layout.order; currentLayout = layout }
        val drag = state.beginSplit(layout)!!
        assertNull(state.beginSplit(layout))
        val source = scene()
        val targets = multitaskFitTargets(source, layout, 1)
        assertEquals(listOf(1, 2), targets.map { it.id })
        assertEquals(layout.slots[2], targets.last().area)
        repeat(100) { drag.move(3f) }
        drag.move(Float.NaN)
        assertEquals(1110, drag.height)
        assertEquals(targets, multitaskFitTargets(source, state.currentLayout, 1))
        val ratio = state.endSplit(drag, true)!!
        assertNull(state.endSplit(drag, true))
        val next = plan(ratio = ratio)
        assertEquals(1110.0, next.main.height.toDouble(), 2.0)
        val after = multitaskFitTargets(source, next, 1)
        assertEquals(2, after.size)
        assertTrue(after.all { it.area == next.slots[it.id] })
        val scarce = source.copy(maxVdCount = 1, softVdBudget = 1)
        assertEquals(2, multitaskFitTargets(scarce, plan(focus = 2), 1).single().id)
        val sleeping = source.copy(windows = source.windows.map {
            if (it.windowId == 2) it.copy(state = BridgeProtocol.WinState.HIBERNATED) else it })
        assertEquals(listOf(1), multitaskFitTargets(sleeping, layout, 1).map { it.id })
    }

    @Test fun minimumAndMaximumAreReachableAndDraggingNearDefaultOrHalfSnapsExactly() {
        val layout = plan(ratio = 350)
        val split = layout.split!!
        assertEquals(split.minimum, split.snap(-100_000))
        assertEquals(split.maximum, split.snap(100_000))
        assertEquals(split.defaultHeight, split.snap(split.defaultHeight + split.snapDistance))
        assertEquals(split.extent / 2, split.snap(split.extent / 2 - split.snapDistance))
        val drag = MultitaskSplitDrag(layout)
        drag.move(100_000f)
        assertEquals(split.maximum, drag.height)
        assertEquals(800, drag.result())
        val state = MultitaskState().apply { currentLayout = layout; order = layout.order }
        val cancelled = state.beginSplit(layout)!!
        cancelled.move(-100_000f)
        assertEquals(split.minimum, cancelled.height)
        assertNull(state.endSplit(cancelled, false))
        assertNull(state.endSplit(cancelled, true))
        assertFalse(state.interacting)
    }

    @Test fun slotChangeRotationEscapeAndModeSwitchRejectLateRelease() {
        val ui = WorkspaceUiState(0)
        ui.multitaskRequested = true
        ui.memory.moveToSlot(0)
        val state = ui.multitask
        val layout = plan()
        fun start(): MultitaskSplitDrag {
            state.currentLayout = layout
            state.order = layout.order
            val drag = state.beginSplit(layout)!!
            drag.move(170f)
            return drag
        }
        val escape = start()
        assertTrue(ui.localOverlayNeedsFocus(false))
        assertTrue(ui.hasAnyOpenOverlay())
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(state.endSplit(escape, true))
        val rotated = start()
        state.currentLayout = plan(3200, 1440)
        assertNull(state.endSplit(rotated, true))
        val slot = start()
        state.restoredSplitPermille = 314
        ui.memory.moveToSlot(1)
        assertNull(state.restoredSplitPermille)
        assertNull(state.endSplit(slot, true))
        val mode = start()
        ui.stageRequested = true
        assertNull(state.endSplit(mode, true))
        assertFalse(state.interacting)
        assertNull(state.beginSplit(plan(ratio = 720)))
        state.drag = MultitaskDrag(layout, 1, Offset.Zero)
        assertNull(state.beginSplit(layout))
    }

    @Test fun boundsOnRotatedTabletPhoneAndDesktopNeverLeaveGapsOrChangeOrder() {
        val displays = listOf(Triple(1440, 3200, 3.5f), Triple(3200, 1440, 3.5f), Triple(720, 1600, 3f),
            Triple(1600, 2560, 2f), Triple(2560, 1600, 2f), Triple(3440, 1440, 1.25f))
        for ((w, h, d) in displays) for (preset in listOf(stacked, right)) {
            for (n in 2..12) for (ratio in listOf(0, 200, 367, 500, 800)) {
                val layout = plan(w, h, d, preset, ratio, ids.take(n), page = 8)
                val split = requireNotNull(layout.split)
                val rectangles = layout.slots.values + layout.toolbar
                assertTrue(StageVacancyPolicy.disjoint(rectangles))
                assertEquals((h - layout.workspaceTop) * w, rectangles.sumOf { it.width * it.height })
                assertEquals(ids.take(n), layout.order)
                assertEquals(w, layout.main.width)
                assertTrue(layout.mainIds.all { layout.slots.getValue(it).height >= 260 })
                assertTrue(split.height in split.minimum..split.maximum)
                assertTrue(layout.railCapacity in 1..10)
                assertEquals(2, layout.mainIds.size)
            }
        }
        val short = plan(1200, 420, 1f, ratio = 300)
        assertNull(short.split)
        assertEquals(MultitaskPreset.TWIN_LEFT, short.preset)
        assertEquals(300, short.splitPermille)
    }

    @Test fun ratiosArePerSlotAndPresetAndSurvivePortableWorkspaceMemory() {
        val initial = ProfileStoreState()
        val book = MultitaskLayoutBook("STACKED").withSplit(stacked, 310).withSplit(right, 420)
        val active = initial.withMultitaskLayouts(0, MultitaskLayoutBook(), book)!!
        val cold = ProfileConfigCodec.fromJson(ProfileConfigCodec.toJson(active))!!
        assertEquals(310, cold.slots[0].multitaskLayouts.splitFor(stacked))
        assertEquals(420, cold.slots[0].multitaskLayouts.splitFor(right))
        assertEquals(0, cold.slots[1].multitaskLayouts.splitFor(stacked))
        assertEquals(0, book.withSplit(stacked, 0).splitFor(stacked))
        assertEquals(0, book.withSplit(stacked, Int.MAX_VALUE).splitFor(stacked))
        assertNull(active.withMultitaskLayouts(1, book, MultitaskLayoutBook()))
        val mode = WorkspaceLaunchMode.MULTITASK
        val layout = plan(preset = right, ratio = 420, page = 1)
        val snapshot = WorkspaceSnapshotPolicy.capture(scene(), mode, preset = right, layout = layout)!!
        val key = WorkspaceMemoryKey(0, mode)
        val saved = WorkspaceMemoryState().change(key) { WorkspaceMemoryEntry(WorkspaceMemoryPolicy.CONTINUE, snapshot) }
        val restored = WorkspaceMemoryCodec.decode(WorkspaceMemoryCodec.encode(saved))!!.automatic(0, mode)!!
        assertEquals("STACKED_RIGHT", restored.preset)
        assertEquals(420, restored.splitPermille)
        assertEquals(layout.slots, plan(preset = right, ratio = restored.splitPermille, page = restored.page).slots)
    }
}
