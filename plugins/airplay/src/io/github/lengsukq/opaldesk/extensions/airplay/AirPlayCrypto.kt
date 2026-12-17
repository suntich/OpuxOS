package io.github.lengsukq.opaldesk.extensions.airplay

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.SICBlockCipher
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AirPlay / HAP cryptographic primitives: X25519, Ed25519, HKDF-SHA512, ChaCha20-Poly1305, AES-CTR, TLV8. */
internal object AirPlayCrypto {
    private val random = SecureRandom()
    const val MAX_TLV = 8192

    data class KeyPairBytes(val privateKey: ByteArray, val publicKey: ByteArray)

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    fun x25519Generate(): KeyPairBytes {
        val priv = X25519PrivateKeyParameters(random)
        return KeyPairBytes(priv.encoded, priv.generatePublicKey().encoded)
    }

    fun x25519Shared(privateKey: ByteArray, remotePublicKey: ByteArray): ByteArray {
        if (privateKey.size != 32 || remotePublicKey.size != 32) {
            throw GeneralSecurityException("Invalid X25519 key size")
        }
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(privateKey, 0))
        val secret = ByteArray(32)
        agreement.calculateAgreement(X25519PublicKeyParameters(remotePublicKey, 0), secret, 0)
        var nonZero = 0
        for (b in secret) nonZero = nonZero or (b.toInt() and 0xFF)
        if (nonZero == 0) {
            Arrays.fill(secret, 0)
            throw GeneralSecurityException("Low-order X25519 shared secret")
        }
        return secret
    }

    fun ed25519PublicFromSeed(seed: ByteArray): ByteArray {
        if (seed.size != 32) throw GeneralSecurityException("Ed25519 seed must be 32 bytes")
        return Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    }

    fun ed25519Sign(seed: ByteArray, message: ByteArray): ByteArray {
        if (seed.size != 32) throw GeneralSecurityException("Ed25519 seed must be 32 bytes")
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(seed, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun ed25519Verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
        verifier.update(message, 0, message.size)
        return verifier.verifySignature(signature)
    }

    fun sha512(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-512")
        for (part in parts) md.update(part)
        return md.digest()
    }

    fun hkdfSha512(secret: ByteArray, salt: String, info: String, length: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(ascii(salt), "HmacSHA512"))
        val prk = mac.doFinal(secret)
        try {
            mac.init(SecretKeySpec(prk, "HmacSHA512"))
            mac.update(ascii(info))
            mac.update(1.toByte())
            return mac.doFinal().copyOf(length)
        } finally {
            Arrays.fill(prk, 0)
        }
    }

    fun chachaSeal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    fun chachaOpen(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    fun labelNonce(label: String): ByteArray {
        val raw = ascii(label)
        require(raw.size == 8) { "Nonce label must be 8 ASCII bytes" }
        return concat(ByteArray(4), raw)
    }

    fun nonce64(counter: Long): ByteArray {
        val nonce = ByteArray(12)
        for (i in 0 until 8) {
            nonce[4 + i] = ((counter ushr (i * 8)) and 0xFFL).toByte()
        }
        return nonce
    }

    fun chachaStreamKey(sharedSecret: ByteArray, connectionId: Long): ByteArray =
        hkdfSha512(sharedSecret, "DataStream-Salt$connectionId", "DataStream-Output-Encryption-Key")

    fun aesStreamKeys(sessionKey: ByteArray, connectionId: Long): Pair<ByteArray, ByteArray> {
        val connBytes = ascii(connectionId.toString())
        val key = sha512(ascii("AirPlayStreamKey"), connBytes, sessionKey).copyOfRange(0, 16)
        val iv = sha512(ascii("AirPlayStreamIV"), connBytes, sessionKey).copyOfRange(0, 16)
        return key to iv
    }

    /** HappyCast / legacy AirPlay video key derivation from base key and stream timestamp/ID. */
    fun deriveHappyCastVideoKey(baseKey: ByteArray, streamIdOrTimestamp: Long): ByteArray {
        val tsBytes = ascii(streamIdOrTimestamp.toString())
        return sha512(ascii("AirPlayStreamKey"), tsBytes, baseKey).copyOfRange(0, 16)
    }

    /** Continuous AES-128-CTR stream cipher preserving keystream state across video frames. */
    class Aes128CtrStream(key: ByteArray, iv: ByteArray) {
        private val cipher = SICBlockCipher.newInstance(AESEngine.newInstance()).apply {
            init(true, ParametersWithIV(KeyParameter(key.copyOf(16)), iv.copyOf(16)))
        }
        private val keystream = ByteArray(16)
        private val zero = ByteArray(16)
        private var pos = 16

        fun applyKeystream(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size) {
            var i = offset
            val end = offset + length
            while (i < end) {
                if (pos == 16) {
                    cipher.processBlock(zero, 0, keystream, 0)
                    pos = 0
                }
                buffer[i] = (buffer[i].toInt() xor keystream[pos].toInt()).toByte()
                i++
                pos++
            }
        }
    }

    fun ascii(text: String): ByteArray = text.toByteArray(StandardCharsets.US_ASCII)

    fun concat(vararg parts: ByteArray): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (part in parts) {
            part.copyInto(out, pos)
            pos += part.size
        }
        return out
    }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun fromHex(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Odd hex length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun encodeTlv(fields: Map<Int, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val ordered = fields.entries.sortedBy { if (it.key == 6) -1 else it.key }
        for ((type, value) in ordered) {
            if (type !in 0..254 || value.size > MAX_TLV) throw IOException("Invalid TLV field $type")
            var offset = 0
            do {
                val n = minOf(255, value.size - offset)
                out.write(type)
                out.write(n)
                out.write(value, offset, n)
                offset += n
            } while (offset < value.size)
            if (out.size() > MAX_TLV) throw IOException("TLV message exceeds limit")
        }
        return out.toByteArray()
    }

    fun decodeTlv(bytes: ByteArray): Map<Int, ByteArray> {
        if (bytes.size > MAX_TLV) throw IOException("TLV message exceeds limit")
        val fields = LinkedHashMap<Int, ByteArray>()
        var previousType = -1
        var previousLen = 0
        var i = 0
        while (i < bytes.size) {
            if (bytes.size - i < 2) throw IOException("Truncated TLV header")
            val type = bytes[i++].toInt() and 0xFF
            val len = bytes[i++].toInt() and 0xFF
            if (type == 255 || len > bytes.size - i) throw IOException("Invalid TLV entry")
            val chunk = bytes.copyOfRange(i, i + len)
            i += len
            val existing = fields[type]
            if (existing != null) {
                if (previousType != type || previousLen != 255 || len == 0) {
                    throw IOException("Duplicate non-fragmented TLV field $type")
                }
                fields[type] = concat(existing, chunk)
            } else {
                fields[type] = chunk
            }
            previousType = type
            previousLen = len
        }
        return fields
    }
}
