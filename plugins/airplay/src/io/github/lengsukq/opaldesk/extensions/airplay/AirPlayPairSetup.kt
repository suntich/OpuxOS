package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Arrays

/** HAP /pair-setup implementation: supports full PIN pairing (M1-M6) and transient pairing (M1-M4). */
internal object AirPlayPairSetup {
    const val TAG_METHOD = 0
    const val TAG_IDENTIFIER = 1
    const val TAG_SALT = 2
    const val TAG_PUBLIC_KEY = 3
    const val TAG_PROOF = 4
    const val TAG_ENCRYPTED = 5
    const val TAG_STATE = 6
    const val TAG_ERROR = 7
    const val TAG_SIGNATURE = 10
    const val TAG_FLAGS = 19

    private const val FLAG_TRANSIENT = 0x10

    fun interface Transport {
        @Throws(IOException::class)
        fun exchange(request: ByteArray): ByteArray
    }

    fun interface PinProvider {
        @Throws(IOException::class, GeneralSecurityException::class)
        fun requestPin(): CharArray
    }

    /** Full HAP PIN pairing (M1 -> M6). Returns verified peer Ed25519 identity. */
    fun pairWithPin(
        localId: ByteArray,
        localSeed: ByteArray,
        pinProvider: PinProvider,
        transport: Transport,
    ): AirPlayPairVerify.TrustedPeer {
        val localPublic = AirPlayCrypto.ed25519PublicFromSeed(localSeed)
        var pin: CharArray? = null
        var sessionKey: ByteArray? = null
        var encryptionKey: ByteArray? = null
        var controllerSignKey: ByteArray? = null
        var accessorySignKey: ByteArray? = null
        try {
            val m1 = AirPlayCrypto.encodeTlv(
                mapOf(
                    TAG_STATE to byteArrayOf(1),
                    TAG_METHOD to byteArrayOf(0),
                ),
            )
            val m2 = requireState(transport.exchange(m1), 2)
            val salt = requireField(m2, TAG_SALT, 16, 64)
            val serverPublicB = requireField(m2, TAG_PUBLIC_KEY, 1, 384)

            pin = pinProvider.requestPin()
            validatePin(pin)
            AirPlaySrpClient(salt, serverPublicB, pin).use { srp ->
                val m3 = AirPlayCrypto.encodeTlv(
                    mapOf(
                        TAG_STATE to byteArrayOf(3),
                        TAG_PUBLIC_KEY to srp.publicA(),
                        TAG_PROOF to srp.proof(),
                    ),
                )
                val m4 = requireState(transport.exchange(m3), 4)
                sessionKey = srp.verifyServerProof(requireField(m4, TAG_PROOF, 64, 64))
            }

            val secret = checkNotNull(sessionKey)
            encryptionKey = AirPlayCrypto.hkdfSha512(secret, "Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info")
            controllerSignKey = AirPlayCrypto.hkdfSha512(secret, "Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info")
            val transcript = AirPlayCrypto.concat(controllerSignKey, localId, localPublic)
            val signature = AirPlayCrypto.ed25519Sign(localSeed, transcript)
            val innerM5 = AirPlayCrypto.encodeTlv(
                mapOf(
                    TAG_IDENTIFIER to localId,
                    TAG_PUBLIC_KEY to localPublic,
                    TAG_SIGNATURE to signature,
                ),
            )
            val encryptedM5 = AirPlayCrypto.chachaSeal(encryptionKey, AirPlayCrypto.labelNonce("PS-Msg05"), innerM5)
            val m5 = AirPlayCrypto.encodeTlv(
                mapOf(
                    TAG_STATE to byteArrayOf(5),
                    TAG_ENCRYPTED to encryptedM5,
                ),
            )
            val m6 = requireState(transport.exchange(m5), 6)
            val encryptedM6 = requireField(m6, TAG_ENCRYPTED, 16, AirPlayCrypto.MAX_TLV)
            val peerFields = AirPlayCrypto.decodeTlv(
                AirPlayCrypto.chachaOpen(encryptionKey, AirPlayCrypto.labelNonce("PS-Msg06"), encryptedM6),
            )
            val peerId = requireField(peerFields, TAG_IDENTIFIER, 1, 255)
            val peerPublicKey = requireField(peerFields, TAG_PUBLIC_KEY, 32, 32)
            val peerSignature = requireField(peerFields, TAG_SIGNATURE, 64, 64)
            accessorySignKey = AirPlayCrypto.hkdfSha512(secret, "Pair-Setup-Accessory-Sign-Salt", "Pair-Setup-Accessory-Sign-Info")
            val accessoryTranscript = AirPlayCrypto.concat(accessorySignKey, peerId, peerPublicKey)
            if (!AirPlayCrypto.ed25519Verify(peerPublicKey, accessoryTranscript, peerSignature)) {
                throw GeneralSecurityException("Accessory Ed25519 signature rejected")
            }
            return AirPlayPairVerify.TrustedPeer(peerId, peerPublicKey)
        } finally {
            pin?.let { Arrays.fill(it, '\u0000') }
            listOf(sessionKey, encryptionKey, controllerSignKey, accessorySignKey).forEach {
                if (it != null) Arrays.fill(it, 0)
            }
        }
    }

    /** Transient HAP pairing (no PIN prompt, default PIN "3939") for open AirPlay receivers. */
    fun pairTransient(transport: Transport, pin: CharArray = "3939".toCharArray()): ByteArray {
        val m1 = AirPlayCrypto.encodeTlv(
            mapOf(
                TAG_STATE to byteArrayOf(1),
                TAG_METHOD to byteArrayOf(0),
                TAG_FLAGS to byteArrayOf(FLAG_TRANSIENT.toByte(), 0, 0, 0),
            ),
        )
        val m2 = requireState(transport.exchange(m1), 2)
        val salt = requireField(m2, TAG_SALT, 16, 64)
        val serverPublicB = requireField(m2, TAG_PUBLIC_KEY, 1, 384)
        AirPlaySrpClient(salt, serverPublicB, pin).use { srp ->
            val m3 = AirPlayCrypto.encodeTlv(
                mapOf(
                    TAG_STATE to byteArrayOf(3),
                    TAG_PUBLIC_KEY to srp.publicA(),
                    TAG_PROOF to srp.proof(),
                ),
            )
            val m4 = requireState(transport.exchange(m3), 4)
            return srp.verifyServerProof(requireField(m4, TAG_PROOF, 64, 64))
        }
    }

    private fun validatePin(pin: CharArray) {
        if (pin.size !in 4..16 || pin.any { it !in '0'..'9' }) {
            throw GeneralSecurityException("Invalid AirPlay PIN format")
        }
    }

    private fun requireState(body: ByteArray, expectedState: Int): Map<Int, ByteArray> {
        val fields = AirPlayCrypto.decodeTlv(body)
        if (fields.containsKey(TAG_ERROR)) {
            val code = fields[TAG_ERROR]?.firstOrNull()?.toInt()?.and(0xFF) ?: -1
            throw IOException("pair-setup error $code")
        }
        val state = requireField(fields, TAG_STATE, 1, 1)[0].toInt() and 0xFF
        if (state != expectedState) throw IOException("Unexpected pair-setup state $state (expected $expectedState)")
        return fields
    }

    private fun requireField(fields: Map<Int, ByteArray>, tag: Int, min: Int, max: Int): ByteArray {
        val value = fields[tag] ?: throw IOException("Missing TLV field $tag")
        if (value.size !in min..max) throw IOException("Invalid TLV field $tag length ${value.size}")
        return value
    }
}
