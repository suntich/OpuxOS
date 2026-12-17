package io.github.lengsukq.opaldesk.extensions.carplay

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

internal fun carPlayCandidate(name: String?, carAudio: Boolean, services: List<String>) =
    carAudio || name.orEmpty().contains("CarPlay", ignoreCase = true) ||
        services.any { it == "00000000-deca-fade-deca-deafdecacaff" ||
            it == "2d8d2466-e14d-451c-88bc-7301abea291a" }

/** Observe pairing changes while the system settings screen is open. Discovery never grants trust. */
@SuppressLint("MissingPermission")
internal class CarPlayDiscovery(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val report: (BluetoothDevice, Boolean) -> Unit,
) : BroadcastReceiver(), AutoCloseable {
    private var registered = false
    private var owned = false
    private var closed = false

    @Synchronized fun start(): Boolean {
        if (closed) return false
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(this, filter, Context.RECEIVER_EXPORTED)
        else context.registerReceiver(this, filter)
        registered = true
        if (adapter.isDiscovering) return true
        owned = adapter.startDiscovery()
        return owned
    }

    @Suppress("DEPRECATION")
    @Synchronized override fun onReceive(context: Context, intent: Intent) {
        if (closed) return
        if (intent.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED) {
            owned = false
            return
        }
        runCatching {
            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
            val bonded = device.bondState == BluetoothDevice.BOND_BONDED
            if (bonded || carPlayCandidate(device.name,
                    device.bluetoothClass?.deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
                    device.uuids.orEmpty().map { it.uuid.toString() })) report(device, bonded)
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        if (registered) runCatching { context.unregisterReceiver(this) }
        if (owned) runCatching { adapter.cancelDiscovery() }
    }
}
