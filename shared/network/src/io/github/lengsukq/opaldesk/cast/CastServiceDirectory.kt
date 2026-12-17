package io.github.lengsukq.opaldesk.cast

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

data class DiscoveredCastPeer(
    val serviceName: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val shortFingerprint: String = "",
)

/** DNS-SD yields numeric addresses. Preserve the interface zone required by link-local IPv6. */
internal fun preferredCastHost(addresses: List<InetAddress>, port: Int): String? {
    if (port !in 1..65535) return null
    var ipv6: String? = null
    var linkLocal: String? = null
    for (address in addresses) {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isMulticastAddress) continue
        val host = address.hostAddress ?: continue
        when {
            address is Inet4Address -> return host
            address !is Inet6Address -> continue
            !address.isLinkLocalAddress -> if (ipv6 == null) ipv6 = host.substringBefore('%')
            address.scopeId > 0 && linkLocal == null -> {
                linkLocal = if ('%' in host) host else "$host%${address.scopeId}"
            }
        }
    }
    return ipv6 ?: linkLocal
}

/**
 * Confined to the browser's serial executor. Identity, not a service name or IP address,
 * grants ownership: late callbacks cannot publish or delete a new incarnation.
 */
internal class CastServiceDirectory(private val publish: (List<DiscoveredCastPeer>) -> Unit) {
    private val owners = mutableMapOf<String, Any>()
    private val peers = mutableMapOf<String, DiscoveredCastPeer>()

    fun claim(name: String, owner: Any): Boolean {
        if (name.isBlank() || name in owners) return false
        owners[name] = owner
        return true
    }

    fun owns(name: String, owner: Any) = owners[name] === owner

    fun update(name: String, owner: Any, peer: DiscoveredCastPeer?) {
        if (!owns(name, owner)) return
        if (peer == null || peer.serviceName != name) {
            if (peers.remove(name) != null) publishSnapshot()
        } else if (peers.put(name, peer) != peer) {
            publishSnapshot()
        }
    }

    // Pre-34 resolveService is one-shot: the next discovery may refresh the same name.
    fun resolved(name: String, owner: Any, peer: DiscoveredCastPeer?) {
        if (!owns(name, owner)) return
        update(name, owner, peer)
        owners.remove(name)
    }

    fun release(name: String, owner: Any) {
        if (owns(name, owner)) forget(name)
    }

    fun forget(name: String): Any? {
        val owner = owners.remove(name)
        if (peers.remove(name) != null) publishSnapshot()
        return owner
    }

    fun clear(): List<Any> {
        val previous = owners.values.toList()
        owners.clear()
        if (peers.isNotEmpty()) {
            peers.clear()
            publish(emptyList())
        }
        return previous
    }

    private fun publishSnapshot() {
        publish(peers.values.distinctBy { it.host to it.port }.sortedBy { it.displayName })
    }
}
