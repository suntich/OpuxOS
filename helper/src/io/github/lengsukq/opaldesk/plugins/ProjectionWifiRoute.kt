package io.github.lengsukq.opaldesk.plugins

import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer

internal data class ProjectionWifiRoute(val local: Inet4Address, val peer: Inet4Address)
internal data class ProjectionWifiAddress(val address: Inet4Address, val prefix: Int) {
    fun accepts(peer: Inet4Address): Boolean {
        if (prefix !in 1..31 || address == peer || !address.usable() || !peer.usable()) return false
        val mask = -1 shl (32 - prefix)
        val local = ByteBuffer.wrap(address.address).int
        val gateway = ByteBuffer.wrap(peer.address).int
        if ((gateway and mask) != (local and mask)) return false
        val host = gateway and mask.inv()
        return prefix == 31 || (host != 0 && host != mask.inv())
    }

    private fun Inet4Address.usable() = !(isLoopbackAddress || isMulticastAddress || isAnyLocalAddress)
}

/** Use only a unique, reachable gateway of the network chosen by Android, never the first route. */
internal fun projectionWifiRoute(
    addresses: List<ProjectionWifiAddress>, gateways: List<Inet4Address>
): ProjectionWifiRoute? = gateways.distinct().flatMap { gateway ->
    addresses.filter { it.accepts(gateway) }.map { ProjectionWifiRoute(it.address, gateway) }
}.distinct().singleOrNull()

/** Legacy DhcpInfo is little endian and may describe another concurrent Wi-Fi interface. */
internal fun projectionDhcpRoute(
    addresses: List<ProjectionWifiAddress>, ip: Int, gateway: Int
): ProjectionWifiRoute? {
    fun decode(value: Int) = InetAddress.getByAddress(ByteArray(4) { (value ushr (8 * it)).toByte() }) as Inet4Address
    val phone = decode(ip)
    return projectionWifiRoute(addresses.filter { it.address == phone }, listOf(decode(gateway)))
}

/** Only replace a pending request. Never migrate an authenticated session to another network. */
internal class ProjectionWifiSelection<N : Any> {
    private var pending: N? = null
    private var bound: ProjectionWifiRoute? = null

    fun available(network: N): Boolean {
        if (bound != null && pending != network) return false
        pending = network
        return true
    }

    fun current(network: N): Boolean = network == pending

    fun update(network: N, route: ProjectionWifiRoute?, connect: (ProjectionWifiRoute) -> Unit): Boolean {
        if (!current(network)) return true
        if (bound != null) return bound == route
        if (route != null) {
            bound = route
            connect(route)
        }
        return true
    }
}
