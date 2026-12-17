package io.github.lengsukq.opaldesk.extensions.carplay

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.content.SharedPreferences
import android.hardware.usb.UsbAccessory
import android.net.Network
import android.os.Build
import android.os.ParcelFileDescriptor
import com.mcarplay.app.airplay.TimingServer
import com.mcarplay.app.iap2.Iap2SenderSession
import com.mcarplay.app.iap2.AutoAccessoryAuthenticator
import com.mcarplay.app.iap2.AccessoryIdentityException
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionPairStore
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.*
import java.io.IOException
import java.net.*
import java.security.SecureRandom
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.*

/** Single-use phone entry. The system and the user select the link. Only a verified AirPlay
 * receiver on that link can trigger creation of the desktop. */
@SuppressLint("MissingPermission")
class CarPlayConnector : ProjectionConnector {
    private lateinit var context:Context
    private lateinit var host:ProjectionConnector.Host
    private lateinit var settings:Map<String,String>
    private lateinit var pairs:ProjectionPairStore
    private lateinit var accessoryPins:ProjectionPairStore
    private lateinit var identities:ProjectionPairStore
    private lateinit var iap2History:SharedPreferences
    private lateinit var identity:String
    private val workers = ScheduledThreadPoolExecutor(4)
    private val closed = AtomicBoolean()
    private val generation = AtomicLong()
    private val stateLock = Any()
    private val joining = AtomicBoolean()
    private val joined = AtomicBoolean()
    private val selected = AtomicBoolean()
    private val owned = CopyOnWriteArrayList<AutoCloseable>()
    private val code = CompletableFuture<CharArray>()
    private val awaitingAirPlayCode = AtomicBoolean()
    private val trustDecision = CompletableFuture<Boolean>()
    private val pendingTrust = AtomicReference<String?>(null)
    @Volatile private var verifiedAccessoryPin:ByteArray? = null
    private val storedAirPlay = AtomicReference<ByteArray?>(null)
    @Volatile private var receiverLabel = "CarPlay"
    @Volatile private var discovery: CarPlayDiscovery? = null
    private val devices = ConcurrentHashMap<String,BluetoothDevice>()
    private val invitationPort = CompletableFuture<Int>()
    private val wiredCandidate = AtomicReference<Pair<Network,ProjectionTransport>?>(null)
    @Volatile private var record = ""
    @Volatile private var streaming = false

    override fun apiVersion() = 3
    override fun initialize(context:Context, host:ProjectionConnector.Host, settings:Map<String,String>) {
        this.context = context
        this.host = host
        this.settings = settings
        pairs = ProjectionPairStore(context,"carplay")
        accessoryPins = ProjectionPairStore(context,"carplaytrust")
        identities = ProjectionPairStore(context,"carplayidentity")
        iap2History = context.getSharedPreferences("carplay-iap2",Context.MODE_PRIVATE)
        val prefs = context.getSharedPreferences("carplay-client",Context.MODE_PRIVATE)
        identity = prefs.getString("id",null) ?: run {
            val bytes = ByteArray(6).also(SecureRandom()::nextBytes)
            bytes[0] = ((bytes[0].toInt() and 252) or 2).toByte()
            val value = bytes.joinToString(":") { "%02X".format(Locale.ROOT,it.toInt() and 255) }
            check(prefs.edit().putString("id",value).commit())
            value
        }
    }

