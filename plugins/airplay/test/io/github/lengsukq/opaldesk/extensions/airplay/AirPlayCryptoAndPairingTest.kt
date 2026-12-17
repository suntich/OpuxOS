package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

class AirPlayCryptoAndPairingTest {
    @Test
    fun tlvFragmentsAndReassemblesLargeValues() {
        val large = ByteArray(600) { (it * 7 and 0xFF).toByte() }
        val encoded = AirPlayCrypto.encodeTlv(
            linkedMapOf(
                AirPlayPairSetup.TAG_STATE to byteArrayOf(3),
                AirPlayPairSetup.TAG_PUBLIC_KEY to large,
            ),
        )
        val decoded = AirPlayCrypto.decodeTlv(encoded)
        assertArrayEquals(byteArrayOf(3), decoded[AirPlayPairSetup.TAG_STATE])
        assertArrayEquals(large, decoded[AirPlayPairSetup.TAG_PUBLIC_KEY])
    }

    @Test
    fun ed25519AndX25519AndChaChaRoundTrip() {
        val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val pub = AirPlayCrypto.ed25519PublicFromSeed(seed)
        val message = "opaldesk-airplay-test".toByteArray()
        val sig = AirPlayCrypto.ed25519Sign(seed, message)
        assertTrue(AirPlayCrypto.ed25519Verify(pub, message, sig))

        val alice = AirPlayCrypto.x25519Generate()
        val bob = AirPlayCrypto.x25519Generate()
        val s1 = AirPlayCrypto.x25519Shared(alice.privateKey, bob.publicKey)
        val s2 = AirPlayCrypto.x25519Shared(bob.privateKey, alice.publicKey)
        assertArrayEquals(s1, s2)

        val key = AirPlayCrypto.hkdfSha512(s1, "Control-Salt", "Control-Write-Encryption-Key")
        val nonce = AirPlayCrypto.nonce64(42L)
        val aad = byteArrayOf(0x10, 0x00)
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, message, aad)
        val opened = AirPlayCrypto.chachaOpen(key, nonce, sealed, aad)
        assertArrayEquals(message, opened)
    }

    @Test
    fun hapEncryptedStreamsRoundTripMultiBlockPayload() {
        val key = ByteArray(32) { (it + 11).toByte() }
        val wire = ByteArrayOutputStream()
        val payload = ByteArray(2500) { (it * 13 and 0xFF).toByte() }
        HapEncryptedOutputStream(wire, key).use { out ->
            out.write(payload)
            out.flush()
        }
        val received = ByteArray(payload.size)
        HapEncryptedInputStream(ByteArrayInputStream(wire.toByteArray()), key).use { input ->
            AirPlayRtspClient.readFully(input, received, 0, received.size)
            assertEquals(-1, input.read())
        }
        assertArrayEquals(payload, received)
    }

    @Test
    fun pairVerifyRoundTripsWithSimulatedReceiver() {
        val rng = SecureRandom()
        val clientId = "client-uuid".toByteArray()
        val clientSeed = ByteArray(32).also { rng.nextBytes(it) }
        val clientPub = AirPlayCrypto.ed25519PublicFromSeed(clientSeed)

        val serverId = "AA:BB:CC:DD:EE:FF".toByteArray()
        val serverSeed = ByteArray(32).also { rng.nextBytes(it) }
        val serverPub = AirPlayCrypto.ed25519PublicFromSeed(serverSeed)

        val serverEph = AirPlayCrypto.x25519Generate()
        var serverShared: ByteArray? = null
        var serverEncKey: ByteArray? = null
        var clientEphPub: ByteArray? = null

        val transport = AirPlayPairSetup.Transport { req ->
            val tlv = AirPlayCrypto.decodeTlv(req)
            val state = tlv[AirPlayPairSetup.TAG_STATE]!![0].toInt()
            when (state) {
                1 -> {
                    clientEphPub = tlv[AirPlayPairSetup.TAG_PUBLIC_KEY]!!
                    serverShared = AirPlayCrypto.x25519Shared(serverEph.privateKey, clientEphPub!!)
                    serverEncKey = AirPlayCrypto.hkdfSha512(
                        serverShared!!,
                        "Pair-Verify-Encrypt-Salt",
                        "Pair-Verify-Encrypt-Info",
                    )
                    val proofMsg = AirPlayCrypto.concat(serverEph.publicKey, serverId, clientEphPub!!)
                    val sig = AirPlayCrypto.ed25519Sign(serverSeed, proofMsg)
                    val inner = AirPlayCrypto.encodeTlv(
                        mapOf(
                            AirPlayPairSetup.TAG_IDENTIFIER to serverId,
                            AirPlayPairSetup.TAG_SIGNATURE to sig,
                        ),
                    )
                    val enc = AirPlayCrypto.chachaSeal(serverEncKey!!, AirPlayCrypto.labelNonce("PV-Msg02"), inner)
                    AirPlayCrypto.encodeTlv(
                        mapOf(
                            AirPlayPairSetup.TAG_STATE to byteArrayOf(2),
                            AirPlayPairSetup.TAG_PUBLIC_KEY to serverEph.publicKey,
                            AirPlayPairSetup.TAG_ENCRYPTED to enc,
                        ),
                    )
                }
                3 -> {
                    val encM3 = tlv[AirPlayPairSetup.TAG_ENCRYPTED]!!
                    val inner = AirPlayCrypto.decodeTlv(
                        AirPlayCrypto.chachaOpen(serverEncKey!!, AirPlayCrypto.labelNonce("PV-Msg03"), encM3),
                    )
                    assertArrayEquals(clientId, inner[AirPlayPairSetup.TAG_IDENTIFIER])
                    val expectedMsg = AirPlayCrypto.concat(clientEphPub!!, clientId, serverEph.publicKey)
                    assertTrue(AirPlayCrypto.ed25519Verify(clientPub, expectedMsg, inner[AirPlayPairSetup.TAG_SIGNATURE]!!))
                    AirPlayCrypto.encodeTlv(mapOf(AirPlayPairSetup.TAG_STATE to byteArrayOf(4)))
                }
                else -> error("Unexpected state $state")
            }
        }

        val keys = AirPlayPairVerify.verify(
            AirPlayPairVerify.Identity(clientId, clientSeed),
            AirPlayPairVerify.TrustedPeer(serverId, serverPub),
            transport,
        )
        keys.use {
            val expectedWrite = AirPlayCrypto.hkdfSha512(serverShared!!, "Control-Salt", "Control-Write-Encryption-Key")
            assertArrayEquals(expectedWrite, it.controlWriteKey())
            assertEquals(32, it.streamKey(12345L).size)
        }
    }
}
