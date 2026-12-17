package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.iap2.Iap2SenderSession
import java.io.IOException

internal fun Iap2SenderSession.WifiConfiguration.usableByHost() =
    ssid.isNotBlank() && passphrase.length in 8..63

/** session.run() still requires receiver identity and challenge proof. Only an explicit
 * accessory-provided password network may replace the Bluetooth bootstrap channel. */
internal fun Iap2SenderSession.CarPlayEndpoint.requireHandoff(bluetoothAlive: Boolean) {
    if (!bluetoothAlive && accessoryWifiOrNull()?.usableByHost() != true) {
        throw IOException("iAP2 link ended before Wi-Fi handoff")
    }
}