    // Only a valid challenge signature from the selected bonded device reaches this prompt.
    // Bind approval to a fresh attempt, the exact certificate, and the selected device.
    private fun confirmAccessory(fingerprint:ByteArray):Boolean {
        if (closed.get()) return false
        val token = "trust:" + UUID.randomUUID().toString().replace("-", "") + ":" +
            fingerprint.joinToString("") { "%02x".format(Locale.ROOT,it.toInt() and 255) } + ":" + receiverLabel
        if (!pendingTrust.compareAndSet(null,token)) return false
        state(State.PAIRING,token)
        return try {
            val accepted = trustDecision.get(30,TimeUnit.SECONDS) && !closed.get()
            if (accepted) state(State.AUTHENTICATING,"iAP2",60)
            accepted
        } catch (_:TimeoutException) { throw AccessoryIdentityException("timeout_PAIRING") }
        catch (_:Exception) { false }
        finally { pendingTrust.compareAndSet(token,null) }
    }
    private fun <T:AutoCloseable> own(item:T):T {
        owned.add(item)
        if (closed.get()) { item.close(); error("Session ended") }
        return item
    }
    private fun state(next:State, detail:String="", timeout:Long=0) = synchronized(stateLock) {
        if (closed.get()) return@synchronized
        val token = generation.incrementAndGet()
        host.state(next,detail)
        if (timeout > 0) workers.schedule({
            synchronized(stateLock) {
                if (!closed.get() && generation.get() == token) fail(when {
                    detail == "USB" -> "usb_network"
                    next == State.AUTHENTICATING && detail == "Wi-Fi" -> "iap2_wifi_wait"
                    next == State.JOINING && detail == "AirPlay" -> "airplay_connect"
                    next == State.NEGOTIATING && detail == "AirPlay" -> "airplay_media"
                    else -> "timeout_" + next.name
                })
            }
        },timeout,TimeUnit.SECONDS)
        Unit
    }
    private fun task(stage:String,work:()->Unit) {
        if (closed.get()) return
        try {
            workers.execute {
                if (closed.get()) return@execute
                try { work() }
                catch (failure:Iap2LinkFailure) { fail(failure.code) }
                catch (failure:AirPlayFailure) { fail(failure.code) }
                catch (failure:AccessoryIdentityException) { fail(accessoryFailureCode(failure) ?: stage) }
                catch (_:Exception) { fail(stage) }
                catch (_:LinkageError) { fail("plugin_api") }
            }
        } catch (_:RejectedExecutionException) { fail(stage) }
    }
    override fun scan() = task("bluetooth") {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
        check(adapter.isEnabled)
        state(State.SCANNING,timeout=90)
        val zh = context.resources.configuration.locales[0].language == "zh"
        fun report(device: BluetoothDevice, bonded: Boolean) {
            if (selected.get() || closed.get() || (devices.size >= 128 && !devices.containsKey(device.address))) return
            val suffix = if (bonded) "" else if (zh) " · 请先在系统蓝牙配对" else " · Pair in Bluetooth settings"
            devices[device.address] = device
            host.device(device.address, (device.name ?: "CarPlay").take(48) + " · " + device.address.takeLast(5) + suffix)
        }
        val inquiry = own(CarPlayDiscovery(context, adapter, ::report))
        discovery = inquiry
        val searching = runCatching { inquiry.start() }.getOrDefault(false)
        adapter.bondedDevices.take(128).forEach { report(it, true) }
        if (!searching && devices.isEmpty()) fail("bond_required")
    }
    override fun remembered(id:String) = identities.has(id) || pairs.has(id) || accessoryPins.has(id)
    override fun forget(id:String) = synchronized(stateLock) {
        if (!selected.get()) { identities.forget(id); pairs.forget(id); accessoryPins.forget(id); iap2History.edit().remove(id).apply() }
    }
    override fun select(id:String) = task("iap2") {
        if (!synchronized(stateLock) { !closed.get() && selected.compareAndSet(false,true) }) return@task
        if (id.startsWith("usb/") && record == id) {
            val candidate = wiredCandidate.getAndSet(null)
            if (candidate != null) task("airplay") { start(candidate.first,candidate.second) }
            else joinWired(id.removePrefix("usb/"))
            return@task
        }
        discovery?.close()
        val device = checkNotNull(devices[id])
        if (device.bondState != BluetoothDevice.BOND_BONDED) { fail("bond_required"); return@task }
        val manualPeer = settings["accessory_peer"].orEmpty().trim()
        val manualPin = settings["accessory_pin"].orEmpty().trim()
        if (manualPin.isNotEmpty() && manualPeer.isNotEmpty() && !manualPeer.matches(Regex("[0-9a-fA-F]{2}(:[0-9a-fA-F]{2}){5}"))) {
            fail("certificate_peer"); return@task
        }
        val configured = manualPin.takeIf { manualPeer.isEmpty() || manualPeer.equals(id,true) }.orEmpty()
        val fingerprint = if (configured.isEmpty()) null else runCatching { AirPlayCredentials.fingerprint(configured) }
            .getOrElse { fail("certificate_required"); return@task }
        val saved = runCatching { identities.read(id)?.let(CarPlayPeerIdentity::decode) }.getOrElse { fail("saved_pair"); return@task }
        val remembered = saved?.pin ?: runCatching { accessoryPins.read(id) }.getOrElse { fail("saved_pair"); return@task }
        val airPlay = saved?.airPlay ?: runCatching { pairs.read(id) }.getOrElse { fail("saved_pair"); return@task }
        synchronized(stateLock) {
            if (closed.get()) { airPlay?.fill(0); return@task }
            storedAirPlay.set(airPlay)
        }
        if (remembered != null && remembered.size != 32) { fail("saved_pair"); return@task }
        receiverLabel = (device.name.orEmpty().filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .map { if (it.isWhitespace()) ' ' else it }.joinToString("").take(40).trim().ifBlank { "CarPlay" }) + " · " + id.takeLast(5)
        record = id
        state(State.JOINING,"RFCOMM")
        val socket = try {
            bluetooth(device)
        } catch (failure: RfcommLinkFailure) {
            fail(failure.code)
            return@task
        } catch (_:Exception) {
            fail("rfcomm_connect")
            return@task
        }
        state(State.AUTHENTICATING,"iAP2",95)
        val trust = AutoAccessoryAuthenticator(fingerprint,remembered,
            if (fingerprint != null) settings["algorithm"] ?: "auto" else "auto",
            approveFirstUse = ::confirmAccessory,
            onVerified = { verifiedAccessoryPin = it })
        // As in upstream Iap2Pairings, role follows successful iAP2 history, not RFCOMM direction.
        val previouslyIdentified = iap2History.getBoolean(id,false) || saved != null || remembered != null || airPlay != null
        val link = own(CarPlayBluetoothLink.begin(socket,device,!previouslyIdentified,trust,
            identity,"OpalDesk",::wifi,::endpoint))
        synchronized(stateLock) {
            if (closed.get()) return@task
            iap2History.edit().putBoolean(id,true).apply()
        }
        endpoint(link.endpoint())
        synchronized(stateLock) {
            if (closed.get() || joining.get()) return@task
            state(State.AUTHENTICATING, "Wi-Fi", 60)
            awaitBluetoothOffer(link)
        }
    }

