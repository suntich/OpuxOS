package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorSceneParser
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class MultitaskWorkspaceTest {
    private fun window(id: Int, focus: Boolean = false, minimized: Boolean = false, z: Int = id) =
        CompositorWindow(id, "same.pkg", "Activity", "App", if (minimized) BridgeProtocol.WinState.MINIMIZED
            else BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING,
            WindowRect(16, 32, 610, 700), 594, 632, 160, id, id, z, focus, 0L, false)
    private fun scene(vararg windows: CompositorWindow) = CompositorScene(windows = windows.toList())
    private fun plan(w: Int = 390, h: Int = 820, count: Int = 4, page: Int = 0, d: Float = 1f) =
        MultitaskLayoutPolicy.plan(w, h, d, 28f, (1..count).toList(), page)!!
    private fun WindowRect.center() = Offset((left + right) / 2f, (top + bottom) / 2f)

    @Test fun modeEntryClearsTransientUiAndKeepsWorkspaceIndependent() {
        val ui = WorkspaceUiState(0)
        assertEquals(WorkspaceMode.DESKTOP, ui.workMode)
        ui.showControlCenter = true
        ui.isWidgetEditMode = true
        ui.showWidgetStore = true
        ui.multitaskRequested = true
        assertEquals(WorkspaceMode.MULTITASK, ui.workMode)
        assertFalse(ui.stageRequested || ui.showControlCenter || ui.isWidgetEditMode || ui.showWidgetStore)
        assertNull(ui.stage.groups)
        ui.toggleAppPicker()
        assertTrue(ui.showAppDrawer)
        assertFalse(ui.stage.addAppPicker)
        ui.multitask.order = listOf(1, 3, 2)
        ui.multitask.drag = MultitaskDrag(plan(), 1, Offset.Zero)
        ui.stageRequested = true
        assertFalse(ui.multitaskRequested || ui.showAppDrawer)
        assertNull(ui.multitask.drag)
        assertEquals(WorkspaceMode.STAGE, ui.workMode)
        ui.multitaskRequested = true
        assertEquals(listOf(1, 3, 2), ui.multitask.order)
        ui.multitaskRequested = false
        assertEquals(WorkspaceMode.DESKTOP, ui.workMode)
    }

    @Test fun overviewAndSnapNeverSendDesktopTilingWhileManaged() {
        val ui = WorkspaceUiState(0)
        ui.multitaskRequested = true
        assertTrue(WorkspaceWindowActions.requestSnap(ui, 1, BridgeProtocol.Presentation.MAXIMIZED))
        assertTrue(WorkspaceWindowActions.requestTiling(ui, io.github.lengsukq.opaldesk.protocol.WindowTilingLayout.SPLIT_2_COLS))
        assertNull(ui.stage.snapRequest)
        assertNull(ui.stage.tilingRequest)
        ui.multitask.drag = MultitaskDrag(plan(), 1, Offset.Zero)
        assertTrue(ui.localOverlayNeedsFocus(false))
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(ui.multitask.drag)
        ui.multitaskRequested = false
        assertFalse(WorkspaceWindowActions.requestSnap(ui, 1, BridgeProtocol.Presentation.MAXIMIZED))
    }

    @Test fun distinctInstancesSwapOnlyOnceAfterFocusConfirmation() {
        val first = listOf(1, 2, 3, 4)
        val switched = scene(window(1), window(2), window(3, focus = true), window(4))
        val update = MultitaskLayoutPolicy.reconcile(first, switched)
        assertEquals(listOf(3, 2, 1, 4), update)
        assertEquals(update, MultitaskLayoutPolicy.reconcile(update, switched.copy(windows = switched.windows.reversed())))
        val launch = scene(window(1), window(2), window(3), window(4), window(5, focus = true))
        assertEquals(listOf(5, 3, 2, 1, 4), MultitaskLayoutPolicy.reconcile(update, launch))
    }

    @Test fun closedMinimizedOrParkedWindowsCannotSurviveAsPrimaryOrDropTargets() {
        val initial = listOf(1, 2, 3, 4)
        val next = scene(window(2, minimized = true), window(3, true), window(4).copy(stageParked = true))
        assertEquals(listOf(3), MultitaskLayoutPolicy.reconcile(initial, next))
        assertTrue(MultitaskLayoutPolicy.reconcile(initial, scene()).isEmpty())
        assertTrue(plan(count = 0).slots.isEmpty())
        assertEquals(plan(count = 1).main, plan(count = 1).slots.getValue(1))
    }

    @Test fun dragMainToPreviewAndPreviewToMainProduceOneFocusIntent() {
        val layout = plan()
        assertEquals(MultitaskDrop.Activate(3), layout.drop(1, layout.slots.getValue(3).center()))
        assertEquals(MultitaskDrop.Activate(3), layout.drop(3, layout.main.center()))
        assertEquals(listOf(1,2,3,4), layout.order)
    }

    @Test fun toolbarShortcutTargetsEmptyMainAndRailWithoutClosingExistingApp() {
        val app = InstalledAppEntry("new.pkg", "Activity", "New")
        val empty = plan(count = 0)
        val launch = MultitaskDrag(empty, -1, Offset.Zero, app)
        launch.move(empty.main.center())
        assertEquals(0, launch.releaseLaunch())
        assertNull(launch.releaseLaunch())
        val layout = plan()
        val drag = MultitaskDrag(layout, -1, Offset.Zero, app)
        drag.move(layout.slots.getValue(3).center())
        assertEquals(3, drag.releaseLaunch())
        assertEquals(listOf(1, 2, 5, 3, 4), MultitaskLayoutPolicy.insertLaunchedApp(layout.order, 5, 3))
        assertEquals(listOf(5, 1, 2, 3, 4), MultitaskLayoutPolicy.insertLaunchedApp(layout.order, 5, 1))
        val newFocus = scene(window(1), window(2), window(5, focus = true))
        assertEquals(listOf(1, 2, 5), MultitaskLayoutPolicy.reconcile(listOf(1, 2, 5), newFocus, 1))
        assertNull(layout.launchTarget(layout.toolbar.center()))
        val single = plan(count = 1)
        val rail = single.newAppRail!!
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, single.launchTarget(rail.center()))
        assertEquals(single.newAppRail, plan(count = 2).slots.getValue(2))
        assertEquals(listOf(1, 5), MultitaskLayoutPolicy.insertLaunchedApp(listOf(1), 5, MultitaskLayout.NEW_RAIL_TARGET))
    }

    @Test fun draggingBetweenCardsReordersWithoutFocusing() {
        val layout = plan()
        assertEquals(MultitaskDrop.Reorder(listOf(1,3,4,2)), layout.drop(2, layout.slots.getValue(4).center()))
        assertEquals(MultitaskDrop.Reorder(listOf(1,4,2,3)), layout.drop(4, layout.slots.getValue(2).center()))
    }

    @Test fun invalidDropsGapsAndMissingSourcesAreNoOps() {
        val layout = plan()
        for (p in listOf(Offset(-1f,-1f), Offset(Float.NaN, 0f), layout.toolbar.center(), layout.main.center(),
            Offset(layout.slots.getValue(2).right.toFloat(), layout.slots.getValue(2).top.toFloat()))) {
            assertNull(layout.drop(1, p))
        }
        assertNull(layout.drop(99, layout.main.center()))
        assertNull(MultitaskLayoutPolicy.plan(0, 100, 1f, 0f, listOf(1), 0))
    }

    @Test fun railAndOrderSurvivePortraitLandscapeTinyAndPageChanges() {
        val portrait = plan()
        assertFalse(portrait.horizontalRail)
        assertEquals(.25f, portrait.slots.getValue(2).width / portrait.toolbar.width.toFloat(), .01f)
        val landscape = plan(1100, 600)
        assertEquals(portrait.order, landscape.order)
        assertFalse(landscape.horizontalRail)
        assertTrue(plan(320, 640).horizontalRail)
        assertEquals(1, plan(280, 200).slots.size)
        val overflow = plan(count = 6, page = 8)
        assertEquals(1, overflow.page)
        assertEquals(setOf(1, 5, 6), overflow.slots.keys)
        assertEquals(0, plan(count = 3, page = overflow.page).page)
    }

    @Test fun everyPlanKeepsAllVisibleCardsInsideSafeBoundsAndDisjoint() {
        for (w in listOf(280,320,360,390,500,800,1280,1680)) for (h in listOf(200,320,420,650,1080,1280))
            for (d in listOf(.75f, 1f, 1.5f, 2.75f)) for (count in 1..7) {
                val layout = plan((w*d).toInt(), (h*d).toInt(), count, 0, d)
                val maxPreview = if (w >= 600 && h >= 436) 10 else 3
                assertTrue(layout.railCapacity in 0..maxPreview)
                assertEquals(minOf(count, layout.railCapacity + 1), layout.slots.size)
                assertEquals(1, layout.primary)
                val bounds = layout.slots.values + layout.toolbar
                assertTrue(StageVacancyPolicy.disjoint(bounds))
                assertTrue(bounds.all { !it.isEmpty && it.top >= 28*d && it.left >= 0 && it.bottom <= h*d && it.right <= w*d })
            }
    }

    @Test fun previewFitsEntireSourceWithoutCropOrDistortion() {
        assertEquals(100 to 50, MultitaskLayoutPolicy.contentFit(200, 100, 100, 100))
        assertEquals(50 to 100, MultitaskLayoutPolicy.contentFit(100, 200, 100, 100))
        assertEquals(100 to 100, MultitaskLayoutPolicy.contentFit(100, 100, 100, 100))
        assertEquals(1 to 1, MultitaskLayoutPolicy.contentFit(0, 0, 0, 0))
    }
    @Test fun animatedPaneChangesKeepPreviewPixelsUniformlyScaled() {
        val sx = 2f
        val sy = .5f
        val (cx, cy) = WindowGeometryScales.aspectCorrection(sx, sy, 100, 50, 100, 100)
        assertEquals(sx * cx, sy * cy, .0001f)
        assertTrue(100 * sx * cx <= 100 * sx)
        assertTrue(50 * sy * cy <= 100 * sy)
        assertEquals(1f to 1f, WindowGeometryScales.aspectCorrection(1f, 1f, 100, 50, 100, 100))
    }
    @Test fun switchingPreparedAppsKeepsIdenticalNativeFitTargets() {
        val first = scene(*(1..4).map { window(it, focus = it == 1).copy(multitaskFrame = false) }.toTypedArray())
        val layout = plan(1000, 900)
        val before = multitaskFitTargets(first, layout, 3)
        val switched = first.copy(windows = first.windows.map { it.copy(focused = it.windowId == 3) })
        val swapped = MultitaskLayoutPolicy.plan(1000, 900, 1f, 28f, listOf(3, 2, 1, 4), 0)!!
        assertEquals(4, before.size)
        assertEquals(before, multitaskFitTargets(switched, swapped, 3))
        val pressure = switched.copy(memoryPressure = 2)
        assertEquals(listOf(3), multitaskFitTargets(pressure, swapped, 3).map { it.id })
        val asleep = switched.copy(windows = switched.windows.map {
            if (it.windowId == 2) it.copy(state = BridgeProtocol.WinState.HIBERNATED) else it
        })
        assertFalse(multitaskFitTargets(asleep, swapped, 3).any { it.id == 2 })
    }

    @Test fun recreatedStageOwnerIsReleasedBeforeFittingThePortraitMainPane() {
        val parsed = CompositorSceneParser.parse("""{"windows":[
            {"windowId":5,"pkg":"sample.app","userId":999,"state":"LIVE","displayId":89,"taskId":11223,
             "stageFrame":true,"stageParked":false,"multitaskFrame":false,"contentW":1440,"contentH":2674},
            {"windowId":2,"pkg":"old.app","stageParked":true},
            {"windowId":1,"pkg":"legacy.app"}
        ]}""")
        val old = parsed.windows.first { it.windowId == 5 }
        assertEquals(StageOrphan(5, old.appKey, parked = false), old.stageOrphan())
        assertFalse(old.copy(state = BridgeProtocol.WinState.MINIMIZED).stageOrphan()!!.parked)
        assertTrue(parsed.windows.first { it.windowId == 2 }.stageOrphan()!!.parked)
        assertNull(parsed.windows.first { it.windowId == 1 }.stageOrphan())
        assertNull(old.copy(multitaskFrame = true).stageOrphan())
        val layout = MultitaskLayoutPolicy.plan(1440, 3200, 3.5f, 0f, listOf(5, 2, 6, 7), 0)!!
        assertTrue(multitaskFitTargets(scene(old), layout, 17).isEmpty())
        val released = old.copy(stageFrame = false)
        assertNull(released.stageOrphan())
        val fit = multitaskFitTargets(scene(released), layout, 17).single()
        assertEquals(1080, fit.area.width)
        assertEquals(2892, fit.area.height)
        assertFalse(fit.confirmedBy(released.copy(multitaskFrame = true)))
        val staleBuffer = released.copy(multitaskFrame = true, frame = fit.area)
        assertFalse(fit.confirmedBy(staleBuffer))
        assertTrue(fit.confirmedBy(staleBuffer.copy(contentWidth = 1080, contentHeight = 2892)))
        assertTrue(fit.confirmedBy(staleBuffer.copy(contentWidth = 1350, contentHeight = 3616)))
        assertTrue(multitaskFitTargets(scene(released.copy(renderResolutionPinned = true)), layout, 17).isEmpty())
    }

    @Test fun rejectedFitCanRetryOnReattachmentOrTaskConfirmationButNotFocusNoise() {
        val w = window(1).copy(multitaskFrame = false, taskVerified = false)
        val fit = multitaskFitTargets(scene(w), plan(), 9).single()
        val failed = MultitaskFitAttempt(fit, w)
        assertEquals(failed, MultitaskFitAttempt(fit, w.copy(focused = true, zOrder = 10)))
        assertNotEquals(failed, MultitaskFitAttempt(fit, w.copy(taskVerified = true)))
        assertNotEquals(failed, MultitaskFitAttempt(fit, w.copy(taskId = 22)))
        assertNotEquals(failed, MultitaskFitAttempt(fit, w.copy(displayUniqueId = "new-lease")))
        assertNotEquals(failed, MultitaskFitAttempt(fit, w.copy(contentHeight = 2674)))
    }

    @Test fun twinLayoutHasTwoInteractiveMainPanesAndRightStack() {
        val ids = (1..8).toList()
        val twin = MultitaskLayoutPolicy.plan(1001, 800, 1f, 0f, ids, 0, MultitaskPreset.TWIN, 2)!!
        assertEquals(listOf(1, 2), twin.mainIds)
        assertEquals(2, twin.primary)
        assertTrue(twin.isMain(1) && twin.isMain(2) && !twin.isMain(3))
        assertEquals(twin.slots.getValue(1).right, twin.slots.getValue(2).left)
        assertEquals(twin.slots.getValue(2).right, twin.slots.getValue(3).left)
        assertEquals(MultitaskDrop.Activate(3, 0), twin.drop(3, twin.slots.getValue(1).center()))
        assertEquals(MultitaskDrop.Activate(3, 1), twin.drop(2, twin.slots.getValue(3).center()))
        assertEquals(MultitaskDrop.Reorder(listOf(2, 1, 3, 4, 5, 6, 7, 8)),
            twin.drop(1, twin.slots.getValue(2).center()))
        assertEquals(1, twin.launchTarget(twin.slots.getValue(1).center()))
        assertEquals(2, twin.launchTarget(twin.slots.getValue(2).center()))
        val next = MultitaskLayoutPolicy.plan(1001, 800, 1f, 0f, ids, 1, MultitaskPreset.TWIN, 2)!!
        assertTrue(next.slots.keys.containsAll(listOf(1, 2)))
        assertEquals(twin.main, next.main)
        assertEquals(MultitaskPreset.RIGHT, MultitaskLayoutPolicy.plan(390, 820, 1f, 0f, ids, 0, MultitaskPreset.TWIN)!!.preset)
        assertEquals(MultitaskPreset.LEFT, MultitaskLayoutPolicy.plan(390, 820, 1f, 0f, ids, 0, MultitaskPreset.TWIN_LEFT)!!.preset)
    }

    @Test fun mirroredPresetsKeepMainOrderAndNativeBufferDimensions() {
        val ids = (1..8).toList()
        fun layout(p: MultitaskPreset) = MultitaskLayoutPolicy.plan(1001, 800, 1f, 0f, ids, 0, p, 2)!!
        val source = scene(*ids.map { window(it, focus = it == 2).copy(multitaskFrame = true) }.toTypedArray())
        for ((leftPreset, rightPreset) in listOf(
            MultitaskPreset.LEFT to MultitaskPreset.RIGHT,
            MultitaskPreset.GRID4 to MultitaskPreset.GRID4_RIGHT,
            MultitaskPreset.GRID6 to MultitaskPreset.GRID6_RIGHT,
            MultitaskPreset.TWIN_LEFT to MultitaskPreset.TWIN,
        )) {
            val left = layout(leftPreset)
            val right = layout(rightPreset)
            assertEquals(left.mainIds, right.mainIds)
            assertEquals(left.primary, right.primary)
            assertEquals(left.main.width, right.main.width)
            assertEquals(left.main.height, right.main.height)
            assertEquals(left.slots.keys, right.slots.keys)
            val railId = left.slots.keys.first { it !in left.mainIds }
            assertTrue(left.slots.getValue(railId).right <= left.main.left)
            assertTrue(right.slots.getValue(railId).left >= right.slots.getValue(right.mainIds.last()).right)
            assertEquals(0, left.parkedOrigin().right)
            assertEquals(1001, right.parkedOrigin().left)
            val a = multitaskFitTargets(source, left, 42)
            val b = multitaskFitTargets(source, right, 42)
            assertTrue(a.isNotEmpty())
            assertEquals(a.size, b.size)
            assertTrue(a.zip(b).all { (x, y) -> x.sameBufferAs(y) })
        }
    }

    @Test fun mirroredChoicesRemainOnTheirPreferredSideWhenSpaceShrinks() {
        val ids = (1..8).toList()
        assertTrue(MultitaskPreset.RIGHT in MultitaskLayoutPolicy.availablePresets(390f, 650f))
        assertEquals(MultitaskPreset.RIGHT, MultitaskLayoutPolicy.plan(390, 820, 1f, 0f, ids, 0, MultitaskPreset.GRID6_RIGHT)!!.preset)
        assertEquals(MultitaskPreset.GRID4_RIGHT, MultitaskLayoutPolicy.plan(1000, 270, 1f, 0f, ids, 0, MultitaskPreset.GRID6_RIGHT)!!.preset)
        val twinLeft = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, listOf(1, 2), 0, MultitaskPreset.TWIN_LEFT)!!
        assertEquals(0, twinLeft.newAppRail?.left)
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, twinLeft.launchTarget(twinLeft.newAppRail!!.center()))
    }

    @Test fun twinKeepsBothAppsInPlaceAndOnlyReplacesChosenPane() {
        val ids = listOf(1, 2, 3, 4)
        fun focused(id: Int) = scene(*ids.map { window(it, focus = it == id).copy(multitaskFrame = false) }.toTypedArray())
        assertEquals(ids, MultitaskLayoutPolicy.reconcileTwin(ids, focused(2), 1))
        assertEquals(ids, MultitaskLayoutPolicy.reconcileTwin(ids, focused(1), 2))
        assertEquals(listOf(1, 3, 2, 4), MultitaskLayoutPolicy.reconcileTwin(ids, focused(3), 2))
        assertEquals(listOf(3, 2, 1, 4), MultitaskLayoutPolicy.reconcileTwin(ids, focused(3), 2,
            requested = MultitaskDrop.Activate(3, 0)))
        val left = MultitaskLayoutPolicy.plan(1001, 800, 1f, 0f, ids, 0, MultitaskPreset.TWIN, 1)!!
        val right = MultitaskLayoutPolicy.plan(1001, 800, 1f, 0f, ids, 0, MultitaskPreset.TWIN, 2)!!
        assertEquals(multitaskFitTargets(focused(1), left, 7), multitaskFitTargets(focused(2), right, 7))
    }

    @Test fun closingOneMainKeepsSurvivorOnItsOriginalSide() {
        val ids = listOf(1, 2, 3, 4)
        assertEquals(listOf(3, 2, 4), MultitaskLayoutPolicy.reconcileTwin(ids,
            scene(window(2, true), window(3), window(4)), 2))
        assertEquals(listOf(1, 4, 3), MultitaskLayoutPolicy.reconcileTwin(ids,
            scene(window(1), window(3), window(4, true)), 2))
    }

    @Test fun twinShortcutFillsVacantSecondMainOrInsertsInRail() {
        val one = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, listOf(1), 0, MultitaskPreset.TWIN)!!
        val two = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, listOf(1, 2), 0, MultitaskPreset.TWIN)!!
        assertEquals(one.newAppRail, two.slots[2])
        assertEquals(MultitaskLayout.NEW_RAIL_TARGET, one.launchTarget(one.newAppRail!!.center()))
        assertEquals(listOf(1, 2, 3), MultitaskLayoutPolicy.insertLaunchedApp(listOf(1, 2), 3,
            MultitaskLayout.NEW_RAIL_TARGET, 2))
        assertEquals(listOf(1, 2), MultitaskLayoutPolicy.reconcileTwin(listOf(1), scene(window(1), window(2, true)), 1))
    }

    @Test fun everyPresetTilesWithoutAnyGutterOrOverlap() {
        for (w in listOf(320, 390, 600, 800, 1280)) for (h in listOf(240, 500, 900))
            for (preset in MultitaskPreset.entries) for (count in 1..12) for (page in 0..2) {
                val layout = MultitaskLayoutPolicy.plan(w, h, 1f, 0f, (1..count).toList(), page, preset)!!
                // A vacant lower app invitation is a real control, not a virtual display.
                val rects = layout.slots.values + layout.toolbar + listOfNotNull(layout.emptyLower)
                assertTrue(StageVacancyPolicy.disjoint(rects))
                assertTrue(rects.all { it.left >= 0 && it.top >= 0 && it.right <= w && it.bottom <= h && !it.isEmpty })
                assertEquals(w.toLong() * h, rects.sumOf { it.width.toLong() * it.height })
            }
    }

    @Test fun tabletGridsDisplayFourOrSixLivePreviewSlotsAndPaginate() {
        val ids = (1..12).toList()
        val four = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, ids, 0, MultitaskPreset.GRID4)!!
        val six = MultitaskLayoutPolicy.plan(1000, 800, 1f, 0f, ids, 0, MultitaskPreset.GRID6)!!
        assertEquals(5, four.slots.size)
        assertEquals(7, six.slots.size)
        assertEquals(620, six.main.width)
        assertEquals(2, six.pages)
        assertEquals(setOf(1,8,9,10,11,12), MultitaskLayoutPolicy.plan(1000,800,1f,0f,ids,1,MultitaskPreset.GRID6)!!.slots.keys)
        assertEquals(MultitaskPreset.LEFT, MultitaskLayoutPolicy.plan(390,820,1f,0f,ids,0,MultitaskPreset.GRID6)!!.preset)
    }

    @Test fun rightAndDualLayoutsLeaveMainRegionAndClipToCanvas() {
        val ids = (1..4).toList()
        val right = MultitaskLayoutPolicy.plan(1000,800,1f,0f,ids,0,MultitaskPreset.RIGHT)!!
        assertEquals(0, right.main.left)
        assertEquals(1000, right.slots.getValue(2).right)
        assertEquals(1000, right.parkedOrigin().left)
        val dual = MultitaskLayoutPolicy.plan(1000,800,1f,0f,ids,0,MultitaskPreset.DUAL)!!
        assertTrue(dual.main.left > 0 && dual.main.right < 1000)
        assertEquals(0, dual.slots.getValue(2).left)
        assertEquals(1000, dual.slots.getValue(4).right)
    }

    @Test fun newGenerationMustNotInheritSameApplicationAndWindowId() {
        val task = window(1)
        val fit = MultitaskFit(task.windowId, task.appKey, plan().main, generation = 7)
        assertTrue(fit.ownedBy(task, 7))
        assertFalse(fit.ownedBy(task, 8))
        assertFalse(fit.ownedBy(task, null))
        assertFalse(fit.ownedBy(task.copy(userId = 12), 7))
        assertNull(task.multitaskFrame) // legacy daemon does not advertise this operation
    }

    @Test fun motionOnlyUpdatesProxyAndReleaseIsAtomic() {
        val layout = plan()
        val drag = MultitaskDrag(layout, 2, layout.slots.getValue(2).center())
        assertNull(drag.target)
        drag.move(layout.slots.getValue(3).center())
        assertEquals(3, drag.target)
        assertEquals(listOf(1, 2, 3, 4), layout.order)
        drag.move(layout.main.center())
        assertFalse(drag.committed)
        assertEquals(MultitaskDrop.Activate(2), drag.release())
        assertTrue(drag.committed)
        assertNull(drag.release())
    }

    @Test fun invalidDragReturnsHomeAndCannotCommitAfterEscape() {
        val ui = WorkspaceUiState(0)
        ui.multitaskRequested = true
        val layout = plan()
        val drag = MultitaskDrag(layout, 1, layout.main.center())
        ui.multitask.drag = drag
        drag.move(layout.slots.getValue(2).center())
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(ui.multitask.drag)
        assertFalse(drag.committed)
        drag.move(Offset(-100f, 2000f))
        assertNull(drag.release())
        val start = drag.badgeOrigin(120f, 48f, 52f, 0f)
        assertTrue(start.x >= 0f && start.y + 48f <= layout.main.bottom)
        assertEquals(layout.main.center() - Offset(60f, 24f), drag.badgeOrigin(120f, 48f, 52f, 1f))
    }

    @Test fun hiddenCardsStartOutsideTheCorrectRailEdge() {
        val normal = plan(count = 6)
        val narrow = plan(320, 650, count = 6)
        assertEquals(0, normal.parkedOrigin().right)
        assertEquals(0, narrow.parkedOrigin().bottom)
        assertEquals(normal.slots.getValue(2).width, normal.parkedOrigin().width)
        assertEquals(narrow.slots.getValue(2).height, narrow.parkedOrigin().height)
    }

    @Test fun transientLayoutNeverPollutesSlotOrAnotherProfile() {
        val state = MultitaskState()
        val original = window(3)
        val fitted = original.copy(frame = plan().main)
        state.originals = mapOf(3 to MultitaskOriginal(MultitaskFit(3, original.appKey, fitted.frame, generation = 17), original.frame, original.presentation))
        val otherProfile = fitted.copy(userId = 12)
        assertEquals(original, state.desktopScene(scene(fitted)).windows.single())
        assertEquals(otherProfile, state.desktopScene(scene(otherProfile)).windows.single())
    }
}
