package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import io.github.lengsukq.opaldesk.prefs.MultitaskRailEdge
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class MultitaskCloseDropTest {
    private val profile = ProfileStoreState(activeSlotId = 2, loadRevision = 17L)
    private val generation = 8L

    private fun plan(width: Int = 1280, height: Int = 800, d: Float = 1f,
        preset: MultitaskPreset = MultitaskPreset.LEFT, custom: MultitaskGrid? = null): MultitaskLayout =
        requireNotNull(MultitaskLayoutPolicy.plan(width, height, d, 12f, (1..8).toList(), 0, preset, custom = custom))

    private fun app(id: Int = 2) = InstalledAppEntry("app.test.$id", "Main", "Demo $id")

    private fun window(id: Int = 2) = CompositorWindow(id, app(id).pkg, "Main", "Demo $id",
        BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING, WindowRect(0, 0, 800, 600),
        800, 600, 160, id + 25, id + 125, id, false, 0L, false, displayUniqueId = "test:$id")

    private fun drop(layout: MultitaskLayout, d: Float = 1f, window: CompositorWindow = window()) =
        MultitaskCloseDrop(requireNotNull(MultitaskCloseWindow.forWindow(window)),
            requireNotNull(MultitaskCloseDrop.zone(layout, d)), generation, profile.activeSlotId, profile.loadRevision)

    private fun WindowRect.center() = Offset((left + right) / 2f, (top + bottom) / 2f)

    @Test fun closeCapsuleIsReachableOnPhonesTabletsAndDesktopWithoutReservingLayoutSpace() {
        for (d in listOf(.8f, 1f, 1.5f, 2f, 3.5f)) for ((w, h) in
            listOf(170 to 235, 360 to 700, 700 to 260, 850 to 1100, 1920 to 1080)) {
            for (preset in MultitaskPreset.entries) {
                val layout = plan((w * d).roundToInt(), (h * d).roundToInt(), d, preset)
                val zone = drop(layout, d)
                val b = zone.bounds
                assertTrue(b.left >= 0 && b.right <= layout.toolbar.right)
                assertTrue(b.top >= layout.toolbar.bottom && b.bottom < layout.canvasBottom)
                assertEquals((48 * d).roundToInt(), b.height)
                assertEquals(layout.toolbar.width / 2.0, (b.left + b.right) / 2.0, 0.5)
                assertTrue(zone.contains(b.center()))
                assertFalse(zone.contains(Offset(b.left + .01f, b.top + .01f)))
                assertFalse(zone.contains(Offset(b.center().x, b.bottom.toFloat())))
            }
        }
    }

    @Test fun customBottomPreviewsAreNotUsedAsCloseRegionAndInvalidBoundsDoNotArm() {
        val custom = MultitaskGrid(3, 2, 3, 2, MultitaskRailEdge.BOTTOM)
        val layout = plan(custom = custom)
        val railTop = layout.slots.filterKeys { !layout.isMain(it) }.values.minOf { it.top }
        assertTrue(drop(layout).bounds.bottom < railTop)
        assertNull(MultitaskCloseDrop.zone(layout, Float.NaN))
        assertNull(MultitaskCloseDrop.zone(plan(width = 100, height = 80), 1f))
    }

    @Test fun releaseInsideClosesExactlyOnceAndDoesNotAlsoReorder() {
        val layout = plan()
        val target = drop(layout)
        val drag = MultitaskDrag(layout, 2, layout.slots.getValue(2).center(), close = target)
        drag.move(target.bounds.center())
        assertTrue(drag.closeHovered)
        assertNull(drag.target)
        assertNull(drag.release())
        assertEquals(target, drag.releaseClose())
        assertTrue(drag.committed)
        assertNull(drag.releaseClose())
    }

    @Test fun leavingCloseRegionResumesNormalDropAndNonFiniteSampleCannotReuseHover() {
        val layout = plan()
        val target = drop(layout)
        val drag = MultitaskDrag(layout, 2, layout.slots.getValue(2).center(), close = target)
        drag.move(target.bounds.center())
        drag.move(Offset(Float.NaN, 0f))
        assertNull(drag.releaseClose())
        drag.move(layout.main.center())
        assertFalse(drag.closeHovered)
        assertNull(drag.releaseClose())
        assertEquals(MultitaskDrop.Activate(2), drag.release())
    }

    @Test fun liftUnderCapsuleRequiresLeavingBeforeAnIntentionalReentry() {
        val layout = plan()
        val target = drop(layout)
        val center = target.bounds.center()
        val drag = MultitaskDrag(layout, 2, center, close = target)
        drag.move(center + Offset(8f, 0f))
        assertFalse(drag.closeHovered)
        assertNull(drag.releaseClose())
        assertNull(drag.release())
        drag.move(layout.main.center())
        drag.move(center)
        assertEquals(target, drag.releaseClose())
    }

    @Test fun aNewShortcutCanDropOnTheSameCoordinatesWithoutClosingAnything() {
        val layout = plan()
        val center = drop(layout).bounds.center()
        val launch = MultitaskDrag(layout, -1, layout.main.center(), app())
        launch.move(center)
        assertNull(launch.releaseClose())
        assertEquals(layout.launchTarget(center), launch.releaseLaunch())
    }

    @Test fun stackedSwapStillRoutesToTheOtherMainNotTheCloseTarget() {
        val layout = plan(width = 480, height = 900, preset = MultitaskPreset.STACKED)
        val drag = MultitaskDrag(layout, 1, layout.toolbar.center(), close = drop(layout, window = window(1)))
        drag.move(layout.slots.getValue(2).center())
        assertNull(drag.releaseClose())
        assertEquals(MultitaskDrop.Reorder(listOf(2, 1, 3, 4, 5, 6, 7, 8)), drag.release())
    }

    @Test fun closeRequiresTheSameOwnedTaskUserDesktopSessionAndSlot() {
        val win = window()
        val target = drop(plan(), window = win)
        val sibling = win.copy(windowId = 11, taskId = 202)
        val original = CompositorScene(windows = listOf(win, sibling))
        assertTrue(target.isCurrent(generation, profile, original))
        assertFalse(target.isCurrent(generation + 1, profile, original))
        assertFalse(target.isCurrent(generation, profile.copy(activeSlotId = 3), original))
        assertFalse(target.isCurrent(generation, profile.copy(loadRevision = 18), original))
        for (replacement in listOf(win.copy(taskId = 100), win.copy(userId = 999),
            win.copy(displayUniqueId = "different display"), win.copy(taskVerified = false))) {
            assertFalse(target.isCurrent(generation, profile, original.copy(windows = listOf(replacement, sibling))))
        }
        assertFalse(target.isCurrent(generation, profile, original.copy(windows = listOf(sibling))))
        assertNull(MultitaskCloseWindow.forWindow(win.copy(displayId = -1)))
        assertNull(MultitaskCloseWindow.forWindow(win.copy(state = BridgeProtocol.WinState.HIBERNATED)))
        assertNull(MultitaskCloseWindow.forWindow(win.copy(stageParked = true)))
        assertNull(MultitaskCloseWindow.forWindow(win.copy(presentation = BridgeProtocol.Presentation.FULLSCREEN)))
    }
}