    // After a verified offer, the selected network lease and authenticated AirPlay session
    // own liveness. Some receivers retire RFCOMM as soon as they transfer the credentials.
    private fun awaitBluetoothOffer(link: CarPlayExtension.BluetoothLink) {
        workers.schedule({
            if (closed.get() || joining.get()) return@schedule
            if (link.isAlive) awaitBluetoothOffer(link)
            else synchronized(stateLock) { if (!joining.get()) fail("iap2_handoff_closed") }
        }, 1, TimeUnit.SECONDS)
    }
    /** Some receivers call the phone's iAP2 service, others accept our outgoing connection.
     * Only a secure RFCOMM socket from the selected bonded device may win. */
    private fun bluetooth(device:BluetoothDevice):BluetoothSocket {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
        val race = RfcommRace<BluetoothSocket>()
        val diagnostics = RfcommDiagnostics()
        val incoming = runCatching { own(adapter.listenUsingRfcommWithServiceRecord("iAP2",
            UUID.fromString("00000000-deca-fade-deca-deafdecacafe"))) }.onFailure(race::incomingFailed).getOrNull()
        val capability = runCatching { own(adapter.listenUsingRfcommWithServiceRecord("CarPlay",
            UUID.fromString("2d8d2466-e14d-451c-88bc-7301abea291a"))) }.getOrNull()
        val outgoing = runCatching { own(device.createRfcommSocketToServiceRecord(
            UUID.fromString("00000000-deca-fade-deca-deafdecacaff"))) }.onFailure { error ->
            if (error is Exception) diagnostics.dialFailed(RfcommDialStep.CREATE, error, bluetoothErrorCode(error))
            race.outgoingFailed(error)
        }.getOrNull()
        if (incoming != null) workers.execute {
            runCatching {
                while (!closed.get() && !race.finished) {
                    // Closing the server in finally unblocks accept at the shared deadline.
                    val client = incoming.accept()
                    if (client.remoteDevice == device) {
                        race.connected(own(client))
                        break
                    }
                    client.close()
                }
            }.onFailure(race::incomingFailed)
        }
        if (outgoing != null) workers.execute {
            race.dial(outgoing, { adapter.cancelDiscovery() }, outgoing::connect) { error ->
                diagnostics.dialFailed(RfcommDialStep.CONNECT, error, bluetoothErrorCode(error))
            }
        }
        if (capability != null) {
            diagnostics.probeListening()
            // The selecting worker enforces the deadline independently of this blocking listener.
            workers.execute {
                diagnostics.drainProbes(capability::accept, { it.remoteDevice == device &&
                    device.bondState == BluetoothDevice.BOND_BONDED }) { !closed.get() && !race.finished }
            }
        }
        var connected: BluetoothSocket? = null
        try {
            return race.await(22, TimeUnit.SECONDS).also { connected = it }
        } catch (timeout: RfcommTimeout) {
            throw RfcommLinkFailure(diagnostics.failureCode(timeout.code))
        } catch (_: ExecutionException) {
            throw RfcommLinkFailure(diagnostics.failureCode("rfcomm_connect"))
        } finally {
            // Close a hanging dial before reporting a timeout or returning the inbound socket.
            if (connected !== outgoing) runCatching { outgoing?.close() }
            runCatching { incoming?.close() }
            runCatching { capability?.close() }
        }
    }

