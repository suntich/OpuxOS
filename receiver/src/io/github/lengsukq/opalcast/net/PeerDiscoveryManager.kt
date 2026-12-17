package io.github.lengsukq.opalcast.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opaldesk.cast.CastPeerBrowser
import io.github.lengsukq.opaldesk.cast.DiscoveredCastPeer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

typealias DiscoveredHostPeer = DiscoveredCastPeer

/**
 * Android 5.0–17 (API 21–37) `_opaldesk._tcp.` mDNS peer browser with `WifiManager.MulticastLock`
 * for older Wi-Fi stacks, `ServiceInfoCallback` on API 34+, and `ACCESS_LOCAL_NETWORK` guard on API 37+.
 */
object PeerDiscoveryManager {
    private const val TAG = "OpalCastNsd"
    const val SERVICE_TYPE = CastPeerBrowser.SERVICE_TYPE

    private val mainHandler = Handler(Looper.getMainLooper())
    private val nsdExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OpalCastNsd").apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArrayList<(List<DiscoveredHostPeer>) -> Unit>()

    private var multicastLock: WifiManager.MulticastLock? = null
    private val browser = CastPeerBrowser(
        executor = nsdExec,
        publish = { peers ->
            currentPeers = peers
            mainHandler.post { if (currentPeers === peers) listeners.forEach { it(peers) } }
        },
        log = { message, error -> Log.w(TAG, message, error) },
        onEnded = ::releaseMulticastLock,
    )

    @Volatile
    var currentPeers: List<DiscoveredHostPeer> = emptyList()
        private set

    fun addListener(listener: (List<DiscoveredHostPeer>) -> Unit) {
        listeners.addIfAbsent(listener)
        mainHandler.post { if (listener in listeners) listener(currentPeers) }
    }

    fun removeListener(listener: (List<DiscoveredHostPeer>) -> Unit) {
        listeners.remove(listener)
    }

    fun startBrowsing(ctx: Context) = browse(ctx.applicationContext, restart = false)

    fun restartBrowsing(ctx: Context) = browse(ctx.applicationContext, restart = true)

    private fun browse(appCtx: Context, restart: Boolean) {
        nsdExec.execute {
            if (restart) browser.stop()
            if (!AndroidApiCompat.hasLocalNetworkPermission(appCtx)) {
                browser.stop()
                return@execute
            }
            val mgr = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@execute
            acquireMulticastLock(appCtx)
            browser.start(mgr)
        }
    }

    fun stopBrowsing() {
        nsdExec.execute { browser.stop() }
    }

    private fun acquireMulticastLock(appCtx: Context) {
        try {
            val wm = appCtx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val lock = multicastLock ?: wm.createMulticastLock("OpalCast:mDNS").apply {
                setReferenceCounted(false)
            }
            multicastLock = lock
            if (!lock.isHeld) lock.acquire()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Multicast lock unavailable", error)
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Releasing multicast lock failed", error)
        }
    }
}
