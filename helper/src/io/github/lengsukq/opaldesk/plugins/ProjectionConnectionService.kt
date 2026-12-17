package io.github.lengsukq.opaldesk.plugins

import android.app.*
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import android.content.*
import android.hardware.usb.*
import android.net.*
import android.net.wifi.WifiNetworkSpecifier
import android.os.*
import io.github.lengsukq.opaldesk.*
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicBoolean

internal data class ProjectionStatus(
    val id:Id? = null, val state:State = State.CLOSED, val detail:String = "",
    val devices:Map<String,String> = emptyMap(), val wired: Boolean = false
) {
    val active get() = state != State.CLOSED && state != State.FAILED
    fun owns(plugin:Id) = active && id == plugin
}

/** Foreground user-initiated connection. A service instance may handle several sequential attempts. */
class ProjectionConnectionService : Service() {
    companion object {
        internal val status = MutableStateFlow(ProjectionStatus())
        private var current:Attempt? = null
        private const val STOP = "projection.stop"
        internal fun start(ctx:Context,id:Id,version:Long,usb:Boolean,peer:String? = null) {
            if (status.value.active) return
            status.value = ProjectionStatus(id, State.JOINING, if (usb) "USB" else "", wired = usb)
            try {
                ctx.startForegroundService(Intent(ctx,ProjectionConnectionService::class.java)
                    .putExtra("id",id.value).putExtra("version",version).putExtra("usb",usb).putExtra("peer",peer))
            } catch (failure:RuntimeException) {
                OpalLogStore.w("Projection", "${id.value} start=${failure.javaClass.simpleName}")
                status.value = ProjectionStatus(id, State.FAILED, "permission", wired = usb)
            }
        }
        internal fun select(device:String) { current?.choose(device) }
        internal fun remembered(device:String) = current?.connector?.remembered(device) == true
        internal fun forget(device:String) { current?.connector?.forget(device) }
        internal fun pair(pin:String) {
            val snapshot = status.value
            if (snapshot.state != State.PAIRING) return
            if (snapshot.detail.startsWith("trust:") && pin != snapshot.detail) return
            if (!snapshot.detail.startsWith("trust:") && pin.startsWith("trust:")) return
            current?.connector?.pair(pin)
        }
        internal fun stop() { current?.cancel() }
    }