    private class RfcommLinkFailure(val code: String) : IOException()

    private fun bluetoothErrorCode(error: Exception): Int? =
        if (Build.VERSION.SDK_INT >= 34 && error is BluetoothSocketException) error.errorCode else null

    private fun endpoint(endpoint:Iap2SenderSession.CarPlayEndpoint) {
        if (endpoint.airPlayPort in 1024..65535 && !endpoint.portIsFallback)
            invitationPort.complete(endpoint.airPlayPort)
        endpoint.accessoryWifiOrNull()?.let(::wifi)
    }
    private fun wifi(offer:Iap2SenderSession.WifiConfiguration) {
        synchronized(stateLock) {
            if (closed.get() || joining.get()) return
            if (verifiedAccessoryPin == null || !offer.usableByHost()) { fail("wifi_offer"); return }
            joining.set(true)
            state(State.JOINING,"Wi-Fi",60)
        }
        host.joinWifi(offer.ssid,offer.passphrase,"",lease)
    }

    override fun usesWiredNetwork() = true
    override fun accepts(accessory:UsbAccessory) = false
    override fun connectUsb(accessory:UsbAccessory,device:ParcelFileDescriptor) { device.close(); fail("usb_network") }
    override fun wired() = task("usb_network") {
        val address = settings["wired_peer"].orEmpty().trim()
        record = "usb/$address"
        if (address.isNotEmpty() && pairs.has(record)) {
            state(State.SCANNING,timeout=60)
            host.device(record,"USB · $address")
        } else joinWired(address)
    }
    private fun joinWired(address:String) {
        state(State.JOINING,"USB",40)
        host.wiredNetwork(address,lease)
    }

    private val lease = object:ProjectionConnector.NetworkLease {
        override fun connected(transport:ProjectionTransport) = fail("network_required")
        override fun connectedOn(network:Network,transport:ProjectionTransport) {
            if (!joined.compareAndSet(false,true) || closed.get()) return
            if (record == "usb/") {
                val address = transport.peer().hostAddress?.substringBefore('%') ?: return fail("usb_network")
                record = "usb/$address"
                wiredCandidate.set(network to transport)
                state(State.SCANNING,timeout=60)
                host.device(record,"USB · $address")
            } else task("airplay") { start(network,transport) }
        }
        override fun lost() = fail("network_lost")
    }
    override fun pair(pin:String) {
        if (closed.get()) return
        val pending = pendingTrust.get()
        if (pending != null) {
            if (pin == pending) trustDecision.complete(true)
            return
        }
        if (awaitingAirPlayCode.get() && pin.matches(Regex("[0-9]{4,16}"))) code.complete(pin.toCharArray())
    }

