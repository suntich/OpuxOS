package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.net.OpalCastWireCodec
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class TargetFrameRateTest {
    @Test fun preservesApiLimitsAndHighRatePanelTargets() {
        fun rate(sdk: Int, hz: Float) = ReceiverPolicy.computePeerCastRequestSpec(1920, 1080, 240, hz, sdk).fps
        assertEquals(60, rate(27, 185f))
        assertEquals(185, rate(28, 185f))
        assertEquals(185, rate(36, 240f))
        assertEquals(173, rate(36, 173f))
        assertEquals(60, rate(36, Float.NaN))
    }

    @Test fun liveFpsUpdatesKeepGeometryUnchangedAndPreserveZeroSentinel() {
        for (fps in listOf(0, 24, 30, 75, 120, 173, 185, 186, Int.MAX_VALUE)) {
            val config = ByteBuffer.wrap(OpalCastWireCodec.encodeResizeConfig(0, 0, 0, fps, 24000))
            assertEquals(0, config.getInt(0))
            assertEquals(0, config.getShort(4).toInt())
            assertEquals(fps.coerceAtMost(185) * 100, config.getShort(6).toInt())
            assertEquals(24000, config.getInt(8))
        }
    }
}
