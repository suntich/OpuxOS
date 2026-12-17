package io.github.lengsukq.opaldesk.plugins

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.os.Build
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import java.util.UUID

internal data class VehicleCandidate(val plugin: Id, val address: String, val label: String, val needsBond: Boolean)

// Discovery is a hint only. Never infer presence from the system's saved device list.
private val carlinkName = Regex("iccoa|car[ _-]?link", RegexOption.IGNORE_CASE)

internal fun vehicleHint(ble: Boolean, name: String?, services: Collection<UUID>, carAudio: Boolean): Id? {
    val advertised = services.map { it.toString() }
    if (ble && (advertised.any { it == "2abcc850-9935-4f8a-ba84-123456789100" ||
            it == "0000fcfb-0000-1000-8000-00805f9b34fb" } ||
            name.orEmpty().contains(carlinkName))) return Id.ICCOA
    if (!ble && (carAudio || advertised.any { it == "00000000-deca-fade-deca-deafdecacaff" ||
            it == "2d8d2466-e14d-451c-88bc-7301abea291a" } ||
            name.orEmpty().contains("carplay", true))) return Id.CARPLAY
    return null
}

@SuppressLint("MissingPermission")
internal class VehicleDiscovery(
    private val context: Context,
    private val installed: Set<Id>,
    private val found: (VehicleCandidate) -> Unit,
) : AutoCloseable {
    private var adapter: BluetoothAdapter? = null
    private var scanner: BluetoothLeScanner? = null
    private var registered = false
    private var ownsInquiry = false
    private var closed = false

    private fun report(device: BluetoothDevice, record: ScanRecord? = null) {
        if (closed) return
        runCatching {
            val name = record?.deviceName ?: device.name
            val services = if (record != null)
                (record.serviceUuids.orEmpty() + record.serviceData.orEmpty().keys).map { it.uuid }
            else device.uuids.orEmpty().map { it.uuid }
            val plugin = vehicleHint(record != null, name, services,
                record == null && device.bluetoothClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO)
            if (plugin != null && plugin in installed) {
                val label = name.orEmpty().filterNot {
                    it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
                }.trim().take(48).ifBlank { plugin.value }
                found(VehicleCandidate(plugin, device.address, label,
                    plugin == Id.CARPLAY && device.bondState != BluetoothDevice.BOND_BONDED))
            }
        }.onFailure { OpalLogStore.w("Projection", "candidate_read_failed") }
    }

    private val scan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (result.isConnectable) result.scanRecord?.let { report(result.device, it) }
        }
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
        }
        override fun onScanFailed(errorCode: Int) = OpalLogStore.w("Projection", "nearby_ble_failed=$errorCode")
    }

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED) ownsInquiry = false
            else runCatching { intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) }
                .getOrNull()?.let { report(it) }
        }
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceDisconnected(profile: Int) = Unit
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            try {
                if (!closed) proxy.connectedDevices.forEach { report(it) }
            } catch (_: SecurityException) {
                OpalLogStore.w("Projection", "profile_permission")
            } finally {
                adapter?.closeProfileProxy(profile, proxy)
            }
        }
    }

    fun start() {
        val radio = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        adapter = radio
        OpalLogStore.i("Projection", "nearby start plugins=${installed.size}")
        if (Id.ICCOA in installed) runCatching {
            scanner = radio.bluetoothLeScanner
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setLegacy(!radio.isLeExtendedAdvertisingSupported).build()
            scanner?.startScan(null, settings, scan)
        }.onFailure { OpalLogStore.w("Projection", "nearby_ble_unavailable") }
        if (Id.CARPLAY in installed) runCatching {
            val filter = IntentFilter(BluetoothDevice.ACTION_FOUND).apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            else context.registerReceiver(receiver, filter)
            registered = true
            radio.getProfileProxy(context, listener, BluetoothProfile.A2DP)
            if (!radio.isDiscovering) {
                ownsInquiry = radio.startDiscovery()
                if (!ownsInquiry) OpalLogStore.w("Projection", "nearby_classic_start_failed")
            }
        }.onFailure { OpalLogStore.w("Projection", "nearby_classic_unavailable") }
    }

    override fun close() {
        closed = true
        if (registered) runCatching { context.unregisterReceiver(receiver) }
        if (ownsInquiry) runCatching { adapter?.cancelDiscovery() }
        runCatching { scanner?.stopScan(scan) }
    }
}
