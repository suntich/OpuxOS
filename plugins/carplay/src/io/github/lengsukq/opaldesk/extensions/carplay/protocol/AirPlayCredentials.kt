package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import com.mcarplay.app.airplay.AirPlayCrypto
import java.security.SecureRandom

internal class AirPlayCredentials(val seed:ByteArray, val peer:AirPlayPairVerify.TrustedPeer?) {
    init { require(seed.size == 32) }
    fun verify(channel:AirPlayRtspSession,id:String,code:CharArray?,authorized:()->Boolean):ByteArray {
        try {
            check(authorized())
            val local = AirPlayPairVerify.Identity(id.toByteArray(), AirPlayPairVerify.Seed(seed))
            val trusted = peer ?: channel.setup(local,AirPlayCrypto.ed25519PublicKey(seed),checkNotNull(code))
            check(authorized())
            channel.verify(local,trusted)
            check(authorized())
            return seed + trusted.publicKey() + trusted.id()
        } finally {
            code?.fill(0.toChar())
            seed.fill(0)
        }
    }

    fun verifyWithCode(channel:AirPlayRtspSession,id:String,provider:AirPlayPairSetup.CodeProvider,authorized:()->Boolean):ByteArray {
        try {
            check(authorized())
            val local = AirPlayPairVerify.Identity(id.toByteArray(), AirPlayPairVerify.Seed(seed))
            val trusted = peer ?: channel.setupWithCode(local,AirPlayCrypto.ed25519PublicKey(seed),provider)
            check(authorized())
            channel.verify(local,trusted)
            check(authorized())
            return seed + trusted.publicKey() + trusted.id()
        } finally { seed.fill(0) }
    }

    companion object {
        fun load(bytes:ByteArray?):AirPlayCredentials {
            if (bytes == null) return AirPlayCredentials(ByteArray(32).also(SecureRandom()::nextBytes),null)
            try {
                require(bytes.size in 65..319)
                return AirPlayCredentials(bytes.copyOfRange(0,32),AirPlayPairVerify.TrustedPeer(
                    bytes.copyOfRange(64,bytes.size),bytes.copyOfRange(32,64)))
            } finally { bytes.fill(0) }
        }
        fun fingerprint(text:String):ByteArray {
            val hex = text.trim().replace(":","")
            require(hex.matches(Regex("[A-Fa-f0-9]{64}")))
            return ByteArray(32) { hex.substring(it*2,it*2+2).toInt(16).toByte() }
        }
    }
}
