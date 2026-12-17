package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopWheelScrollPolicyTest {
    @Test fun verticalWheelPreservesDirectionAndPlatformFactor() {
        assertEquals(64f, DesktopWheelScrollPolicy.pixels(0f, 1f, false, 64f), 0f)
        assertEquals(-32f, DesktopWheelScrollPolicy.pixels(0f, -.5f, false, 64f), 0f)
    }
    @Test fun dominantAxisPreventsNestedCrossAxisScroll() {
        assertEquals(0f, DesktopWheelScrollPolicy.pixels(2f, 1f, false, 48f), 0f)
        assertEquals(96f, DesktopWheelScrollPolicy.pixels(2f, 1f, true, 48f), 0f)
        assertEquals(0f, DesktopWheelScrollPolicy.pixels(0f, 1f, true, 48f), 0f)
    }
    @Test fun horizontalRailMapsOrdinaryWheelAndTrackpadOnlyOnce() {
        fun row(x: Float, y: Float, rtl: Boolean = false) =
            DesktopWheelScrollPolicy.pixels(x, y, horizontal = true, factor = 50f, mapWheelToRow = true, rtl = rtl)
        assertEquals(50f, row(0f, 1f), 0f)
        assertEquals(50f, row(0f, 1f, rtl = true), 0f)
        assertEquals(-25f, row(.08f, -.5f), 0f)
        assertEquals(30f, row(.6f, .01f), .001f)
        assertEquals(-30f, row(.6f, .01f, rtl = true), .001f)
        assertEquals(0f, row(Float.NaN, 1f), 0f)
    }

    @Test fun invalidOrEmptyWheelInputDoesNotMove() {
        assertEquals(0f, DesktopWheelScrollPolicy.pixels(Float.NaN, 1f, false, 64f), 0f)
        assertEquals(0f, DesktopWheelScrollPolicy.pixels(0f, 1f, false, -1f), 0f)
        assertEquals(0f, DesktopWheelScrollPolicy.pixels(0f, 0f, false, 64f), 0f)
    }
}

