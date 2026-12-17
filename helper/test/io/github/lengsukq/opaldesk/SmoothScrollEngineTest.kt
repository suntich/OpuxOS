package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.compositor.SmoothScrollAccumulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothScrollEngineTest {
    @Test
    fun microStepPassesThroughWhenIdle() {
        val acc = SmoothScrollAccumulator()
        assertTrue(acc.isMicroStep(0f, 0.2f))
        assertFalse(acc.isMicroStep(0f, 1.0f))
        acc.enqueueRaw(0f, 1.0f)
        assertFalse(acc.isMicroStep(0f, 0.1f))
    }

    @Test
    fun discreteWheelDetentConvergesSmoothlyToExactScaledTotal() {
        val acc = SmoothScrollAccumulator()
        acc.enqueueRaw(0f, -1.0f)
        var totalV = 0f
        var frames = 0
        while (acc.hasPending && frames < 60) {
            val (_, dv) = acc.stepFrame(16.67f)
            totalV += dv
            frames++
        }
        assertFalse(acc.hasPending)
        assertTrue("Expected multi-frame ease-out, got $frames frames", frames in 4..20)
        assertEquals(-0.55f, totalV, 0.001f)
    }

    @Test
    fun highRefreshRate120HzConvergesToSameTotalWithMoreSubSteps() {
        val acc = SmoothScrollAccumulator()
        acc.enqueueRaw(0f, 2.0f)
        var totalV = 0f
        var frames = 0
        while (acc.hasPending && frames < 120) {
            val (_, dv) = acc.stepFrame(8.33f)
            totalV += dv
            frames++
        }
        assertFalse(acc.hasPending)
        assertTrue("Expected finer 120Hz steps, got $frames frames", frames in 10..40)
        assertEquals(1.10f, totalV, 0.001f)
    }

    @Test
    fun directionReversalCancelsOppositeRemainderImmediately() {
        val acc = SmoothScrollAccumulator()
        acc.enqueueRaw(0f, -2.0f)
        acc.stepFrame(16.67f)
        assertTrue(acc.pendingV < 0f)
        acc.enqueueRaw(0f, 1.0f)
        assertEquals(0.55f, acc.pendingV, 0.001f)
    }

    @Test
    fun clearStopsMomentumImmediately() {
        val acc = SmoothScrollAccumulator()
        acc.enqueueRaw(1.0f, -1.0f)
        acc.clear()
        assertFalse(acc.hasPending)
    }
}
