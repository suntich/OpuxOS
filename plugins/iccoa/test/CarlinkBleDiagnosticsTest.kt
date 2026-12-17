package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkBleDiagnosticsTest {
    @Test fun offerTimeoutShowsSubscriptionWriteCallbackAndPartialOffer() {
        val diagnostic = CarlinkBleDiagnostics()
        diagnostic.subscription(remoteRequested = false, descriptorPresent = true)
        diagnostic.requestWrite(withResponse = true)
        assertEquals("ble_offer_timeout_cl_wdq_f0_n", diagnostic.failureCode("ble_offer_timeout"))
        diagnostic.writeCallbackSucceeded()
        diagnostic.fragmentReceived()
        assertEquals("ble_offer_timeout_cl_wda_f1_p", diagnostic.failureCode("ble_offer_timeout"))
        assertEquals("wifi_offer_cl_wda_f1_i", diagnostic.failureCode("wifi_offer"))
        diagnostic.offerParsed()
        assertEquals("wifi_offer_cl_wda_f1_r", diagnostic.failureCode("wifi_offer"))
        assertEquals("network_lost", diagnostic.failureCode("network_lost"))
    }

    @Test fun onlyBoundedProtocolStatusAndCountsAreReported() {
        assertEquals("133", diagnosticGattStatus(133))
        assertEquals("257", diagnosticGattStatus(257))
        for (invalid in listOf(null, -1, 1000, Int.MAX_VALUE)) assertEquals("u", diagnosticGattStatus(invalid))
        val diagnostic = CarlinkBleDiagnostics()
        diagnostic.subscription(remoteRequested = true, descriptorPresent = false)
        diagnostic.requestWrite(withResponse = false)
        assertEquals("ble_offer_timeout_cm_wnq_f0_n", diagnostic.failureCode("ble_offer_timeout"))
        diagnostic.subscription(remoteRequested = true, descriptorPresent = true)
        assertEquals("ble_offer_timeout_cp_wnq_f0_n", diagnostic.failureCode("ble_offer_timeout"))
        diagnostic.subscriptionConfirmed()
        repeat(1200) { diagnostic.fragmentReceived() }
        val code = diagnostic.failureCode("ble_offer_timeout")
        assertEquals("ble_offer_timeout_ca_wnq_f999_p", code)
        assertTrue(code.matches(Regex("[a-zA-Z_][a-zA-Z_0-9]{0,47}")))
    }
}
