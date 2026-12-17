package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Test

class StagePreviewSamplingPolicyTest {
    @Test fun preservesSmallGroupRateAndDistributesLargerGroups() {
        assertEquals(200L, StagePreviewSamplingPolicy.nextDelayMs(1, 1))
        assertEquals(100L, StagePreviewSamplingPolicy.nextDelayMs(2, 1))
        assertEquals(70L, StagePreviewSamplingPolicy.nextDelayMs(10, 1))
    }

    @Test fun staticRailRequestsOneCopyButEveryNewFrameAndMountRemainsEligible() {
        var cached: StagePreviewStamp? = null
        var copies = 0
        val mount = Any()
        fun sample(token: Any, frame: Long, w: Int = 88, h: Int = 192) {
            if (cached?.matches(token, frame, w, h) == true) return
            copies++
            cached = StagePreviewStamp(token, frame, w, h)
        }
        repeat(1_000) { sample(mount, 1L) }
        assertEquals(1, copies)
        repeat(120) { sample(mount, it + 2L) }
        assertEquals(121, copies)
        sample(mount, 121L, 96)
        sample(mount, 121L, 96, 180)
        sample(Any(), 121L, 96, 180)
        assertEquals(124, copies)
        cached = null // memory trim or failed first copy: no reusable entry
        sample(mount, 121L)
        assertEquals(125, copies)
    }

    @Test fun backsOffSlowGpuReadback() {
        assertEquals(600L, StagePreviewSamplingPolicy.nextDelayMs(3, 24))
        assertEquals(600L, StagePreviewSamplingPolicy.nextDelayMs(1, 100))
    }
}
