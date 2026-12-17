package io.github.lengsukq.opaldesk.extensions.iccoa

import io.github.lengsukq.opaldesk.extensions.iccoa.IccoaHandshakeException.Reason
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.*
import org.junit.Assert.*
import org.junit.Test

class WirelessAuthFailureTest {
    @Test fun tcpFailuresNeverBlamePinOrStoredCredentials() {
        for (quick in listOf(false, true)) {
            assertEquals("iccoa_connect", wirelessAuthFailure(ConnectException("private endpoint"), quick))
            assertEquals("iccoa_bind", wirelessAuthFailure(BindException(), quick))
            assertEquals("iccoa_timeout", wirelessAuthFailure(SocketTimeoutException(), quick))
            assertEquals("iccoa_interrupted", wirelessAuthFailure(EOFException(), quick))
            assertEquals("authentication", wirelessAuthFailure(IllegalStateException("private"), quick))
        }
    }

    @Test fun forgettingIsOnlySuggestedForKnownQuickRejections() {
        for (result in listOf(1L, 2L, 3L)) {
            val rejected = IccoaHandshakeException(Reason.RESPONSE_RESULT, result)
            assertEquals("iccoa_rejected_$result", wirelessAuthFailure(rejected, false))
            assertEquals(if (result == 3L) "iccoa_rejected_3" else "saved_pair", wirelessAuthFailure(rejected, true))
        }
        assertEquals("iccoa_identity_changed", wirelessAuthFailure(IccoaHandshakeException(Reason.TRUSTED_IDENTITY_MISMATCH), true))
        assertEquals("iccoa_signature", wirelessAuthFailure(IccoaHandshakeException(Reason.AGREEMENT_SIGNATURE), true))
        assertEquals("iccoa_pin_proof", wirelessAuthFailure(IccoaHandshakeException(Reason.PIN_MAC), false))
    }

    @Test fun rejectsUnboundedOrSensitivePeerResults() {
        for (result in listOf(null, -1L, 0L, 256L, 123456L, Long.MAX_VALUE)) {
            assertEquals("iccoa_rejected", wirelessAuthFailure(IccoaHandshakeException(Reason.RESPONSE_RESULT, result), false))
        }
    }

    private fun handshakeFailure(data: ByteArray): IccoaHandshakeException {
        val link = object : CarlinkLink {
            override val local = "127.0.0.1"
            override val usb = false
            override fun connect(port: Int) = object : Socket() {
                override fun getInputStream() = ByteArrayInputStream(data)
                override fun getOutputStream() = ByteArrayOutputStream()
            }
            override fun listen(port: Int): () -> Socket = error("Unexpected listener")
            override fun close() = Unit
        }
        return assertThrows(IccoaHandshakeException::class.java) {
            authenticate(link, IccoaAuth("012345", "phone", "test")) { fail("Unexpected listener") }
        }
    }

    @Test fun explicitSignInRejectionRetainsBoundedReasonAndNeverStartsMedia() {
        val response = ProtoWriter().int64(7, 4L).toByteArray()
        val error = handshakeFailure(IccoaControl.frame(3, 2, 2, response, 1))
        assertEquals(Reason.RESPONSE_RESULT, error.reason)
        assertEquals("iccoa_rejected_4", wirelessAuthFailure(error, false))
    }

    @Test fun wrongHandshakeChannelIsNotAPinErrorAndNeverPublishesListeners() {
        val error = handshakeFailure(IccoaControl.frame(1, 2, 2, byteArrayOf(), 1))
        assertEquals(Reason.RESPONSE_LANE, error.reason)
        assertEquals("iccoa_protocol", wirelessAuthFailure(error, false))
    }
}
