package com.mcarplay.app.iap2

import java.io.IOException
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.cert.CertificateFactory
import java.io.ByteArrayInputStream
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey

/** Host-supplied accessory trust policy. No unauthenticated success fallback. */
interface AccessoryAuthenticator {
    fun validateCertificate(certificate: ByteArray): VerifiedAccessory
    fun interface VerifiedAccessory {
        fun verifyChallenge(challenge: ByteArray, signature: ByteArray): Boolean
    }
}

class AccessoryIdentityException(val reason: String) : IOException(reason)

/** Explicit first-use approval for an already selected, securely bonded peer. This is
 * pinning, NOT manufacturer-chain validation. No proof or approval means no session. */
class AutoAccessoryAuthenticator(
    private val configuredPin: ByteArray?,
    private val rememberedPin: ByteArray?,
    private val algorithm: String = "auto",
    private val approveFirstUse: (ByteArray) -> Boolean,
    private val onVerified: (ByteArray) -> Unit,
) : AccessoryAuthenticator {
    init {
        require(configuredPin == null || configuredPin.size == 32)
        require(rememberedPin == null || rememberedPin.size == 32)
        require(algorithm in setOf("auto", "SHA256withRSA", "SHA256withECDSA", "SHA384withECDSA"))
    }
    override fun validateCertificate(certificate: ByteArray): AccessoryAuthenticator.VerifiedAccessory {
        if (certificate.isEmpty() || certificate.size > 32768) throw IOException("invalid accessory certificate")
        val stream = ByteArrayInputStream(certificate)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(stream) as X509Certificate
        if (stream.available() != 0) throw IOException("invalid accessory certificate encoding")
        cert.checkValidity()
        val usage = cert.keyUsage
        if (usage != null && (usage.isEmpty() || !usage[0])) throw IOException("certificate does not authorize signatures")
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        if (rememberedPin != null && !MessageDigest.isEqual(rememberedPin, fingerprint)) throw AccessoryIdentityException("certificate_changed")
        if (configuredPin != null && !MessageDigest.isEqual(configuredPin, fingerprint)) throw AccessoryIdentityException("certificate_mismatch")
        val supported = when (val key = cert.publicKey) {
            is RSAPublicKey -> if (key.modulus.bitLength() >= 2048) listOf("SHA256withRSA") else emptyList()
            is ECPublicKey -> if (key.params.order.bitLength() >= 256) listOf("SHA256withECDSA", "SHA384withECDSA") else emptyList()
            else -> emptyList()
        }
        val algorithms = if (algorithm == "auto") supported else supported.filter { it == algorithm }
        if (algorithms.isEmpty()) throw AccessoryIdentityException("certificate_algorithm")
        return AccessoryAuthenticator.VerifiedAccessory { challenge, proof ->
            val valid = challenge.isNotEmpty() && proof.isNotEmpty() && proof.size <= 1024 && algorithms.any { name ->
                try { Signature.getInstance(name).run { initVerify(cert.publicKey); update(challenge); verify(proof) } }
                catch (_: java.security.GeneralSecurityException) { false }
            }
            if (!valid) false
            else if (configuredPin == null && rememberedPin == null && !approveFirstUse(fingerprint.copyOf())) false
            else { onVerified(fingerprint.copyOf()); true }
        }
    }
}

/** A provisioned certificate pin and signature profile, for authorized laboratory integration.
 * The pin and algorithm must come from an authenticated out-of-band source. No trust-on-first-use.
 * Does not claim to implement every MFi certificate or legacy challenge format.
 */
class PinnedAccessoryAuthenticator(pin: ByteArray, private val algorithm: String) : AccessoryAuthenticator {
    private val fingerprint = pin.copyOf()
    init {
        require(fingerprint.size == 32)
        require(algorithm in setOf("SHA256withRSA", "SHA256withECDSA", "SHA384withECDSA"))
    }
    override fun validateCertificate(certificate: ByteArray): AccessoryAuthenticator.VerifiedAccessory {
        if (certificate.isEmpty() || certificate.size > 32768) throw IOException("invalid accessory certificate")
        val stream = ByteArrayInputStream(certificate)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(stream) as X509Certificate
        if (stream.available() != 0 || !MessageDigest.isEqual(fingerprint, MessageDigest.getInstance("SHA-256").digest(cert.encoded)))
            throw IOException("accessory certificate pin mismatch")
        cert.checkValidity()
        val usage = cert.keyUsage
        if (usage != null && (usage.isEmpty() || !usage[0])) throw IOException("certificate does not authorize signatures")
        return AccessoryAuthenticator.VerifiedAccessory { challenge, proof ->
            if (challenge.isEmpty() || proof.isEmpty() || proof.size > 1024) false
            else try {
                Signature.getInstance(algorithm).run { initVerify(cert.publicKey); update(challenge); verify(proof) }
            } catch (_: java.security.GeneralSecurityException) { false }
        }
    }
}

internal fun verifiedParameter(frame: Iap2Csm.Frame): ByteArray {
    val parameters = Iap2Csm.parseParams(frame.body)
    if (parameters.size != 1 || parameters[0].id != 0 || parameters[0].value.isEmpty() ||
        parameters[0].value.size + 4 != frame.body.size) throw IOException("invalid authentication payload")
    return parameters[0].value
}
