package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.CustomResolutionPolicy
import io.github.lengsukq.opaldesk.input.FrameRatePolicy
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TargetFrameRateTest {
    @Test fun validatesDraftWithoutSilentlyChangingSelection() {
        for (text in listOf("", "0", "29", "186", "1850", "+75", "-30", "1e2", "75.0", "60 Hz")) {
            assertNull(text, FrameRatePolicy.parseCustom(text, 185))
        }
        for (fps in listOf(30, 75, 100, 120, 165, 173, 185)) {
            assertEquals(fps, FrameRatePolicy.parseCustom("$fps", 185))
        }
        assertNull(FrameRatePolicy.parseCustom("61", 60))
        assertEquals(60, FrameRatePolicy.request(185, 120, 60))
        assertEquals(185, FrameRatePolicy.request(0, 240, 185))
        assertEquals(60, FrameRatePolicy.autoRate(Float.NaN))
        assertEquals(60, FrameRatePolicy.request(0, 60, 185))
        assertEquals(173, FrameRatePolicy.request(173, 60, 185))
    }

    @Test fun keepsAutoAndLegacyOrCustomTargetsWhenReloadingSlots() {
        for (fps in listOf(0, 30, 75, 90, 100, 120, 144, 165, 173, 185, 186, -1)) {
            val slot = ProfileConfigStore.fromJson("""{"version":4,"activeProfileId":0,"profiles":[{"id":0,"targetFps":$fps}]}""")!!
            val restored = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(slot))!!
            val expected = if (fps in 30..185) fps else 0
            assertEquals(expected, restored.workingConfig.targetFps)
            assertEquals(expected, restored.activeSavedSlot.targetFps)
        }
    }

    @Test fun keepsCinematicDisplayRatesAndRejectsOutOfRangeEdits() {
        for (fps in listOf(0, 24, 30, 75, 120, 173, 185)) {
            assertEquals(fps, CustomResolutionPolicy.parseUserInput("1920", "1080", "$fps").spec?.fps)
        }
        for (text in listOf("23", "186", "-90", "+30", "1e2")) {
            assertNull(text, CustomResolutionPolicy.parseUserInput("1920", "1080", text).spec)
        }
    }
}
