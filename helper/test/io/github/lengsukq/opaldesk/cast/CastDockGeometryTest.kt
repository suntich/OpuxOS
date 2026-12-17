package io.github.lengsukq.opaldesk.cast

import android.view.KeyEvent
import android.view.MotionEvent
import io.github.lengsukq.opaldesk.window.CastContentPointer
import io.github.lengsukq.opaldesk.window.CastDockAnchor
import io.github.lengsukq.opaldesk.window.CastDockBounds
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastDockGeometry
import io.github.lengsukq.opaldesk.window.CastDockPoint
import io.github.lengsukq.opaldesk.window.CastDockSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastDockGeometryTest {
    private val bounds = CastDockBounds(20, 30, 420, 810)
    private val size = CastDockSize(48, 48)

    @Test fun fourEdgesRespectSafeAreaNotPhysicalScreenEdges() {
        val cases = listOf(
            Triple(CastDockPoint(35, 330), CastDockPoint(-90, 0), CastDockEdge.LEFT),
            Triple(CastDockPoint(130, 41), CastDockPoint(0, -90), CastDockEdge.TOP),
            Triple(CastDockPoint(360, 200), CastDockPoint(90, 0), CastDockEdge.RIGHT),
            Triple(CastDockPoint(130, 743), CastDockPoint(0, 90), CastDockEdge.BOTTOM),
        )
        cases.forEach { (point, delta, expected) ->
            val edge = CastDockGeometry.candidate(bounds, size, point, delta, null, 1f)
            assertEquals(expected, edge)
            val pinned = CastDockAnchor.at(bounds, size, point, edge).place(bounds, size)
            when (expected) {
                CastDockEdge.LEFT -> assertEquals(bounds.left, pinned.x)
                CastDockEdge.TOP -> assertEquals(bounds.top, pinned.y)
                CastDockEdge.RIGHT -> assertEquals(bounds.right - size.width, pinned.x)
                CastDockEdge.BOTTOM -> assertEquals(bounds.bottom - size.height, pinned.y)
            }
        }
    }

    @Test fun straightDragPastNearbyEdgeDoesNotAccidentallyDock() {
        val point = CastDockPoint(25, 200)
        assertNull(CastDockGeometry.candidate(bounds, size, point, CastDockPoint(-1, 90), null, 1f))
    }

    @Test fun edgeHysteresisAndCornersStayStable() {
        val corner = CastDockPoint(33, 36)
        val delta = CastDockPoint(-50, -30)
        assertEquals(CastDockEdge.TOP, CastDockGeometry.candidate(bounds, size, corner, delta, null, 1f))
        assertEquals(CastDockEdge.LEFT, CastDockGeometry.candidate(bounds, size, corner, delta, CastDockEdge.LEFT, 1f))
        assertEquals(CastDockEdge.LEFT,
            CastDockGeometry.candidate(bounds, size, CastDockPoint(55, 300), CastDockPoint(35, 0), CastDockEdge.LEFT, 1f))
        assertNull(CastDockGeometry.candidate(bounds, size, CastDockPoint(57, 300), CastDockPoint(37, 0), CastDockEdge.LEFT, 1f))
    }

    @Test fun droppingFarFromEdgePreservesFreePositionAndRotationRespectsInsets() {
        val point = CastDockPoint(200, 350)
        val edge = CastDockGeometry.candidate(bounds, size, point, CastDockPoint(150, 150), null, 1f)
        assertNull(edge)
        val anchor = CastDockAnchor.at(bounds, size, point)
        assertEquals(point, anchor.place(bounds, size))
        val rotated = CastDockBounds(50, 5, 900, 355).inset(0, 0, 0, 140)
        val new = anchor.place(rotated, size)
        assertEquals(new, rotated.clamp(new, size))
        assertTrue(new.x > rotated.left)
    }

    @Test fun previewAspectUsesSameVideoGeometryButMaintainsUsableTouchArea() {
        val portrait = CastDockGeometry.previewSize(bounds, CastDockSize(1080, 2400), 1f)
        assertEquals(CastDockSize(59, 132), portrait)
        val landscape = CastDockGeometry.previewSize(bounds, CastDockSize(1920, 1080), 1f)
        assertEquals(CastDockSize(132, 74), landscape)
        val ultraWide = CastDockGeometry.previewSize(bounds, CastDockSize(4000, 360), 1f)
        assertEquals(CastDockSize(132, 48), ultraWide)
    }

    @Test fun restoreKeepsCardCenterThenClampsOriginalFootprint() {
        val from = CastDockSize(59, 132)
        val original = CastDockSize(280, 620)
        val start = CastDockPoint(340, 500)
        val restored = CastDockGeometry.recenter(start, from, original)
        assertTrue(kotlin.math.abs(restored.x + original.width / 2 - start.x - from.width / 2) <= 1)
        val safe = bounds.clamp(restored, original)
        assertTrue(safe.x + original.width <= bounds.right)
        assertTrue(safe.y + original.height <= bounds.bottom)
    }

    @Test fun oversizedChromeAndTransientInsetsNeverCreateOutOfRangeLocations() {
        val tiny = CastDockBounds(0, 0, 19, 20).inset(30, 26, 15, 25)
        val point = CastDockAnchor(Float.NaN, Float.POSITIVE_INFINITY, CastDockEdge.BOTTOM)
            .place(tiny, CastDockSize(2000, 2000))
        assertEquals(CastDockPoint(18, 19), point)
        assertEquals(CastDockSize(1, 1), CastDockGeometry.previewSize(tiny, CastDockSize(800, 400), 3f))
    }

    @Test fun remotePointerOwnershipPersistsThroughCancelOrUp() {
        val touch = CastContentPointer()
        assertTrue(touch.forwards(MotionEvent.ACTION_DOWN, acceptDown = true))
        assertTrue(touch.forwarding)
        assertTrue(touch.forwards(MotionEvent.ACTION_POINTER_DOWN, acceptDown = false))
        assertTrue(touch.forwards(MotionEvent.ACTION_CANCEL, acceptDown = false))
        assertFalse(touch.forwarding)
        assertFalse(touch.forwards(MotionEvent.ACTION_MOVE, acceptDown = true))
    }

    @Test fun dragStartingOnLocalChromeCannotSendAnOrphanUpWhenRestored() {
        val touch = CastContentPointer()
        assertFalse(touch.forwards(MotionEvent.ACTION_DOWN, acceptDown = false))
        assertFalse(touch.forwards(MotionEvent.ACTION_MOVE, acceptDown = true))
        assertFalse(touch.forwards(MotionEvent.ACTION_UP, acceptDown = true))
        assertTrue(touch.forwards(MotionEvent.ACTION_DOWN, acceptDown = true))
        assertTrue(touch.forwards(MotionEvent.ACTION_UP, acceptDown = false))
    }

    @Test fun toolbarDoesNotInterceptTypingOrRemoteShortcuts() {
        assertTrue(PeerToolbarHit.navigationKey(KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(PeerToolbarHit.navigationKey(KeyEvent.KEYCODE_TAB))
        assertFalse(PeerToolbarHit.navigationKey(KeyEvent.KEYCODE_A))
        assertFalse(PeerToolbarHit.navigationKey(KeyEvent.KEYCODE_CTRL_LEFT))
        assertFalse(PeerToolbarHit.navigationKey(KeyEvent.KEYCODE_BACK))
    }
}
