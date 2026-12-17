package io.github.lengsukq.opaldesk.extensions.iccoa

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.hardware.usb.UsbAccessory
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionPairStore
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import java.io.*
import java.net.*
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

/** Helper-side entry. Binder transfers the authenticated media descriptor once per session. */
@SuppressLint("MissingPermission")
class IccoaConnector : ProjectionConnector {
    private lateinit var context:Context
    private lateinit var host:ProjectionConnector.Host
    private lateinit var profile:IccoaClientProfile
    private lateinit var pairs:ProjectionPairStore
    private var writeCccd = false
    private var selected = ""
    @Volatile private var remembered:WirelessPair? = null
    private val workers = ScheduledThreadPoolExecutor(5)
    private val resources = CopyOnWriteArrayList<AutoCloseable>()
    private val closed = AtomicBoolean()
    private val devices = ConcurrentHashMap<String,BluetoothDevice>()
    private val candidates = CarlinkScanBook()
    private val client = UUID.fromString("2abcc850-9935-4f8a-ba84-123456789101")
    private val server = UUID.fromString("2abcc850-9935-4f8a-ba84-123456789102")
    private val fragments = CarlinkOfferReader()
    private val bleDiagnostics = CarlinkBleDiagnostics()
    private val step = java.util.concurrent.atomic.AtomicLong()
    private var scanner:BluetoothLeScanner? = null
    @Volatile private var phase = State.CLOSED
    @Volatile private var gatt:BluetoothGatt? = null
    @Volatile private var pin:String? = null
    @Volatile private var wire:DataOutputStream? = null
    @Volatile private var geometry = ""
    private val submitted = AtomicBoolean()
    private val joined = AtomicBoolean()
    private val received = AtomicBoolean()

    override fun apiVersion() = 3
    override fun initialize(context:Context, host:ProjectionConnector.Host, settings:Map<String,String>) {
        this.context = context
        this.host = host
        writeCccd = remoteSubscription(settings)
        profile = IccoaClientProfile.load(context)
        pairs = ProjectionPairStore(context,"iccoa")
    }

    private fun <T:AutoCloseable> own(resource:T):T {
        resources.add(resource)
        if (closed.get()) {
            resource.close()
            throw EOFException()
        }
        return resource
    }
    private fun state(value:State, detail:String = "", timeout:Long = 0) {
        if (closed.get()) return
        val generation = step.incrementAndGet()
        phase = value
        host.state(value,detail)
        if (timeout > 0) workers.schedule({
            if (step.get() == generation && phase == value) fail(if (detail == "GATT") "ble_offer_timeout" else "timeout_" + value.name)
        },timeout,TimeUnit.SECONDS)
    }
    private fun guarded(stage:String, work:()->Unit) {
        if (closed.get()) return
        try { work() }
        catch (error:Exception) {
            fail(if (stage == "authentication") wirelessAuthFailure(error, remembered != null) else stage)
        }
    }
    private fun task(stage:String, work:()->Unit) = guarded(stage) {
        workers.execute { guarded(stage,work) }
    }

    private val scanCallback = object: ScanCallback() {
        override fun onScanFailed(code: Int) {
            if (phase == State.SCANNING) fail("ble_scan_" + diagnosticGattStatus(code))
        }
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::record)
        override fun onScanResult(callbackType: Int, result: ScanResult) = record(result)

