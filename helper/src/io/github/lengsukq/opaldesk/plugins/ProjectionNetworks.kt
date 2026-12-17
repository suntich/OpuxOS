package io.github.lengsukq.opaldesk.plugins

import android.annotation.SuppressLint
import android.content.Context
import android.net.*
import android.net.wifi.p2p.*
import android.os.Handler
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.NetworkLease
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport
import java.net.*

/** Join a specified autonomous group as a client. Never replace another app's active group. */
@SuppressLint("MissingPermission")
internal class DirectConnection(context: Context, private val handler: Handler,
                                private val lease: NetworkLease) : AutoCloseable {
    private val manager = checkNotNull(context.getSystemService(WifiP2pManager::class.java))
    private val channel = checkNotNull(manager.initialize(context,handler.looper) { if (!closed) lease.lost() })
    private var closed = false
    private var connecting = false
    private var owned = false
    private var name = ""
    private var transport: ProjectionTransport? = null

    fun start(ssid:String, password:String, mac:String, frequency:Int) {
        name = ssid
        val builder = WifiP2pConfig.Builder().setNetworkName(ssid).setPassphrase(password)
        if (mac.isNotBlank()) builder.setDeviceAddress(MacAddress.fromString(mac))
        if (frequency > 0) builder.setGroupOperatingFrequency(frequency)
        val config = builder.build()
        manager.requestGroupInfo(channel) { existing ->
            if (closed) return@requestGroupInfo
            if (existing != null) {
                if (!existing.isGroupOwner && existing.networkName == name) poll() else lease.lost()
                return@requestGroupInfo
            }
            runCatching {
                connecting = true
                manager.connect(channel, config, object:WifiP2pManager.ActionListener {
                    override fun onSuccess() { if (!closed) poll() }
                    override fun onFailure(reason:Int) { if (!closed) lease.lost() }
                })
            }.onFailure { lease.lost() }
        }
    }

    private fun poll() {
        if (closed) return
        runCatching {
            manager.requestGroupInfo(channel) { group ->
                if (closed) return@requestGroupInfo
                if (group == null || group.isGroupOwner || group.networkName != name) {
                    if (transport != null) lease.lost() else handler.postDelayed(::poll, 600)
                    return@requestGroupInfo
                }
                owned = connecting
                runCatching {
                    manager.requestConnectionInfo(channel) { info ->
                        if (closed) return@requestConnectionInfo
                        runCatching {
                            val peer = info?.groupOwnerAddress as? Inet4Address
                            val local = NetworkInterface.getByName(group.getInterface())?.interfaceAddresses
                                ?.firstOrNull { it.address is Inet4Address && peer != null &&
                                    IpPrefix(it.address,it.networkPrefixLength.toInt()).contains(peer) }?.address
                            val prior = transport
                            if (prior != null && (local != prior.local() || peer != prior.peer())) lease.lost()
                            else if (local != null && peer != null && prior == null) {
                                transport = ProjectionTransport(local,peer) { Socket() }.also(lease::connected)
                            }
                            handler.postDelayed(::poll, if (transport == null) 600 else 3000)
                        }.onFailure { lease.lost() }
                    }
                }.onFailure { lease.lost() }
            }
        }.onFailure { lease.lost() }
    }
    override fun close() {
        closed = true
        transport?.close()
        runCatching {
            if (owned) manager.removeGroup(channel,null)
            else if (connecting) manager.cancelConnect(channel,null)
        }
        runCatching { channel.close() }
    }
}

/** Wired projection requires an OS-provided USB data network. Only on-link peers are accepted. */
internal class WiredConnection(private val manager:ConnectivityManager, address:String,
                               private val lease:NetworkLease, private val bound:(ProjectionTransport)->Unit)
    : ConnectivityManager.NetworkCallback() {
    private val configuredPeer = address.takeIf { it.isNotBlank() }?.let { InetAddresses.parseNumericAddress(it.substringBefore('%')) }?.also {
        require(!it.isLoopbackAddress && !it.isMulticastAddress && !it.isAnyLocalAddress)
    }
    private var selected:Network? = null
    private var local:InetAddress? = null
    private var selectedPeer:InetAddress? = null

    private fun isUsb(network:Network, properties:LinkProperties):Boolean {
        val iface = properties.interfaceName ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.usbLink(iface)
    }

    private fun gateway(properties:LinkProperties):InetAddress? = properties.routes.asSequence()
        .filter { it.isDefaultRoute && it.hasGateway() && it.`interface` == properties.interfaceName }
        .mapNotNull { it.gateway }.filter { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isMulticastAddress }
        .filter { peer -> properties.linkAddresses.any { it.address != peer && IpPrefix(it.address,it.prefixLength).contains(peer) } }
        .distinct().toList().singleOrNull()

    override fun onLinkPropertiesChanged(network:Network, properties:LinkProperties) {
        if (selected != null && selected != network) return
        val iface = properties.interfaceName ?: return
        val usb = isUsb(network,properties)
        // No address guessing or LAN probing: only a unique on-link gateway on a unique USB network.
        val peer = configuredPeer ?: gateway(properties)
        if (!usb || peer == null) {
            if (selected == network) lease.lost()
            return
        }
        if (configuredPeer == null && selected == null && manager.allNetworks.any { other ->
                other != network && manager.getLinkProperties(other)?.let { isUsb(other,it) && gateway(it) != null } == true
            }) return
        val source = properties.linkAddresses.firstOrNull { it.address != peer &&
            IpPrefix(it.address,it.prefixLength).contains(peer) }?.address
        if (!usb || source == null) {
            if (selected == network) lease.lost()
            return
        }
        if (selected != null) {
            if (local != source || selectedPeer != peer) lease.lost()
            return
        }
        runCatching {
            val target = if (peer is Inet6Address && peer.isLinkLocalAddress)
                Inet6Address.getByAddress(null,peer.address,checkNotNull(NetworkInterface.getByName(iface))) else peer
            val transport = ProjectionTransport(source,target) { network.socketFactory.createSocket() }
            selected = network
            local = source
            selectedPeer = peer
            bound(transport)
            lease.connectedOn(network,transport)
        }.onFailure { lease.lost() }
    }
    override fun onLost(network:Network) { if (network == selected) lease.lost() }
}
