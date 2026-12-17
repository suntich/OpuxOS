package io.github.lengsukq.opaldesk.extensions.carplay

import com.mcarplay.app.diagnostics.ConnectionMilestone
import com.mcarplay.app.iap2.AccessoryIdentityException
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import org.junit.Assert.*
import org.junit.Test

class Iap2DiagnosticsTest {
    @Test fun encodesLastCompletedMilestoneAndExceptionTypeOnly() {
        val diagnostic = Iap2Diagnostics()
        val sensitive = "MAC AA:BB:CC:DD:EE:FF PIN 313337 SSID car PSK password"
        assertEquals("iap2_socket_permission", diagnostic.failureCode(SecurityException(sensitive), false))
        diagnostic.negotiatingLink()
        assertEquals("iap2_link_io", diagnostic.failureCode(IOException(sensitive), false))
        diagnostic.reached(ConnectionMilestone.BT_LINK)
        assertEquals("iap2_identify_closed", diagnostic.failureCode(EOFException(sensitive), true))
        assertEquals("iap2_identify_timeout", diagnostic.failureCode(SocketTimeoutException(sensitive), false))
        diagnostic.reached(ConnectionMilestone.IAP2_IDENTIFIED)
        assertEquals("iap2_verify_crypto", diagnostic.failureCode(CertificateException(sensitive), false))
        diagnostic.reached(ConnectionMilestone.IAP2_AUTHENTICATED)
        diagnostic.reached(ConnectionMilestone.WIFI_JOINED)
        assertEquals("iap2_handoff_closed", diagnostic.failureCode(IOException(sensitive), true))
    }

    @Test fun onlyKnownTrustErrorsCanPassThrough() {
        val diagnostic = Iap2Diagnostics()
        diagnostic.reached(ConnectionMilestone.IAP2_IDENTIFIED)
        assertEquals("certificate_changed", diagnostic.failureCode(AccessoryIdentityException("certificate_changed"), false))
        assertEquals("timeout_PAIRING", diagnostic.failureCode(AccessoryIdentityException("timeout_PAIRING"), false))
        assertEquals("iap2_verify_io", diagnostic.failureCode(AccessoryIdentityException("private_peer_123456"), false))
    }
}
