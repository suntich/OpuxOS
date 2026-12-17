package io.github.lengsukq.opaldesk.extensions.airplay

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Arrays

/** HAP / RFC 5054 3072-bit SRP-6a SHA-512 client for AirPlay PIN pairing. */
internal class AirPlaySrpClient(
    salt: ByteArray,
    serverPublicB: ByteArray,
    pin: CharArray,
    username: String = "Pair-Setup",
) : AutoCloseable {
    private val publicA: ByteArray
    private val clientProof: ByteArray
    private val expectedServerProof: ByteArray
    private val sessionKey: ByteArray

    init {
        if (salt.size < 16 || serverPublicB.isEmpty() || serverPublicB.size > N_BYTES) {
            throw GeneralSecurityException("Invalid SRP parameters")
        }
        val bVal = BigInteger(1, serverPublicB)
        if (bVal.mod(N) == BigInteger.ZERO) throw GeneralSecurityException("Invalid SRP server public key")

        var aPriv: BigInteger
        var aPub: BigInteger
        do {
            aPriv = BigInteger(1, AirPlayCrypto.randomBytes(32))
            aPub = G.modPow(aPriv, N)
        } while (aPub.mod(N) == BigInteger.ZERO)

        val aBytes = pad(aPub)
        val bBytes = pad(bVal)
        val k = BigInteger(1, sha512(N_BYTES_ARRAY, pad(G)))
        val u = BigInteger(1, sha512(aBytes, bBytes))
        if (u == BigInteger.ZERO) throw GeneralSecurityException("Invalid SRP scrambling parameter")

        val credBytes = "$username:${String(pin)}".toByteArray(Charsets.UTF_8)
        val x = try {
            BigInteger(1, sha512(salt, sha512(credBytes)))
        } finally {
            Arrays.fill(credBytes, 0)
        }
        val gx = G.modPow(x, N)
        val base = bVal.subtract(k.multiply(gx).mod(N)).mod(N)
        val exp = aPriv.add(u.multiply(x))
        val sBytes = pad(base.modPow(exp, N))
        val session = sha512(sBytes)

        val hN = sha512(N_BYTES_ARRAY)
        val hG = sha512(byteArrayOf(5))
        val hNG = ByteArray(hN.size) { i -> (hN[i].toInt() xor hG[i].toInt()).toByte() }
        val hI = sha512(username.toByteArray(Charsets.UTF_8))

        publicA = aBytes
        clientProof = sha512(hNG, hI, salt, aBytes, bBytes, session)
        expectedServerProof = sha512(aBytes, clientProof, session)
        sessionKey = session
        Arrays.fill(sBytes, 0)
    }

    fun publicA(): ByteArray = publicA.clone()
    fun proof(): ByteArray = clientProof.clone()

    fun verifyServerProof(serverProofM2: ByteArray): ByteArray {
        if (!MessageDigest.isEqual(expectedServerProof, serverProofM2)) {
            throw GeneralSecurityException("SRP server proof mismatch")
        }
        return sessionKey.clone()
    }

    override fun close() {
        Arrays.fill(sessionKey, 0)
        Arrays.fill(expectedServerProof, 0)
        Arrays.fill(clientProof, 0)
    }

    companion object {
        private const val N_BYTES = 384
        private val G = BigInteger.valueOf(5)
        private val N = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E08" +
                "8A67CC74020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B" +
                "302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9" +
                "A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE6" +
                "49286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8" +
                "FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D" +
                "670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C" +
                "180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF695581718" +
                "3995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D" +
                "04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7D" +
                "B3970F85A6E1E4C7ABF5AE8CDB0933D71E8C94E04A25619DCEE3D226" +
                "1AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200C" +
                "BBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFC" +
                "E0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
            16,
        )
        private val N_BYTES_ARRAY = pad(N)

        private fun pad(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            if (raw.size == N_BYTES) return raw
            val out = ByteArray(N_BYTES)
            if (raw.size > N_BYTES) {
                raw.copyInto(out, 0, raw.size - N_BYTES, raw.size)
            } else {
                raw.copyInto(out, N_BYTES - raw.size, 0, raw.size)
            }
            return out
        }

        private fun sha512(vararg parts: ByteArray): ByteArray = AirPlayCrypto.sha512(*parts)
    }
}
