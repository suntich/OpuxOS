package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.security.spec.PKCS8EncodedKeySpec

/** Only the verified receiver and client signing identity persist. Session keys and PINs never do. */
internal class WirelessPair(val phone:KeyPair, val car:ByteArray) {
    fun encode() = car + IccoaAuth.publicBytes(phone.public as ECPublicKey) + phone.private.encoded
    companion object {
        fun decode(bytes:ByteArray):WirelessPair {
            require(bytes.size in 129..2048)
            val phone = KeyPair(IccoaAuth.publicKey(bytes.copyOfRange(64,128)),
                KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes.copyOfRange(128,bytes.size))))
            return WirelessPair(phone,bytes.copyOfRange(0,64))
        }
    }
}

internal class WirelessOffer(json:JSONObject) {
    val ssid = json.getString("ssid")
    val passphrase = json.getString("psk")
    val address = carlinkPeerAddress(if (json.isNull("mac")) null else json.getString("mac"))
    val direct = when (json.getInt("type")) {
        1001 -> true
        1002 -> false
        else -> error("Unsupported transport")
    }
    val frequency = json.optInt("frequency",json.optInt("freq",json.optInt("channel"))).let {
        when (it) {
            in 1..13 -> 2407 + it * 5
            14 -> 2484
            in 32..177 -> 5000 + it * 5
            in 2412..2484, in 5000..5895, in 5955..7115 -> it
            else -> 0
        }
    }
    init {
        require(ssid.toByteArray().size in 1..32 && passphrase.length in 8..63)
        if (direct) require(ssid.matches(Regex("DIRECT-[A-Za-z0-9]{2}.*")))
    }
}
