package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionStatus
import org.junit.Assert.*
import org.junit.Test

class CarlinkGuideTest {
    @Test fun noisyScanKeepsServiceReceiversAndKnownNamesAheadOfFallbacks() {
        val devices = (0..42).associate { it.toString() to "Nearby $it" }.toMutableMap()
        devices["41"] = "ICCOA · My car"
        devices["1"] = "「ICCOA · My car」"
        val (top, rest) = carlinkCandidates(devices) { it == "12" }
        assertEquals(listOf("41", "12"), top.map { it.key })
        assertEquals(devices.keys.toList().filterNot { it in setOf("12", "41") }, rest.map { it.key })
        assertEquals(43, top.size + rest.size)
    }

    @Test fun progressReflectsTheNextActionWithoutEchoingUntrustedDetails() {
        for (zh in listOf(true, false)) {
            fun step(detail: String) = carlinkStep(ProjectionStatus(Id.ICCOA, State.JOINING, detail), zh)
            assertTrue(step("USB").contains("USB"))
            assertTrue(step("Wi-Fi").contains("Wi-Fi"))
            assertNotEquals(step("GATT"), step("GATT · 2/2"))
            assertFalse(step("private").contains("private"))
            assertFalse(carlinkFailure("iccoa_rejected_private", zh).contains("private"))
        }
    }

    @Test fun absentAccessoryServiceMismatchAndVerifiedRejectionAreDifferentInstructions() {
        assertTrue(carlinkFailure("usb_not_found", true).contains("数据"))
        assertTrue(carlinkFailure("not_carlink", true).contains("CarLink"))
        assertTrue(carlinkFailure("iccoa_rejected_4", true).contains("返回值 4"))
        assertFalse(carlinkFailure("ble_offer_timeout", false).contains("code"))
        assertNotEquals(carlinkFailure("ble_disabled", false), carlinkFailure("ble_location", false))
    }
}
