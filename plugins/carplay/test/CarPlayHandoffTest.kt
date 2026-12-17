package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.iap2.Iap2SenderSession.CarPlayEndpoint
import com.mcarplay.app.iap2.WifiCredentialSource
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Test

class CarPlayHandoffTest {
    private val offered = CarPlayEndpoint(
        ssid = "LabAP", passphrase = "lab-password", channel = 36, securityType = 2, airPlayPort = 49152,
        deviceIdentifier = null, publicKey = null, sourceVersion = null, ipAddresses = emptyList(),
        wifiCredentialSource = WifiCredentialSource.ACCESSORY,
    )

    @Test fun retiringBluetoothAfterFullWifiOfferIsAllowed() {
        offered.requireHandoff(bluetoothAlive = false)
    }

    @Test fun aLiveLinkCanStillSupplyMissingCredentials() {
        offered.copy(wifiCredentialSource = WifiCredentialSource.KNOWN_SSID).requireHandoff(bluetoothAlive = true)
    }

    @Test fun cannotProceedOnDeadBluetoothWithUnusableOrUnconfirmedCredentials() {
        for (endpoint in listOf(
            offered.copy(wifiCredentialSource = WifiCredentialSource.KNOWN_SSID),
            offered.copy(wifiCredentialSource = WifiCredentialSource.NONE),
            offered.copy(ssid = " "), offered.copy(passphrase = ""), offered.copy(passphrase = "x".repeat(64)),
        )) assertThrows(IOException::class.java) { endpoint.requireHandoff(bluetoothAlive = false) }
    }
}
