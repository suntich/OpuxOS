package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.IOException
import java.security.MessageDigest
import java.util.Arrays

/** HAP /pair-verify implementation using persisted Ed25519 credentials and X25519 ephemeral ECDH. */
internal object AirPlayPairVerify {
    class Identity(id: ByteArray, seed: ByteArray) {
        val id: ByteArray = id.clone()
        val seed: ByteArray = seed.clone()

        init {
            require(id.size in 1..255) { "Identity ID must be 1..255 bytes" }
            require(seed.size == 32) { "Ed25519 seed must be 32 bytes" }
        }

        fun publicKey(): ByteArray = AirPlayCrypto.ed25519PublicFromSeed(seed)
    }

    class TrustedPeer(id: ByteArray, publicKey: ByteArray) {
        val id: ByteArray = id.clone()
        val publicKey: ByteArray = publicKey.clone()

        init {
            require(id.size in 1..255) { "Peer ID must be 1..255 bytes" }
            require(publicKey.size == 32) { "Peer Ed25519 public key must be 32 bytes" }
        }
    }

    class SessionKeys(
        private val writeKey: ByteArray,
        private val readKey: ByteArray,
        private val sharedSecret: ByteArray,
    ) : AutoCloseable {
        @Volatile private var destroyed = false

        @Synchronized fun controlWriteKey(): ByteArray {
            check(!destroyed) { "Session keys destroyed" }
            return writeKey.clone()
        }

        @Synchronized fun controlReadKey(): ByteArray {
            check(!destroyed) { "Session keys destroyed" }
            return readKey.clone()
        }

        @Synchronized fun eventKeys(): Pair<ByteArray, ByteArray> {
            check(!destroyed) { "Session keys destroyed" }
            val write = AirPlayCrypto.hkdfSha512(sharedSecret, "Events-Salt", "Events-Write-Encryption-Key")
            val read = AirPlayCrypto.hkdfSha512(sharedSecret, "Events-Salt", "Events-Read-Encryption-Key")
            return write to read
        }

        @Synchronized fun streamKey(connectionId: Long): ByteArray {
            check(!destroyed) { "Session keys destroyed" }
            require(connectionId > 0) { "Stream connection ID must be positive" }
            return AirPlayCrypto.chachaStreamKey(sharedSecret, connectionId)
        }

        @Synchronized override fun close() {
            destroyed = true
            Arrays.fill(writeKey, 0)
            Arrays.fill(readKey, 0)
            Arrays.fill(sharedSecret, 0)
        }

        companion object {
            fun fromSharedSecret(sharedSecret: ByteArray): SessionKeys = SessionKeys(
                writeKey = AirPlayCrypto.hkdfSha512(sharedSecret, "Control-Salt", "Control-Write-Encryption-Key"),
                readKey = AirPlayCrypto.hkdfSha512(sharedSecret, "Control-Salt", "Control-Read-Encryption-Key"),
                sharedSecret = sharedSecret.clone(),
            )
        }
    }

    fun verify(
        local: Identity,
        peer: TrustedPeer,
        transport: AirPlayPairSetup.Transport,
    ): SessionKeys {
        val ephemeral = AirPlayCrypto.x25519Generate()
        var shared: ByteArray? = null
        var encryptionKey: ByteArray? = null
        try {
            val m1 = AirPlayCrypto.encodeTlv(
                mapOf(
                    AirPlayPairSetup.TAG_STATE to byteArrayOf(1),
                    AirPlayPairSetup.TAG_PUBLIC_KEY to ephemeral.publicKey,
                ),
            )
            val m2 = requireState(transport.exchange(m1), 2)
            val remoteEphemeral = requireField(m2, AirPlayPairSetup.TAG_PUBLIC_KEY, 32, 32)
            val encryptedM2 = requireField(m2, AirPlayPairSetup.TAG_ENCRYPTED, 16, AirPlayCrypto.MAX_TLV)

            shared = AirPlayCrypto.x25519Shared(ephemeral.privateKey, remoteEphemeral)
            encryptionKey = AirPlayCrypto.hkdfSha512(shared, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
            val innerM2 = AirPlayCrypto.decodeTlv(
                AirPlayCrypto.chachaOpen(encryptionKey, AirPlayCrypto.labelNonce("PV-Msg02"), encryptedM2),
            )
            val receiverId = requireField(innerM2, AirPlayPairSetup.TAG_IDENTIFIER, 1, 255)
            val receiverProof = requireField(innerM2, AirPlayPairSetup.TAG_SIGNATURE, 64, 64)
            if (!MessageDigest.isEqual(peer.id, receiverId)) {
                throw AirPlayAuthFailure("airplay_identity_changed")
            }
            val peerMessage = AirPlayCrypto.concat(remoteEphemeral, receiverId, ephemeral.publicKey)
            if (!AirPlayCrypto.ed25519Verify(peer.publicKey, peerMessage, receiverProof)) {
                throw AirPlayAuthFailure("airplay_identity_changed")
            }

            val localMessage = AirPlayCrypto.concat(ephemeral.publicKey, local.id, remoteEphemeral)
            val localProof = AirPlayCrypto.ed25519Sign(local.seed, localMessage)
            val innerM3 = AirPlayCrypto.encodeTlv(
                mapOf(
                    AirPlayPairSetup.TAG_IDENTIFIER to local.id,
                    AirPlayPairSetup.TAG_SIGNATURE to localProof,
                ),
            )
            val encryptedM3 = AirPlayCrypto.chachaSeal(encryptionKey, AirPlayCrypto.labelNonce("PV-Msg03"), innerM3)
            val m3 = AirPlayCrypto.encodeTlv(
                mapOf(
                    AirPlayPairSetup.TAG_STATE to byteArrayOf(3),
                    AirPlayPairSetup.TAG_ENCRYPTED to encryptedM3,
                ),
            )
            requireState(transport.exchange(m3), 4)
            return SessionKeys.fromSharedSecret(shared)
        } finally {
            Arrays.fill(ephemeral.privateKey, 0)
            shared?.let { Arrays.fill(it, 0) }
            encryptionKey?.let { Arrays.fill(it, 0) }
        }
    }

    private fun requireState(body: ByteArray, expectedState: Int): Map<Int, ByteArray> {
        val fields = AirPlayCrypto.decodeTlv(body)
        if (fields.containsKey(AirPlayPairSetup.TAG_ERROR)) {
            val code = fields[AirPlayPairSetup.TAG_ERROR]?.firstOrNull()?.toInt()?.and(0xFF) ?: -1
            throw IOException("pair-verify error $code")
        }
        val state = requireField(fields, AirPlayPairSetup.TAG_STATE, 1, 1)[0].toInt() and 0xFF
        if (state != expectedState) throw IOException("Unexpected pair-verify state $state")
        return fields
    }

    private fun requireField(fields: Map<Int, ByteArray>, tag: Int, min: Int, max: Int): ByteArray {
        val value = fields[tag] ?: throw IOException("Missing TLV field $tag")
        if (value.size !in min..max) throw IOException("Invalid TLV field $tag length ${value.size}")
        return value
    }
}
