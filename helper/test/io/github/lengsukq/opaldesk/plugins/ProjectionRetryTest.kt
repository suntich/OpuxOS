package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import org.junit.Assert.*
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import org.junit.Test

class ProjectionRetryTest {
    @Test fun onlyTheActivePackageIsLockedForChanges() {
        for (id in listOf(Id.CARPLAY, Id.ICCOA)) {
            for (state in State.values()) {
                val session = ProjectionStatus(id,state)
                val locked = Id.values().filter(session::owns)
                if (state == State.FAILED || state == State.CLOSED) assertTrue(locked.isEmpty())
                else assertEquals(listOf(id),locked)
            }
        }
    }

    @Test fun endLoggingKeepsOnlyKnownTransportStages() {
        assertEquals("GATT-retry", projectionStageForLog("GATT · 2/2"))
        assertEquals("iAP2", projectionStageForLog("iAP2"))
        assertEquals("", projectionStageForLog("trust:private:certificate:aa:bb"))
        assertEquals("", projectionStageForLog("GATT_AA_BB_CC_DD_EE_FF"))
        assertEquals("", projectionStageForLog("GATT 123456"))
    }

    @Test fun retriesAreBoundedAndRequireSuccessfulStreaming() {
        for (reason in listOf("network_lost","control_closed","link_lost","usb_mux")) {
            assertTrue(retryAllowed(true,0,State.FAILED,reason))
            assertTrue(retryAllowed(true,1,State.FAILED,reason))
            assertFalse(retryAllowed(true,2,State.FAILED,reason))
            assertFalse(retryAllowed(false,0,State.FAILED,reason))
            assertFalse(retryAllowed(true,0,State.CLOSED,reason))
        }
        for (reason in listOf("authentication","peer_closed","iap2","airplay","desktop_closed"))
            assertFalse(retryAllowed(true,0,State.FAILED,reason))
    }
}
