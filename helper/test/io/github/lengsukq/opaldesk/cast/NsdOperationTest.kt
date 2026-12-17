package io.github.lengsukq.opaldesk.cast

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol.TlsBindScope
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import io.github.lengsukq.opaldesk.protocol.WifiListenerResult
import org.junit.Assert.*
import org.junit.Test

class NsdOperationTest {
    private val registration = NsdOperation<Pair<Int, String>, Any>()
    private val key = 21001 to "fp"
    private val first = Any()
    private val second = Any()

    @Test fun failedRegistrationIsRetryableAndPendingOrActiveIsDeduplicated() {
        registration.begin(key, first)
        assertEquals(NsdOperation.Phase.STARTING, registration.phase)
        assertTrue(registration.matches(key))
        assertTrue(registration.finished(first, failed = true))
        assertEquals(NsdOperation.Phase.FAILED, registration.phase)
        assertFalse(registration.matches(key))
        registration.begin(key, second)
        assertTrue(registration.started(second))
        assertEquals(NsdOperation.Phase.ACTIVE, registration.phase)
        assertTrue(registration.matches(key))
        assertFalse(registration.matches(21002 to "fp"))
        assertFalse(registration.matches(21001 to "new"))
    }

    @Test fun stoppingDuringRegistrationRejectsLateSuccessAndFailure() {
        registration.begin(key, first)
        assertSame(first, registration.stop())
        assertNull(registration.stop())
        assertFalse(registration.started(first))
        assertEquals(NsdOperation.Phase.IDLE, registration.phase)
        registration.begin(21002 to "new", second)
        assertFalse(registration.finished(first, failed = true))
        assertFalse(registration.finished(first, failed = false))
        assertTrue(registration.started(second))
    }

    @Test fun oldBrowseCannotPublishOrClearReplacement() {
        val browse = NsdOperation<Unit, Any>()
        browse.begin(Unit, first)
        assertTrue(browse.finished(first, failed = true))
        assertFalse(browse.matches(Unit))
        browse.begin(Unit, second)
        assertTrue(browse.started(second))
        assertFalse(browse.owns(first))
        assertFalse(browse.finished(first, failed = false))
        assertTrue(browse.owns(second))
        browse.stop()
        assertFalse(browse.owns(second))
    }

    @Test fun togglingShareReusesTheLastRealListenerNotTheDestinationDefault() {
        val port = 32109
        val state = WifiListenerResult(false, port, "fp", TlsBindScope.ALL).applyTo(RemoteStreamStatus())
        assertEquals(port, state.nextListenerPort)
        assertTrue(state.lanEndpoint.isEmpty())
        for (invalid in listOf(0, 80, 65536)) {
            assertEquals(io.github.lengsukq.opaldesk.net.CastPort.DEFAULT, state.copy(wifiPort = invalid).nextListenerPort)
        }
    }

    @Test fun actualReplyReplacesListenerAndPreservesSession() {
        val previous = RemoteStreamStatus(connected = true, lanIp = "fd00::1", publicIpv6Invite = "old")
        val reply = WifiListenerResult(true, 21002, "new", TlsBindScope.ALL)
        val active = reply.applyTo(previous)
        val endpoint = active.lanEndpoint
        assertTrue(endpoint.startsWith("[") && endpoint.endsWith("]:21002"))
        assertEquals(
            java.net.InetAddress.getByName("fd00::1"),
            java.net.InetAddress.getByName(endpoint.substringAfter('[').substringBefore(']')),
        )
        assertTrue(active.connected)
        assertEquals("new", active.certFingerprint)
        assertEquals("", active.publicIpv6Invite)
        assertEquals("", active.copy(lanIp = "").lanEndpoint)
        assertEquals("", active.copy(wifiPort = 0).lanEndpoint)
        val usb = reply.copy(scope = TlsBindScope.USB_TETHER_ONLY).applyTo(active)
        assertTrue(usb.isUsbTetherOnlyMode)
        assertEquals("", usb.lanEndpoint)
        val failed = reply.copy(enabled = false, error = "port_in_use").applyTo(active)
        assertFalse(failed.isLanShareActive)
        assertEquals("", failed.lanEndpoint)
    }
}