        private fun record(result: ScanResult) = guarded("ble_scan") {
            if (phase != State.SCANNING || !result.isConnectable) return@guarded
            val device = result.device
            val id = device.address
            val name = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() } ?: device.name
            val hint = (result.scanRecord?.serviceUuids.orEmpty() +
                result.scanRecord?.serviceData.orEmpty().keys).any { isCarlinkService(it.uuid) }
            val label = candidates.update(id, name, hint) ?: return@guarded
            devices[id] = device
            host.device(id, label)
        }
    }
    override fun scan() = guarded("bluetooth") {
        state(State.SCANNING,timeout=60)
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return@guarded fail("ble_unavailable")
        if (!adapter.isEnabled) return@guarded fail("ble_disabled")
        if (Build.VERSION.SDK_INT < 31 &&
            context.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled != true
        ) return@guarded fail("ble_location")
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setLegacy(!adapter.isLeExtendedAdvertisingSupported).build()
        scanner = checkNotNull(adapter.bluetoothLeScanner).also { it.startScan(null,settings,scanCallback) }
    }
    override fun select(id:String) = guarded("ble_connect") {
        require(phase == State.SCANNING)
        state(State.JOINING,"GATT")
        scanner?.stopScan(scanCallback)
        selected = id
        openGatt()
    }

    private val bleHandler = Handler(Looper.getMainLooper())
    private val setup = CarlinkGattSetup(
        schedule = { delay, action ->
            bleHandler.postDelayed({ guarded("ble_link", action) }, delay)
        },
        reconnect = {
            state(State.JOINING, "GATT · 2/2")
            openGatt()
        },
        discover = {
            guarded("ble_services") { check(checkNotNull(gatt).discoverServices()) }
        },
        fail = ::fail
    )

    private fun openGatt() {
        val device = requireNotNull(devices[selected])
        val old = gatt
        gatt = null
        if (old != null) {
            runCatching { old.disconnect() }
            old.close()
        }
        setup.connecting()
        val connection = checkNotNull(device.connectGatt(context, false, callback,
            BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, bleHandler))
        gatt = connection
        own(AutoCloseable { if (gatt === connection) connection.close() })
    }

    private val callback = object:BluetoothGattCallback() {
        override fun onConnectionStateChange(g:BluetoothGatt,status:Int,newState:Int) = guarded("ble_link") {
            if (g !== gatt || received.get()) return@guarded
            if (status != 0 || newState == BluetoothProfile.STATE_DISCONNECTED) {
                setup.linkFailed("ble_link_" + diagnosticGattStatus(status))
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                setup.connected { g.requestMtu(512) }
            }
        }
        override fun onMtuChanged(g:BluetoothGatt, mtu:Int, status:Int) = guarded("ble_mtu") {
            if (g === gatt) setup.mtuComplete()
        }
        override fun onServicesDiscovered(g:BluetoothGatt,status:Int) = guarded("not_carlink") {
            if (g !== gatt || !setup.servicesReady()) return@guarded
            if (status != BluetoothGatt.GATT_SUCCESS) return@guarded fail("ble_service_status_${diagnosticGattStatus(status)}")
            val svc = g.getService(CARLINK_SERVICE) ?: return@guarded fail("ble_service_missing")
            if (svc.getCharacteristic(client) == null) return@guarded fail("ble_client_missing")
            val reply = svc.getCharacteristic(server) ?: return@guarded fail("ble_reply_missing")
            if (!g.setCharacteristicNotification(reply, true)) return@guarded fail("ble_notify_local")
            val descriptor = reply.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            bleDiagnostics.subscription(writeCccd, descriptor != null)
            setup.notificationsEnabled(writeCccd, descriptor, { cccd ->
                guarded("ble_subscribe") { subscribe(g, reply, cccd) }
            }, ::readyToPair)
        }
        @Suppress("DEPRECATION")
        private fun subscribe(g: BluetoothGatt, reply: BluetoothGattCharacteristic, cccd: BluetoothGattDescriptor) {
            val value = if (reply.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            val status = if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(cccd, value) else {
                cccd.value = value
                if (g.writeDescriptor(cccd)) BluetoothGatt.GATT_SUCCESS else null
            }
            if (status != BluetoothGatt.GATT_SUCCESS) fail("ble_cccd_request_${diagnosticGattStatus(status)}")
        }
        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            guarded("ble_subscribe") {
                if (g !== gatt || descriptor.characteristic.uuid != server) return@guarded
                if (setup.subscribed()) {
                    if (status != BluetoothGatt.GATT_SUCCESS) return@guarded fail("ble_cccd_callback_${diagnosticGattStatus(status)}")
                    bleDiagnostics.subscriptionConfirmed()
                    readyToPair()
                }
            }
        override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,status:Int) {
            if (g !== gatt || received.get()) return
            if (status != BluetoothGatt.GATT_SUCCESS) fail("ble_write_callback_${diagnosticGattStatus(status)}")
            else if (c.uuid == client) bleDiagnostics.writeCallbackSucceeded()
        }
        @Deprecated("API 30–32")
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic) {
            if (g === gatt && c.uuid == server) receive(c.value)
        }
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray) {
            if (g === gatt && c.uuid == server) receive(value)
        }
    }
    override fun remembered(id:String) = pairs.has(id)
    override fun forget(id:String) { if (phase == State.SCANNING) pairs.forget(id) }
    private fun readyToPair() = task("saved_pair") {
        remembered = pairs.read(selected)?.let { try { WirelessPair.decode(it) } finally { it.fill(0) } }
        if (remembered != null) submit(null) else state(State.PAIRING, timeout = 120)
    }
    override fun pair(pin:String) = guarded("pairing") {
        require(phase == State.PAIRING && pin.matches(Regex("[0-9]{6}")))
        submit(pin)
    }
    @Suppress("DEPRECATION")
    private fun submit(pin:String?) {
        check(submitted.compareAndSet(false,true))
        this.pin = pin
        state(State.JOINING,"GATT",30)
        val device = checkNotNull(gatt)
        val c = device.getService(CARLINK_SERVICE).getCharacteristic(client)
        val channel = IccoaClientProfile.channel(context)
        val bytes = if (pin == null) profile.clientInfoQuick(Build.MODEL,channel)
            else profile.clientInfo(pin,Build.MODEL,channel)
        val mode = when {
            c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 -> BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            else -> return fail("ble_write_unsupported")
        }
        bleDiagnostics.requestWrite(mode == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        guarded("ble_write") {
            val status = if (Build.VERSION.SDK_INT >= 33) device.writeCharacteristic(c,bytes,mode) else {
                c.writeType = mode
                c.value = bytes
                if (device.writeCharacteristic(c)) BluetoothGatt.GATT_SUCCESS else null
            }
            if (status != BluetoothGatt.GATT_SUCCESS) fail("ble_write_request_${diagnosticGattStatus(status)}")
        }
    }
    @Synchronized private fun receive(bytes:ByteArray) = guarded("wifi_offer") {
        if (received.get() || !submitted.get()) return@guarded
        bleDiagnostics.fragmentReceived()
        val offer = fragments.append(bytes) ?: return@guarded
        bleDiagnostics.offerParsed()
        received.set(true)
        state(State.JOINING,"Wi-Fi",60)
        val lease = object:ProjectionConnector.NetworkLease {
                override fun connected(transport:ProjectionTransport) {
                    if (joined.compareAndSet(false,true)) task("authentication") {
                        val secret = pin
                        pin = null
                        begin(WifiLink(transport),secret)
                    }
                }
                override fun lost() = fail("network_lost")
            }
        if (offer.direct) host.joinDirect(offer.ssid,offer.passphrase,offer.address,offer.frequency,lease)
        else host.joinWifi(offer.ssid,offer.passphrase,offer.address,lease)
    }

    override fun accepts(accessory:UsbAccessory) =
        accessory.manufacturer.equals("ICCOA",true) && accessory.model.equals("CarLink",true)

    override fun connectUsb(accessory:UsbAccessory,device:ParcelFileDescriptor) {
        own(device)
        task("usb_accessory") {
            require(accepts(accessory))
            val secret = usbSecret(requireNotNull(accessory.serial))
            val mux = own(UsbMux(FileInputStream(device.fileDescriptor),FileOutputStream(device.fileDescriptor)))
            task("usb_mux") { mux.run() }
            begin(UsbLink(mux),secret)
        }
    }
    private fun begin(link:CarlinkLink, secret:String?) {
        val session = own(CarlinkSession(link,endpoint,::fail))
        state(State.AUTHENTICATING,timeout=30)
        val identity = remembered?.phone ?: IccoaAuth.newKeyPair()
        val auth = IccoaAuth(secret,profile.id,Build.MODEL,identity,remembered?.car,link.usb)
        session.start(auth, onTrusted = {
            if (!link.usb && remembered == null && !closed.get()) {
                val record = WirelessPair(identity,checkNotNull(auth.verifiedCarIdentity)).encode()
                try { pairs.save(selected,record) } finally { record.fill(0) }
            }
        }) {
            state(State.NEGOTIATING,timeout=50)
        }
    }

    private val endpoint = object:CarlinkSession.Media {
        override fun start(config:IccoaVideoConfig,rtp:Socket):Boolean {
            val target = if (joined.get()) {
                ParcelFileDescriptor.fromSocket(rtp)
            } else {
                val pair = ParcelFileDescriptor.createSocketPair()
                val source = own(pair[0])
                task("usb_video") {
                    FileInputStream(source.fileDescriptor).copyTo(rtp.getOutputStream(),16384)
                }
                pair[1]
            }
            val channel = target.use {
                own(checkNotNull(host.project(config.width,config.height,config.fps,it)))
            }
            val ack = FileInputStream(channel.fileDescriptor)
            val result = ack.read()
            check(result in 1..2)
            wire = DataOutputStream(FileOutputStream(channel.fileDescriptor))
            task("desktop_closed") { ack.read(); fail("desktop_closed") }
            geometry = "${config.width} × ${config.height}"
            state(State.STREAMING,geometry)
            return result == 2
        }
        override fun pause() { send(Commands.PAUSE); state(State.PAUSED) }
        override fun resume() { send(Commands.RESUME); state(State.STREAMING,geometry) }
        override fun idr() = send(Commands.IDR)
        override fun key(code:Int) = send(Commands.KEY,code)
        override fun cancel() = send(Commands.CANCEL)
        override fun touch(event:CarTouch) = with(event) { send(Commands.TOUCH,action,x,y,x2,y2,index) }
    }

    private fun send(command:Int,vararg values:Int) {
        val output = wire ?: return
        synchronized(output) {
            output.writeByte(command)
            for (value in values) output.writeInt(value)
            output.flush()
        }
    }
    private fun fail(stage:String) = finish(State.FAILED,bleDiagnostics.failureCode(stage))
    override fun close() = finish(State.CLOSED,"")
    private fun finish(result:State,detail:String) {
        if (!closed.compareAndSet(false,true)) return
        pin = null
        phase = result
        synchronized(this) { fragments.clear() }
        bleHandler.removeCallbacksAndMessages(null)
        workers.shutdownNow()
        runCatching { scanner?.stopScan(scanCallback) }
        if (::host.isInitialized) host.state(result,detail)
        Thread({
            resources.reversed().forEach { runCatching { it.close() } }
        }, "Carlink-release").start()
    }
}

internal fun usbSecret(serial:String):String {
    require(serial.length <= 512)
    val fields = serial.split(';')
    require(fields.size >= 5 && fields[0].matches(Regex("[0-9a-fA-F]{12}")))
    return fields[3].also { require(it.matches(Regex("[A-Za-z0-9+/]{8}"))) }
}
