package io.github.lengsukq.opaldesk.cast

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import io.github.lengsukq.opaldesk.BridgeService
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

typealias DiscoveredOpalPeer = DiscoveredCastPeer

/**
 * Standard AOSP [NsdManager] mDNS advertiser & browser for `_opaldesk._tcp.` enabling
 * automatic zero-config discovery between Android <-> Android and Android <-> Mac OpalDesk nodes.
 */
object OpalPeerDiscovery {
    private const val TAG = "OpalPeerNsd"
    const val SERVICE_TYPE = CastPeerBrowser.SERVICE_TYPE
    const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    /**
     * On Android 17 (API 37+), calling NsdManager.discoverServices without ACCESS_LOCAL_NETWORK
     * launches the system NsdPickerActivity modal on every call. Guard all NSD calls behind this check.
     */
    fun hasLocalNetworkPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 37) return true
        return try {
            ctx.checkSelfPermission(PERMISSION_ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    private val nsdExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OpalPeerNsd").apply { isDaemon = true }
    }
    private val _discoveredPeersFlow = MutableStateFlow<List<DiscoveredOpalPeer>>(emptyList())
    val discoveredPeersFlow: StateFlow<List<DiscoveredOpalPeer>> = _discoveredPeersFlow.asStateFlow()

    private var nsdManager: NsdManager? = null
    private val advertising = NsdOperation<Pair<Int, String>, NsdManager.RegistrationListener>()
    private var localLanIp = ""
    private val browser = CastPeerBrowser(
        executor = nsdExec,
        publish = { _discoveredPeersFlow.value = it },
        log = { message, error -> OpalLogStore.w(TAG, message, error) },
        accept = { !OpalPeerCastMutex.isSelfAddress(it, localLanIp) },
    )

    private fun manager(ctx: Context): NsdManager? = nsdManager ?: runCatching {
        (ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager).also { nsdManager = it }
    }.onFailure { OpalLogStore.w(TAG, "NSD unavailable", it) }.getOrNull()

    internal fun syncAdvertise(ctx: Context, status: RemoteStreamStatus) {
        val appCtx = ctx.applicationContext
        nsdExec.execute {
            localLanIp = status.lanIp.trim()
            val port = status.wifiPort
            val fp = status.certFingerprint
            if (!status.isLanShareActive || port !in 1..65535 || OpalPeerCastMutex.isReceivingActive ||
                BridgeService.sUserStopping || !hasLocalNetworkPermission(appCtx)
            ) {
                stopAdvertiseOnNsdThread()
                return@execute
            }
            val key = port to fp
            if (advertising.matches(key)) return@execute
            stopAdvertiseOnNsdThread()
            val mgr = manager(appCtx) ?: return@execute
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    nsdExec.execute {
                        if (advertising.started(this)) {
                            OpalLogStore.i(TAG, "Advertised ${serviceInfo.serviceName} on :$port")
                        } else {
                            runCatching { mgr.unregisterService(this) }
                        }
                    }
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    nsdExec.execute {
                        if (advertising.finished(this, failed = true)) {
                            OpalLogStore.w(TAG, "NSD advertise failed code=$errorCode")
                        }
                    }
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                    nsdExec.execute { advertising.finished(this, failed = false) }
                }

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    nsdExec.execute {
                        advertising.finished(this, failed = true)
                        OpalLogStore.w(TAG, "NSD unregister failed code=$errorCode")
                    }
                }
            }
            advertising.begin(key, listener)
            try {
                val info = NsdServiceInfo().apply {
                    serviceName = "OpalDesk-${Build.MODEL}".take(48)
                    serviceType = SERVICE_TYPE
                    setPort(port)
                    setAttribute("device", Build.MODEL.orEmpty())
                    if (fp.isNotBlank()) setAttribute("fp", fp)
                    setAttribute("v", "1")
                }
                mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (t: Throwable) {
                advertising.finished(listener, failed = true)
                OpalLogStore.w(TAG, "registerService failed", t)
            }
        }
    }

    fun stopAdvertise() {
        nsdExec.execute { stopAdvertiseOnNsdThread() }
    }

    private fun stopAdvertiseOnNsdThread() {
        val listener = advertising.stop() ?: return
        runCatching { nsdManager?.unregisterService(listener) }
            .onFailure { OpalLogStore.w(TAG, "unregisterService failed", it) }
    }

    fun startBrowsing(ctx: Context, selfLanIp: String) {
        val appCtx = ctx.applicationContext
        nsdExec.execute {
            localLanIp = selfLanIp.trim()
            if (BridgeService.sUserStopping || !hasLocalNetworkPermission(appCtx)) {
                browser.stop()
                return@execute
            }
            manager(appCtx)?.let(browser::start)
        }
    }

    fun stopBrowsing() {
        nsdExec.execute { browser.stop() }
    }
}
