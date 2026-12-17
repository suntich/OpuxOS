package io.github.lengsukq.opaldesk.cast

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.util.ArrayDeque
import java.util.concurrent.Executor

/** Android sender and receiver share one DNS-SD lifecycle. Call start/stop on [executor]. */
internal class CastPeerBrowser(
    private val executor: Executor,
    publish: (List<DiscoveredCastPeer>) -> Unit,
    private val log: (String, Throwable?) -> Unit,
    private val accept: (String) -> Boolean = { true },
    private val onEnded: () -> Unit = {},
) {
    companion object {
        const val SERVICE_TYPE = "_opaldesk._tcp."
    }

    private val browsing = NsdOperation<Unit, NsdManager.DiscoveryListener>()
    private val directory = CastServiceDirectory(publish)
    private var manager: NsdManager? = null
    private class Request(val service: NsdServiceInfo)
    private val pending = ArrayDeque<Request>()
    private var resolving: Request? = null

    fun start(mgr: NsdManager) {
        if (browsing.matches(Unit)) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                executor.execute {
                    if (!browsing.started(this)) stopDiscovery(mgr, this)
                }
            }

            private fun finish(error: Int?) {
                executor.execute {
                    if (!browsing.finished(this, failed = error != null)) return@execute
                    clear(mgr)
                    if (error != null) log("NSD browse failed code=$error", null)
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = finish(errorCode)
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = finish(errorCode)
            override fun onDiscoveryStopped(serviceType: String) = finish(null)

            override fun onServiceFound(service: NsdServiceInfo) {
                executor.execute {
                    if (!browsing.owns(this)) return@execute
                    val type = service.serviceType.orEmpty().trim('.')
                    if (!type.equals(SERVICE_TYPE.trim('.'), ignoreCase = true)) return@execute
                    if (Build.VERSION.SDK_INT >= 34) {
                        observe(mgr, service)
                    } else {
                        val request = Request(service)
                        if (directory.claim(service.serviceName.orEmpty(), request)) {
                            pending.addLast(request)
                            pump()
                        }
                    }
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                executor.execute {
                    if (!browsing.owns(this)) return@execute
                    val owner = directory.forget(service.serviceName.orEmpty()) ?: return@execute
                    if (Build.VERSION.SDK_INT >= 34) unregister(mgr, owner) else if (owner is Request) pending.remove(owner)
                }
            }
        }
        manager = mgr
        browsing.begin(Unit, listener)
        try {
            mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (error: RuntimeException) {
            browsing.finished(listener, failed = true)
            clear(mgr)
            log("discoverServices failed", error)
        }
    }

    fun stop() {
        val mgr = manager ?: return
        val listener = browsing.stop()
        clear(mgr)
        if (listener != null) stopDiscovery(mgr, listener)
    }

    private fun stopDiscovery(mgr: NsdManager, listener: NsdManager.DiscoveryListener) {
        runCatching { mgr.stopServiceDiscovery(listener) }
            .onFailure { log("stopServiceDiscovery failed", it) }
    }

    private fun clear(mgr: NsdManager) {
        manager = null
        pending.clear()
        val previous = directory.clear()
        if (Build.VERSION.SDK_INT >= 34) previous.forEach { unregister(mgr, it) }
        onEnded()
    }

    private fun unregister(mgr: NsdManager, owner: Any) {
        if (Build.VERSION.SDK_INT >= 34 && owner is NsdManager.ServiceInfoCallback) {
            runCatching { mgr.unregisterServiceInfoCallback(owner) }
                .onFailure { log("unregisterServiceInfoCallback failed", it) }
        }
    }

    private fun observe(mgr: NsdManager, service: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT < 34) return
        val name = service.serviceName.orEmpty()
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (!directory.owns(name, this)) return
                directory.release(name, this)
                log("registerServiceInfoCallback failed code=$errorCode", null)
            }

            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                if (directory.owns(name, this)) directory.update(name, this, peer(serviceInfo))
            }

            override fun onServiceLost() = directory.update(name, this, null)

            override fun onServiceInfoCallbackUnregistered() = directory.release(name, this)
        }
        if (!directory.claim(name, callback)) return
        try {
            mgr.registerServiceInfoCallback(service, executor, callback)
        } catch (error: RuntimeException) {
            directory.release(name, callback)
            log("registerServiceInfoCallback failed", error)
        }
    }

    // API 21–33 allows a single outstanding resolve. Drain a retired request before
    // starting another even across stop/start; its token can no longer update the directory.
    @Suppress("DEPRECATION")
    private fun pump() {
        val mgr = manager ?: return
        while (resolving == null) {
            val next = pending.pollFirst() ?: return
            val name = next.service.serviceName
            if (!directory.owns(name, next)) continue
            resolving = next
            try {
                mgr.resolveService(next.service, object : NsdManager.ResolveListener {
                    private fun finish(result: NsdServiceInfo?) {
                        executor.execute {
                            if (resolving !== next) return@execute
                            resolving = null
                            if (directory.owns(name, next)) directory.resolved(name, next, result?.let(::peer))
                            pump()
                        }
                    }

                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = finish(null)
                    override fun onServiceResolved(resolved: NsdServiceInfo) = finish(resolved)
                })
            } catch (error: RuntimeException) {
                resolving = null
                directory.release(name, next)
                log("resolveService failed", error)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun peer(info: NsdServiceInfo): DiscoveredCastPeer? {
        val addresses = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else emptyList()
        val host = preferredCastHost(addresses.ifEmpty { listOfNotNull(info.host) }, info.port) ?: return null
        if (!accept(host)) return null
        val name = info.serviceName.orEmpty()
        val attrs = info.attributes
        return DiscoveredCastPeer(
            serviceName = name,
            displayName = attrs?.get("device")?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }
                ?: name.removePrefix("OpalDesk-").ifBlank { name },
            host = host,
            port = info.port,
            shortFingerprint = attrs?.get("fp")?.toString(Charsets.UTF_8).orEmpty(),
        )
    }
}
