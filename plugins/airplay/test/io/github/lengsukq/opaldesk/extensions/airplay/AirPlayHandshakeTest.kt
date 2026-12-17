package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AirPlayHandshakeTest {
    @Test
    fun knownPeerCannotDowngradeAfterTransportOrIdentityFailure() {
        for (mode in listOf("auto", "pin", "transient")) {
            for (failure in listOf(IOException(), AirPlayAuthFailure("airplay_identity_changed"))) {
                val calls = mutableListOf<String>()
                val error = assertThrows(AirPlayAuthFailure::class.java) {
                    AirPlayHandshake.authenticate(
                        remembered = true, mode = mode, transientAdvertised = true,
                        verifyRemembered = { calls.add("verify"); throw failure },
                        transient = { calls.add("transient"); error("unexpected") },
                        pairPin = { calls.add("pin"); error("unexpected") },
                    )
                }
                assertEquals(listOf("verify"), calls)
                assertEquals((failure as? AirPlayAuthFailure)?.reason ?: "airplay_verify", error.reason)
            }
        }
    }

    @Test
    fun transientRejectionOrMissingCapabilityNeverReachesStreaming() {
        for (advertised in listOf(true, false)) {
            var attempted = false
            val error = assertThrows(AirPlayAuthFailure::class.java) {
                AirPlayHandshake.authenticate(
                    remembered = false, mode = "transient", transientAdvertised = advertised,
                    verifyRemembered = { error("unexpected") },
                    transient = { attempted = true; throw IOException("rejected") },
                    pairPin = { error("unexpected") },
                )
            }
            assertEquals(advertised, attempted)
            assertEquals("airplay_pair_rejected", error.reason)
        }
    }

    @Test
    fun firstConnectionRequiresPinUnlessEncryptedTransientIsAdvertisedAndAllowed() {
        for (mode in listOf("auto", "pin")) {
            for (advertised in listOf(true, false)) {
                var pairedByPin = false
                AirPlayHandshake.authenticate(
                    remembered = false, mode = mode, transientAdvertised = advertised,
                    verifyRemembered = { error("unexpected") },
                    transient = { AirPlayPairVerify.SessionKeys.fromSharedSecret(ByteArray(32) { 1 }) },
                    pairPin = {
                        pairedByPin = true
                        AirPlayPairVerify.SessionKeys.fromSharedSecret(ByteArray(32) { 2 })
                    },
                ).use { assertTrue(it.controlWriteKey().size == 32) }
                assertEquals(mode == "pin" || !advertised, pairedByPin)
            }
        }
    }
}
