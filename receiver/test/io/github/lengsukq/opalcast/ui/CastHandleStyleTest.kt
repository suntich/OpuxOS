package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.window.CastDockAnchor
import io.github.lengsukq.opaldesk.window.CastDockBounds
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastDockSize
import io.github.lengsukq.opaldesk.window.CastHandleStyle
import org.junit.Assert.*
import org.junit.Test

class CastHandleStyleTest {
    @Test fun defaultsMatchLegacyFootprintWithoutAnIdleTimer() {
        assertEquals(44, CastHandleStyle().diameterDp)
        assertEquals(48, CastHandleStyle().targetDp)
        assertFalse(CastHandleStyle().fades)
    }

    @Test fun invalidStoredValuesCannotHideTheHandleOrShrinkTheTouchTarget() {
        val small = CastHandleStyle(Int.MIN_VALUE, Int.MAX_VALUE, -10).bounded()
        assertEquals(CastHandleStyle(32, 90, 0), small)
        assertEquals(48, small.targetDp)
        val large = CastHandleStyle(Int.MAX_VALUE, -1, 101).bounded()
        assertEquals(CastHandleStyle(64, 0, 100), large)
        assertTrue(large.fades)
        assertTrue(small.fades)
    }

    @Test fun changingSizeKeepsAllFourEdgesInTheSafeArea() {
        val bounds = CastDockBounds(24, 90, 356, 680)
        for (diameter in CastHandleStyle.DIAMETER) {
            val target = CastHandleStyle(diameter).targetDp
            assertTrue(target >= 48 && target >= diameter)
            for (edge in CastDockEdge.entries) {
                val point = CastDockAnchor(.5f, .5f, edge).place(bounds, CastDockSize(target, target))
                when (edge) {
                    CastDockEdge.LEFT -> assertEquals(bounds.left, point.x)
                    CastDockEdge.RIGHT -> assertEquals(bounds.right, point.x + target)
                    CastDockEdge.TOP -> assertEquals(bounds.top, point.y)
                    CastDockEdge.BOTTOM -> assertEquals(bounds.bottom, point.y + target)
                }
            }
        }
    }
}
