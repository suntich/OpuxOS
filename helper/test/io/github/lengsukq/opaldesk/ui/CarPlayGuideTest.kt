package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionStatus
import org.junit.Assert.*
import org.junit.Test

class CarPlayGuideTest {
    private val sha = "0123456789abcdef".repeat(4)
    private val nonce = "a".repeat(32)

    @Test fun onlyValidTrustPromptsExposeTheFingerprintNotTheApprovalToken() {
        assertEquals(CarPlayTrust(sha, ""), carPlayTrust("trust:$sha"))
        assertEquals(CarPlayTrust(sha, "车机 · AB:CD"), carPlayTrust("trust:$nonce:$sha:车机 · AB:CD"))
        assertNull(carPlayTrust("trust:$nonce:$sha:"))
        assertNull(carPlayTrust("trust:$nonce:$sha:peer\u202E"))
        assertNull(carPlayTrust("trust:$nonce:$sha:peer\n"))
        assertNull(carPlayTrust("trust:$nonce:$sha:" + "x".repeat(49)))
        assertNull(carPlayTrust("trust:$nonce"))
    }

    @Test fun connectingBluetoothIsNotStreamingAndTrustIsNotAPin() {
        fun step(state: State, detail: String) = carPlayStep(ProjectionStatus(state = state, detail = detail), true)
        assertTrue(step(State.JOINING, "RFCOMM").contains("蓝牙"))
        assertTrue(step(State.AUTHENTICATING, "Wi-Fi").contains("热点"))
        assertTrue(step(State.PAIRING, "AirPlay").contains("配对码"))
        assertFalse(step(State.PAIRING, "trust:$nonce:$sha:private").contains("private"))
        assertTrue(step(State.STREAMING, "AirPlay").contains("正在投屏"))
    }

    @Test fun failuresAreActionableInBothLanguagesAndNeverEchoRawDetails() {
        for (zh in listOf(true, false)) {
            assertTrue(carPlayFailure("usb_network", zh).contains("USB"))
            assertTrue(carPlayFailure("airplay_port", zh).contains("65535"))
            assertNotEquals(carPlayFailure("airplay_connect", zh), carPlayFailure("airplay_identity", zh))
            assertFalse(carPlayFailure("private_peer_123456", zh).contains("123456"))
            assertFalse(carPlayFailure("iap2_verify_crypto", zh).contains("PIN"))
        }
    }
}
