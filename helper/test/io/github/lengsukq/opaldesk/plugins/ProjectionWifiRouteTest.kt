package io.github.lengsukq.opaldesk.plugins

import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class ProjectionWifiRouteTest {
    private fun ip(text: String) = InetAddress.getByName(text) as Inet4Address
    private val phone = ip("192.168.49.36")
    private val car = ip("192.168.49.1")
    private val addresses = listOf(ProjectionWifiAddress(phone, 24))
    private val route = ProjectionWifiRoute(phone, car)
    private fun dhcp(address: Inet4Address) = address.address.foldIndexed(0) { index, raw, octet ->
        raw or ((octet.toInt() and 255) shl (index * 8))
    }

    @Test fun excludesOfflinkOrAmbiguousGatewaysInsteadOfUsingTheFirstRoute() {
        assertEquals(route, projectionWifiRoute(addresses, listOf(ip("192.168.1.1"), car, car)))
        assertNull(projectionWifiRoute(addresses, listOf(car, ip("192.168.49.2"))))
        assertNull(projectionWifiRoute(addresses + ProjectionWifiAddress(ip("192.168.49.39"), 24), listOf(car)))
    }

    @Test fun dhcpFallbackRequiresExactLocalAddressAndUsableUnicastPeer() {
        assertEquals(route, projectionDhcpRoute(addresses, dhcp(phone), dhcp(car)))
        assertNull(projectionDhcpRoute(addresses, dhcp(ip("192.168.49.35")), dhcp(car)))
        for (invalid in listOf("0.0.0.0", "127.0.0.1", "224.0.0.1", "192.168.49.0",
            "192.168.49.255", "192.168.49.36", "192.168.50.1")) {
            assertNull(projectionDhcpRoute(addresses, dhcp(phone), dhcp(ip(invalid))))
        }
        assertFalse(ProjectionWifiAddress(phone, 0).accepts(car))
        assertFalse(ProjectionWifiAddress(phone, 32).accepts(car))
    }

    @Test fun callbacksForSupersededNetworksNeverBindOrDisconnectTheNewOne() {
        val selection = ProjectionWifiSelection<String>()
        assertTrue(selection.available("old"))
        assertTrue(selection.available("car"))
        assertFalse(selection.current("old"))
        var opened = 0
        assertTrue(selection.update("old", route) { opened++ })
        assertTrue(selection.update("car", null) { opened++ })
        assertEquals(0, opened)
        repeat(2) { assertTrue(selection.update("car", route) { opened++ }) }
        assertTrue(selection.update("old", null) { opened++ })
        assertFalse(selection.available("new"))
        assertFalse(selection.update("car", route.copy(peer = ip("192.168.49.3"))) { opened++ })
        assertFalse(selection.update("car", null) { opened++ })
        assertEquals(1, opened)
    }
}
