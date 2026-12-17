package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class MinimalWindowChromeTest {
    @Test fun centeredGripRemainsReachableWhenAFrameIsPartlyOffscreen() {
        val centered = WindowRect(100, 0, 380, 320)
        assertEquals(92, minimalGripOffset(centered, 0, 400, 96))
        val left = WindowRect(-170, 0, 110, 320)
        val right = WindowRect(280, 0, 560, 320)
        assertEquals(55, left.left + minimalGripOffset(left, 0, 400, 96) + 48)
        assertEquals(340, right.left + minimalGripOffset(right, 0, 400, 96) + 48)
    }

    @Test fun doubleTapOnlyUsesTwoRecentNeighboringTaps() {
        val taps = MinimalHeaderTapHistory()
        val p = Offset(10f, 16f)
        assertFalse(taps.add(1_000, p, 16f))
        assertTrue(taps.add(1_280, p + Offset(10f, 0f), 16f))
        assertFalse(taps.add(1_350, p, 16f))
        taps.clear()
        assertFalse(taps.add(1_500, p, 16f))
        assertFalse(taps.add(1_550, p + Offset(20f, 0f), 16f))
        assertFalse(taps.add(1_900, p + Offset(20f, 0f), 16f))
    }

    @Test fun safeCloseTargetRequiresTrueReentryAndUsesOnlyVisiblePillPixels() {
        val area = WindowRect(20, 40, 480, 800)
        val rail = StageRailPlan(StageRailPosition.BOTTOM, area, 100f, 80f, true, area)
        val target = requireNotNull(minimalCloseArea(area, rail, 1f))
        assertTrue(target.bottom < 714)
        assertEquals(48, target.height)
        val inside = Offset(250f, target.bottom - 12f)
        val startInside = WindowCloseDrag(target, inside)
        assertTrue(startInside.update(inside)); assertFalse(startInside.armed)
        val cutCorner = Offset(target.left + 1f, target.top + 1f)
        assertFalse(startInside.update(cutCorner)); assertFalse(startInside.armed)
        assertTrue(startInside.update(inside)); assertTrue(startInside.armed)
        assertFalse(startInside.update(Offset(Float.NaN, inside.y))); assertFalse(startInside.armed)
        assertNull(minimalCloseArea(WindowRect(0, 0, 90, 42), null, 1f))
    }
}
