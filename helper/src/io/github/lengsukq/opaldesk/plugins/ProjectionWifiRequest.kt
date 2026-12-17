package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.NetworkLease
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport
import kotlinx.coroutines.*
import java.net.Inet4Address

/** All callbacks and lease changes stay on the attempt's main handler. */
internal class ProjectionWifiRequest(
    private val context: Context,
    private val scope: CoroutineScope,
    private val lease: NetworkLease,
    private val isClosed: () -> Boolean,
    private val own: (ProjectionTransport) -> Unit
) : ConnectivityManager.NetworkCallback() {
    private val networks = ProjectionWifiSelection<Network>()
    private var dhcp: Job? = null

    override fun onAvailable(network: Network) {
        if (isClosed()) return
        if (!networks.available(network)) lease.lost()
    }

    override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
        if (isClosed() || !networks.current(network)) return
        dhcp?.cancel()
        val addresses = properties.linkAddresses.mapNotNull { link ->
            (link.address as? Inet4Address)?.let { ProjectionWifiAddress(it, link.prefixLength) }
        }
        val routes = properties.routes.filter {
            it.hasGateway() && it.gateway is Inet4Address &&
                (it.`interface` == null || it.`interface` == properties.interfaceName)
        }
        val primary = routes.filter { it.isDefaultRoute }.ifEmpty { routes }
        if (primary.isNotEmpty() || addresses.isEmpty()) {
            bind(network, projectionWifiRoute(addresses, primary.mapNotNull { it.gateway as? Inet4Address }))
            return
        }
        // Some local-only hotspots publish an address but omit the gateway from LinkProperties.
        // Never guess a .1 host, query another LAN or relax the authenticated peer.
        dhcp = scope.launch {
            repeat(DHCP_ATTEMPTS) { attempt ->
                if (attempt > 0) delay(DHCP_DELAY_MS)
                if (isClosed() || !networks.current(network)) return@launch
                val route = withContext(Dispatchers.IO) { dhcpRoute(addresses) }
                if (route != null) {
                    bind(network, route)
                    return@launch
                }
            }
            bind(network, null)
        }
    }

    @Suppress("DEPRECATION")
    private fun dhcpRoute(addresses: List<ProjectionWifiAddress>): ProjectionWifiRoute? = try {
        context.getSystemService(WifiManager::class.java)?.dhcpInfo?.let {
            projectionDhcpRoute(addresses, it.ipAddress, it.gateway)
        }
    } catch (_: RuntimeException) {
        // Optional API may be inaccessible. Keep waiting for the system-selected route.
        null
    }

    private fun bind(network: Network, route: ProjectionWifiRoute?) {
        if (isClosed()) return
        val valid = networks.update(network, route) { selected ->
            val transport = ProjectionTransport(selected.local, selected.peer) { network.socketFactory.createSocket() }
            own(transport)
            lease.connectedOn(network, transport)
        }
        if (!valid) lease.lost()
    }

    override fun onLost(network: Network) {
        if (!isClosed() && networks.current(network)) lease.lost()
    }

    override fun onUnavailable() {
        if (!isClosed()) lease.lost()
    }

    private companion object {
        const val DHCP_ATTEMPTS = 3
        const val DHCP_DELAY_MS = 1_000L
    }
}