    private fun start(network:Network,transport:ProjectionTransport) {
        state(State.JOINING,"AirPlay",35)
        val invites = own(CarPlayInvite(context,network,transport))
        invites.start(identity)
        val port = invites.port(invitationPort, settings["airplay_port"]) ?: return fail("airplay_port")
        check(!closed.get())
        val channel = airPlayStep("airplay_connect") { own(AirPlayRtspSession(transport.connect(port),5000)) }
        state(State.AUTHENTICATING,"AirPlay",35)
        val credentials = airPlayStep("saved_pair") {
            val stored = if (record.startsWith("usb/")) pairs.read(record) else storedAirPlay.getAndSet(null)
            AirPlayCredentials.load(stored)
        }
        val verified = airPlayStep("airplay_identity") {
            credentials.verifyWithCode(channel, identity, ::requestAirPlayCode) { !closed.get() }
        }
        try {
            savePair(verified, credentials.peer == null)
        } finally { verified.fill(0) }
        airPlayStep("airplay_media") { stream(network, transport, channel) }
    }

    private class AirPlayFailure(val code: String) : IOException()

    private inline fun <T> airPlayStep(code: String, run: () -> T): T = try {
        run()
    } catch (failure: AccessoryIdentityException) {
        throw failure
    } catch (_: Exception) {
        throw AirPlayFailure(code)
    }

    private fun requestAirPlayCode(): CharArray {
        check(!closed.get())
        awaitingAirPlayCode.set(true)
        state(State.PAIRING,"AirPlay")
        return try {
            val entered = code.get(120,TimeUnit.SECONDS)
            state(State.AUTHENTICATING,"AirPlay",35)
            entered
        } catch (_:TimeoutException) {
            throw AccessoryIdentityException("timeout_PAIRING")
        } finally {
            awaitingAirPlayCode.set(false)
        }
    }

    // Persist both identities together, and only after accessory proof and AirPlay Pair Verify.
    private fun savePair(verified: ByteArray, isNew: Boolean) = synchronized(stateLock) {
        check(!closed.get())
        if (record.startsWith("usb/")) {
            if (isNew) pairs.save(record, verified)
        } else {
            val combined = CarPlayPeerIdentity.encode(checkNotNull(verifiedAccessoryPin),verified)
            try { identities.save(record,combined) } finally { combined.fill(0) }
            pairs.forget(record)
            accessoryPins.forget(record)
        }
    }

    private fun stream(network: Network, transport: ProjectionTransport, channel: AirPlayRtspSession) {
        state(State.NEGOTIATING,"AirPlay",45)
        fun udp():DatagramSocket {
            val socket = own(DatagramSocket(null))
            network.bindSocket(socket)
            socket.bind(InetSocketAddress(transport.local(),0))
            return socket
        }
        val timing = TimingServer(socketFactory=::udp,peerAllowed={ it == transport.peer() })
        own(AutoCloseable { timing.stop() })
        check(timing.start())
        val desktop = own(RemoteDesktop(host))
        val cleanup = Executor { action -> Thread(action,"CarPlay-close").start() }
        val binding = own(CarPlayHostBinding(desktop,channel,{
            own(network.socketFactory.createSocket()).apply { bind(InetSocketAddress(transport.local(),0)) }
        },{ !closed.get() },cleanup) {
            if (!closed.get()) fail(if (streaming) "link_lost" else "airplay_media")
        })
        check(binding.start(identity,identity,"OpalDesk",timing.port,(settings["bitrate"]?.toInt() ?: 6)*1000))
        if (settings["audio"] != "false") binding.startAudio(::udp) { !closed.get() }
        check(binding.isPlaying())
        streaming = true
        state(State.STREAMING,"AirPlay")
    }
    private fun fail(reason:String) = finish(State.FAILED,reason)
    override fun close() = finish(State.CLOSED,"")
    private fun finish(result:State,detail:String) {
        synchronized(stateLock) {
            if (!closed.compareAndSet(false,true)) return
            generation.incrementAndGet()
        }
        workers.shutdownNow()
        code.thenAccept { it.fill(0.toChar()) }
        code.cancel(false)
        trustDecision.complete(false)
        pendingTrust.set(null)
        wiredCandidate.set(null)
        storedAirPlay.getAndSet(null)?.fill(0)
        if (::host.isInitialized) host.state(result,detail)
        Thread({
            owned.reversed().forEach { runCatching { it.close() } }
        },"CarPlay-release").start()
    }
}
