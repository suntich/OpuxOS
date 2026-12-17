package io.github.lengsukq.opalcast

import io.github.lengsukq.opaldesk.cast.CastServiceDirectory
import io.github.lengsukq.opaldesk.cast.DiscoveredCastPeer
import io.github.lengsukq.opaldesk.cast.preferredCastHost
import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class CastDiscoveryTest {
    private val name = "OpalDesk-Phone"
    private val old = Any()
    private val current = Any()
    private val peer = DiscoveredCastPeer(name, "Phone", "10.0.0.6", 21001)
    private var visible = emptyList<DiscoveredCastPeer>()
    private val directory = CastServiceDirectory { visible = it }

    @Test fun callbacksFromAStoppedBrowserCannotReplaceOrDeleteTheNewOwner() {
        assertTrue(directory.claim(name, old))
        directory.update(name, old, peer)
        assertEquals(listOf(old), directory.clear())
        assertTrue(visible.isEmpty())
        assertTrue(directory.claim(name, current))
        val updated = peer.copy(port = 21002)
        directory.update(name, current, updated)
        directory.update(name, old, peer)
        directory.update(name, old, null)
        directory.release(name, old)
        assertTrue(directory.owns(name, current))
        assertEquals(listOf(updated), visible)
    }

    @Test fun lostWhileResolvingCannotResurrectAnOldEndpoint() {
        directory.claim(name, old)
        directory.forget(name)
        assertTrue(directory.claim(name, current))
        directory.resolved(name, old, peer)
        assertTrue(visible.isEmpty())
        directory.resolved(name, current, peer)
        assertEquals(listOf(peer), visible)
        assertTrue(directory.claim(name, Any()))
    }

    @Test fun addressChangesReplacePreviousEntryAndLostRemovesIt() {
        directory.claim(name, current)
        assertFalse(directory.claim(name, old))
        directory.update(name, current, peer)
        val updated = peer.copy(host = "10.0.0.7", port = 21003)
        directory.update(name, current, updated)
        assertEquals(listOf(updated), visible)
        directory.forget(name)
        directory.update(name, current, peer)
        assertTrue(visible.isEmpty())
    }

    @Test fun linkLocalIpv6RequiresAScopeAndKeepsItForTheConnection() {
        val raw = InetAddress.getByName("fe80::1234")
        val scoped = Inet6Address.getByAddress(null, raw.address, 7)
        val v4 = InetAddress.getByName("10.0.0.6")
        val v6 = InetAddress.getByName("2001:db8::6")
        assertNull(preferredCastHost(listOf(raw), 21001))
        assertTrue(preferredCastHost(listOf(scoped), 21001)!!.endsWith("%7"))
        assertEquals(v6.hostAddress, preferredCastHost(listOf(scoped, v6), 21001))
        assertEquals(v4.hostAddress, preferredCastHost(listOf(v6, scoped, v4), 21001))
    }

    @Test fun discoveryRejectsInvalidDestinations() {
        for (host in listOf("0.0.0.0", "127.0.0.1", "224.0.0.251", "::", "::1", "ff02::fb")) {
            assertNull(host, preferredCastHost(listOf(InetAddress.getByName(host)), 21001))
        }
        val address = listOf(InetAddress.getByName("10.0.0.6"))
        for (port in listOf(-1, 0, 65536)) assertNull(preferredCastHost(address, port))
        for (port in listOf(1, 65535)) assertEquals(peer.host, preferredCastHost(address, port))
    }
}
