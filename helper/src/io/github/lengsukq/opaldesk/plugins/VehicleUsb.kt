package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id

internal fun carlinkAccessory(manufacturer: String?, model: String?) =
    manufacturer.equals("ICCOA", true) && model.equals("CarLink", true)

internal fun usbDataLink(usb: Boolean, ethernet: Boolean, name: String?) =
    usb || (ethernet && name?.matches(Regex("(usb|ncm|rndis|cdc)[0-9]+")) == true)

internal fun NetworkCapabilities.usbLink(name: String?) = usbDataLink(
    Build.VERSION.SDK_INT >= 31 && hasTransport(NetworkCapabilities.TRANSPORT_USB),
    hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET), name
)

// Only counts leave the probe. Never read serial numbers or log addresses or network names.
internal data class VehicleUsb(val accessories: Int, val matching: Int, val networks: Int) {
    fun candidate(installed: Set<Id>): Id? = when {
        matching == 1 && Id.ICCOA in installed -> Id.ICCOA
        networks > 0 && Id.CARPLAY in installed -> Id.CARPLAY
        else -> null
    }
}

@Suppress("DEPRECATION")
internal fun vehicleUsb(context: Context): VehicleUsb {
    val accessories = runCatching { context.getSystemService(UsbManager::class.java).accessoryList.orEmpty() }.getOrNull()
    val networks = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.count { network ->
            cm.getNetworkCapabilities(network)?.usbLink(cm.getLinkProperties(network)?.interfaceName) == true
        }
    }.getOrDefault(-1)
    return VehicleUsb(accessories?.size ?: -1,
        accessories?.count { carlinkAccessory(it.manufacturer, it.model) } ?: -1, networks)
}
