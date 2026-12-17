package io.github.lengsukq.opaldesk.input

import android.view.MotionEvent.*
import io.github.lengsukq.opaldesk.input.PrimaryMouseTraceGate.Phase.*
import io.github.lengsukq.opaldesk.input.PrimaryMouseTraceGate.Phase
import org.junit.Assert.*
import org.junit.Test

class PrimaryMouseTraceGateTest {
    private val gate = PrimaryMouseTraceGate()

    @Test fun primaryEdgeKeepsSameTraceAcrossHostWindowRouteAndBinder() {
        assertTrue(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY))
        assertTrue(observe(WINDOW, ACTION_DOWN, BUTTON_PRIMARY))
        assertTrue(observe(BINDER, ACTION_DOWN, BUTTON_PRIMARY))
        for (phase in listOf(HOST, WINDOW, BINDER)) {
            assertTrue(observe(phase, ACTION_BUTTON_PRESS, BUTTON_PRIMARY, BUTTON_PRIMARY))
            assertFalse(observe(phase, ACTION_MOVE, BUTTON_PRIMARY))
            assertTrue(observe(phase, ACTION_BUTTON_RELEASE, 0, BUTTON_PRIMARY))
        }
        // RELEASE did not end the sample, and receipt at Host does not imply Binder saw UP.
        assertTrue(observe(HOST, ACTION_UP, 0))
        assertTrue(observe(ROUTE, ACTION_UP, 0))
        assertFalse(observe(ROUTE, ACTION_UP, 0))
        assertTrue(observe(BINDER, ACTION_UP, 0))
    }

    @Test fun samplingIsBoundedAndIgnoresOtherButtonsDevicesAndMostMoves() {
        assertFalse(observe(HOST, ACTION_DOWN, BUTTON_SECONDARY))
        assertTrue(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY))
        assertFalse(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY))
        assertFalse(observe(HOST, ACTION_BUTTON_PRESS, BUTTON_PRIMARY or BUTTON_SECONDARY, BUTTON_SECONDARY))
        assertFalse(observe(WINDOW, ACTION_CANCEL, 0, deviceId = 7))
        assertTrue(observe(WINDOW, ACTION_CANCEL, 0))
        assertFalse(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY, downTime = 4_999L))
        assertTrue(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY, downTime = 6_001L))
        repeat(200) { assertFalse(observe(HOST, ACTION_MOVE, BUTTON_PRIMARY, downTime = 6_001L)) }
    }

    @Test fun newDownReplacesMissingReleaseAndNewSampleIgnoresOldTerminals() {
        assertTrue(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY))
        assertTrue(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY, downTime = 7_000L))
        assertFalse(observe(WINDOW, ACTION_UP, 0))
        assertTrue(observe(WINDOW, ACTION_CANCEL, 0, downTime = 7_000L))
    }

    @Test fun sampleExpiresAndRouteCannotInventHostStart() {
        assertFalse(observe(ROUTE, ACTION_DOWN, BUTTON_PRIMARY, canStart = false))
        assertTrue(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY))
        assertFalse(gate.shouldLog(WINDOW, true, ACTION_UP, 1_000L, 4, 0, 0, 32_000L))
        assertFalse(observe(HOST, ACTION_DOWN, BUTTON_PRIMARY, deviceId = 0))
    }

    private fun observe(
        phase: Phase, action: Int, buttons: Int, changed: Int = 0, downTime: Long = 1_000L,
        deviceId: Int = 4, canStart: Boolean = true,
    ): Boolean = gate.shouldLog(phase, canStart, action, downTime, deviceId, buttons, changed, downTime + 1L)
}
