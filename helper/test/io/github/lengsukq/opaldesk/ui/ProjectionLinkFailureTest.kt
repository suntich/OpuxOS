package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.*
import org.junit.Test

class ProjectionLinkFailureTest {
    @Test fun onlyConfirmedPinProofFailureMentionsTheCode() {
        val cases = listOf("authentication", "iap2", "rfcomm_timeout", "rfcomm_connect", "ble_offer_timeout",
            "rfcomm_dial_timeout", "rfcomm_inbound_timeout", "ble_connect_timeout", "iccoa_rejected_4",
            "iccoa_bind", "iccoa_connect", "iccoa_timeout", "iccoa_interrupted", "iccoa_identity_changed",
            "iccoa_signature", "iccoa_rejected", "iccoa_protocol", "timeout_AUTHENTICATING")
        for (code in cases) {
            val chinese = requireNotNull(projectionLinkFailureMessage(code, true))
            val english = requireNotNull(projectionLinkFailureMessage(code, false))
            assertFalse(chinese.contains("验证码") || chinese.contains("忘记"))
            assertFalse(english.contains("code") || english.contains("forget"))
        }
        assertTrue(projectionLinkFailureMessage("iccoa_pin_proof", true)!!.contains("验证码"))
        assertTrue(projectionLinkFailureMessage("iccoa_pin_proof", false)!!.contains("code"))
    }

    @Test fun distinguishesRfcommFromAuthenticationAndPreservesOtherMessages() {
        assertTrue(projectionLinkFailureMessage("rfcomm_timeout", true)!!.contains("蓝牙连接超时"))
        assertTrue(projectionLinkFailureMessage("rfcomm_timeout", false)!!.contains("Bluetooth"))
        assertNull(projectionLinkFailureMessage("certificate_mismatch", true))
    }

    @Test fun classifiedRfcommReportsStayCompatibleAndActionable() {
        for (zh in listOf(true, false)) {
            val old = projectionLinkFailureMessage("rfcomm_inbound_timeout", zh)
            assertEquals(old, projectionLinkFailureMessage("rfcomm_inbound_timeout_c_bt12_pl", zh))
            assertEquals(old, projectionLinkFailureMessage("rfcomm_inbound_timeout_s_io_pu", zh))
            val permission = requireNotNull(projectionLinkFailureMessage("rfcomm_connect_s_permission_pf", zh))
            assertTrue(permission.contains(if (zh) "附近设备" else "Nearby devices"))
            val probeOnly = requireNotNull(projectionLinkFailureMessage("rfcomm_inbound_timeout_c_io_ps", zh))
            assertTrue(probeOnly.contains(if (zh) "没有建立蓝牙数据通道" else "did not establish"))
            assertNull(projectionLinkFailureMessage("rfcomm_connect_s_peer-private_ps", zh))
        }
    }

    @Test fun distinguishesBleDiscoverySubscriptionWriteAndOfferFailures() {
        for (zh in listOf(true, false)) {
            fun message(code: String) = requireNotNull(projectionLinkFailureMessage(code, zh))
            assertTrue(message("ble_link_133").contains("133"))
            assertTrue(message("ble_service_status_257").contains("257"))
            assertNotEquals(message("ble_service_missing"), message("ble_reply_missing"))
            assertTrue(message("ble_cccd_callback_3").contains("CCCD"))
            assertTrue(message("ble_write_request_200").contains("200"))
            assertTrue(message("ble_offer_timeout_cl_wda_f0_n").contains("CCCD"))
            assertFalse(message("ble_offer_timeout_ca_wda_f0_n").contains("CCCD"))
            assertFalse(message("ble_offer_timeout_cm_wnq_f0_n").contains("CCCD"))
            assertFalse(message("ble_offer_timeout_cl_wda_f2_p").contains("CCCD"))
            assertNotEquals(message("wifi_offer_cl_wnq_f2_i"), message("wifi_offer_cl_wnq_f2_r"))
            assertNull(projectionLinkFailureMessage("ble_link_123456", zh))
            assertNull(projectionLinkFailureMessage("ble_offer_timeout_cl_wda_f123456_n", zh))
        }
    }

    @Test fun iap2StagesAreActionableWithoutGuessingCredentials() {
        for (zh in listOf(true, false)) {
            fun message(code: String) = requireNotNull(projectionLinkFailureMessage(code, zh))
            assertTrue(message("iap2_link_permission").contains(if (zh) "附近设备" else "Nearby devices"))
            assertNotEquals(message("iap2_identify_timeout"), message("iap2_verify_timeout"))
            assertTrue(message("iap2_handoff_closed").contains("Wi-Fi"))
            assertFalse(message("iap2_verify_crypto").contains(if (zh) "验证码" else "pairing code"))
            assertNull(projectionLinkFailureMessage("iap2_verify_private_peer", zh))
        }
    }

    @Test fun onlyBoundedVehicleResultsAreShown() {
        val chinese = requireNotNull(projectionLinkFailureMessage("iccoa_rejected_4", true))
        assertTrue(chinese.contains("返回值 4"))
        assertTrue(chinese.contains("系统自带的车联"))
        assertFalse(chinese.contains("不支持"))
        assertTrue(projectionLinkFailureMessage("iccoa_rejected_255", false)!!.contains("result 255"))
        for (suffix in listOf("0", "04", "-1", "256", "123456", "private")) {
            assertNull(projectionLinkFailureMessage("iccoa_rejected_$suffix", true))
        }
    }

    @Test fun prefersAdvertisingReceiversWithoutHidingNameOnlyFallbacksOrChangingCarPlay() {
        val devices = linkedMapOf("a" to "Car", "b" to "ICCOA · Car", "c" to "Car")
        assertEquals(listOf("b", "a", "c"), projectionCandidates(devices, false).map { it.key })
        assertEquals(listOf("a", "b", "c"), projectionCandidates(devices, true).map { it.key })
    }
}