    override fun onBind(intent:Intent?) = null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if (intent?.action == STOP) { stop(); stopSelf(); return START_NOT_STICKY }
        if (current != null) return START_NOT_STICKY
        val id = Id.fromValue(intent?.getStringExtra("id"))
        if (intent == null || id?.connector == null) { stopSelf(); return START_NOT_STICKY }
        val attempt = Attempt(id,intent.getLongExtra("version",0),intent.getStringExtra("peer"),
            wired = intent.getBooleanExtra("usb", false))
        current = attempt
        try {
            val action = PendingIntent.getService(this,0,Intent(this,javaClass).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)
            val channel = "projection_link"
            val zh = resources.configuration.locales[0].language == "zh"
            val label = if (zh) "外部投屏" else "External projection"
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel,label,NotificationManager.IMPORTANCE_LOW))
            startForeground(4749,Notification.Builder(this,channel)
                .setSmallIcon(io.github.lengsukq.opaldesk.R.drawable.ic_stat_opaldesk)
                .setContentTitle("OpalDesk · " + OfficialPluginCatalog.find(id.value)?.title(zh))
                .setContentText(label).setOngoing(true)
                .addAction(Notification.Action.Builder(null,if (zh) "断开" else "Disconnect",action).build()).build())
            attempt.start()
        } catch (_:Exception) { attempt.finish(State.FAILED,"foreground") }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (current?.service === this) stop()
        super.onDestroy()
    }

    private inner class Attempt(val id:Id,val version:Long, private val preferredPeer:String? = null,
                                private val retries:Int = 0, private val wired: Boolean = false) : ProjectionConnector.Host {
        val service get() = this@ProjectionConnectionService
        private val main = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        private val closed = AtomicBoolean()
        private var transport:ProjectionTransport? = null
        private var callback:ConnectivityManager.NetworkCallback? = null
        private var receiver:BroadcastReceiver? = null
        var connector:ProjectionConnector? = null

        private var direct: DirectConnection? = null
        private var selected: String? = null
        private var streamed = false
        @Volatile private var cancelled = false

        fun cancel() { cancelled = true; finish(State.CLOSED,"") }

        fun choose(device: String) {
            if (closed.get() || selected != null) return
            OpalLogStore.i("Projection", "${id.value} select candidates=${status.value.devices.size}")
            selected = device
            connector?.select(device)
        }

        fun start() {
            OpalLogStore.i("Projection", "${id.value} version=$version usb=$wired retry=$retries preferred=${preferredPeer != null}")
            scope.launch {
                try {
                    val plugin = withContext(Dispatchers.IO) {
                        if (wired) OpalLogStore.i("Projection", "request ${vehicleUsb(applicationContext)}")
                        val loader = verifiedPluginLoader(id,version,BridgeClient.connectorBytes(id,version),
                            ProjectionConnector::class.java.classLoader!!)
                        val entry = Class.forName(checkNotNull(id.connector),false,loader)
                        require(entry.classLoader === loader && ProjectionConnector::class.java.isAssignableFrom(entry))
                        val result = entry.getDeclaredConstructor().newInstance() as ProjectionConnector
                        if (!id.matchesEntryApi(id.hostApi, result.apiVersion())) throw LinkageError()
                        check(BridgeClient.officialPluginState()[id].version == version)
                        val settings = checkNotNull(BridgeClient.readOfficialPluginSettings(id.value,version))
                        result.initialize(applicationContext,this@Attempt,settings.associate { it.id to it.value })
                        result
                    }
                    connector = plugin
                    when {
                        !wired -> plugin.scan()
                        plugin.usesWiredNetwork() -> plugin.wired()
                        else -> accessory(plugin)
                    }
                } catch (_:ClassNotFoundException) { finish(State.FAILED,"plugin_api") }
                catch (failure:Exception) {
                    OpalLogStore.w("Projection", "${id.value} load=${failure.javaClass.simpleName}")
                    finish(State.FAILED,"plugin_or_device")
                }
                catch (_:LinkageError) { finish(State.FAILED,"plugin_api") }
            }
        }

        private fun accessory(plugin:ProjectionConnector) {
            val manager = getSystemService(UsbManager::class.java)
            val accessories = manager.accessoryList.orEmpty()
            val matches = accessories.filter { plugin.accepts(it) }
            OpalLogStore.i("Projection", "usb accessories=${accessories.size} matches=${matches.size}")
            val selected = matches.singleOrNull() ?: return finish(State.FAILED,
                if (accessories.isEmpty()) "usb_not_found" else "usb_mismatch")
            val action = packageName + ".projection.USB." + java.util.UUID.randomUUID()
            val opened = AtomicBoolean()
            fun open() {
                if (closed.get() || !opened.compareAndSet(false,true)) return
                try {
                    if (!manager.hasPermission(selected)) return finish(State.FAILED,"usb_permission")
                    val descriptor = manager.openAccessory(selected) ?: return finish(State.FAILED,"usb_open")
                    OpalLogStore.i("Projection", "usb accessory opened")
                    plugin.connectUsb(selected,descriptor)
                } catch (_:Exception) { finish(State.FAILED,"usb_permission") }
            }
            val listener = object:BroadcastReceiver() {
                override fun onReceive(context:Context,intent:Intent) {
                    when (intent.action) {
                        UsbManager.ACTION_USB_ACCESSORY_DETACHED -> finish(State.CLOSED,"")
                        action -> open()
                    }
                }
            }
            val filter = IntentFilter(action).apply { addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED) }
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(listener,filter,Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(listener,filter)
            receiver = listener
            if (manager.hasPermission(selected)) open() else {
                manager.requestPermission(selected,PendingIntent.getBroadcast(service,0,
                    Intent(action).setPackage(packageName),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT))
                main.postDelayed({ if (!opened.get()) finish(State.FAILED,"usb_timeout") },60000)
            }
        }

        override fun joinWifi(ssid:String,passphrase:String,bssid:String,lease:ProjectionConnector.NetworkLease) {
            main.post {
                if (closed.get()) return@post
                try {
                    val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).setWpa2Passphrase(passphrase)
                    if (bssid.isNotBlank()) spec.setBssid(MacAddress.fromString(bssid))
                    val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .setNetworkSpecifier(spec.build()).build()
                    val cb = ProjectionWifiRequest(service, scope, lease, closed::get) { transport = it }
                    callback = cb
                    getSystemService(ConnectivityManager::class.java).requestNetwork(request,cb,main,45000)
                } catch (_:Exception) { finish(State.FAILED,"wifi_request") }
            }
        }

        override fun joinDirect(networkName:String,passphrase:String,address:String,frequency:Int,lease:ProjectionConnector.NetworkLease) {
            main.post {
                if (closed.get()) return@post
                try {
                    check(direct == null)
                    val connection = DirectConnection(service, main, lease)
                    direct = connection
                    connection.start(networkName,passphrase,address,frequency)
                } catch (_:Exception) { finish(State.FAILED,"p2p_setup") }
            }
        }

        override fun wiredNetwork(peer:String, lease:ProjectionConnector.NetworkLease) {
            main.post {
                if (closed.get()) return@post
                try {
                    val cm = getSystemService(ConnectivityManager::class.java)
                    val cb = WiredConnection(cm, peer, lease) { transport = it }
                    callback = cb
                    cm.registerNetworkCallback(NetworkRequest.Builder().clearCapabilities().build(), cb, main)
                } catch (_:Exception) { finish(State.FAILED,"usb_network") }
            }
        }

        override fun device(id:String,label:String) {
            main.post {
                if (!closed.get() && status.value.state == State.SCANNING) {
                    val old = status.value
                    status.value = old.copy(devices = old.devices + (id to label))
                    if (preferredPeer == id) choose(id)
                }
            }
        }
        override fun state(state:State,detail:String) {
            if (state == State.FAILED || state == State.CLOSED) finish(state,detail)
            else main.post {
                if (!closed.get()) {
                    val stage = projectionStageForLog(detail)
                    OpalLogStore.i("Projection", "${id.value} state=$state stage=$stage")
                    if (state == State.STREAMING) streamed = true
                    val limit = if (id == Id.CARPLAY && state == State.PAIRING && detail.startsWith("trust:")) 160 else 80
                    status.value = ProjectionStatus(id, state, detail.take(limit), wired = wired)
                }
            }
        }
        override fun project(width:Int,height:Int,fps:Int,media:ParcelFileDescriptor):ParcelFileDescriptor? {
            if (closed.get()) return null
            return BridgeClient.project(id,version,width,height,fps,media)
        }
        fun finish(state:State,detail:String) {
            if (!closed.compareAndSet(false,true)) return
            main.post {
                val code = detail.takeIf { state == State.FAILED && it.matches(Regex("[a-zA-Z_][a-zA-Z_0-9]{0,47}")) }.orEmpty()
                val last = status.value.takeIf { current === this && it.id == id }
                val stage = projectionStageForLog(last?.detail.orEmpty())
                OpalLogStore.i("Projection", "${id.value} end=$state code=$code last=${last?.state ?: State.CLOSED} stage=$stage devices=${last?.devices?.size ?: 0}")
                scope.cancel()
                main.removeCallbacksAndMessages(null)
                direct?.close()
                transport?.close()
                callback?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
                receiver?.let { runCatching { unregisterReceiver(it) } }
                connector?.let { Thread({ it.close() },"Projection-close").start() }
                if (current === this) {
                    if (!cancelled && retryAllowed(streamed,retries,state,detail)) {
                        val next = Attempt(id, version, selected ?: preferredPeer, retries + 1, wired)
                        current = next
                        status.value = ProjectionStatus(id, State.JOINING, "↻ ${retries + 1}/2", wired = wired)
                        next.main.postDelayed({ if (!next.closed.get()) next.start() }, 2500L shl retries)
                        return@post
                    }
                    current = null
                    status.value = if (cancelled) ProjectionStatus() else ProjectionStatus(id, state, detail.take(80), wired = wired)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }
}

/** Pairing details can carry a private trust token. Export only known transport stages. */
internal fun projectionStageForLog(detail: String): String = when (detail) {
    "GATT", "Wi-Fi", "USB", "RFCOMM", "iAP2", "AirPlay" -> detail
    "GATT · 2/2" -> "GATT-retry"
    else -> ""
}

/** Only a transport loss after a live desktop can trigger unattended recovery. */
internal fun retryAllowed(streamed:Boolean, retries:Int, state:State, detail:String) =
    streamed && retries in 0..1 && state == State.FAILED &&
        detail in setOf("network_lost","control_closed","control_write","ble_link","link_lost","usb_mux")
