package io.github.lengsukq.opaldesk.carplay

import com.mcarplay.app.iap2.AutoAccessoryAuthenticator
import java.io.IOException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class AutoAccessoryAuthenticatorTest {
    // Synthetic self-signed fixture, never a manufacturer credential or production trust anchor.
    private val certificate = Base64.getDecoder().decode("MIIBZTCCAQqgAwIBAgIUMhlDNIERcOewUvkmcsjxPYAnDeUwCgYIKoZIzj0EAwIwJzElMCMGA1UEAwwcT3BhbERlc2sgc3ludGhldGljIHRlc3Qgb25seTAgFw0yMDAxMDEwMDAwMDBaGA8yMTAwMDEwMTAwMDAwMFowJzElMCMGA1UEAwwcT3BhbERlc2sgc3ludGhldGljIHRlc3Qgb25seTBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABJAARz+4JjfYIXc2LgQMcVmpwHp8CI/LlPs5fMSUlNJFQ2RXgCl8uU9twa6GAmvOExwn3KMYG5myMxkhFg4odEmjEjAQMA4GA1UdDwEB/wQEAwIHgDAKBggqhkjOPQQDAgNJADBGAiEArVaRl45tQYQbshathiPI+d4i89hPH3RNnrkYkkL02fkCIQDeUo8U6Hgrqe+ZQo37WGIGgebLnVKpsaf0ttoehwahQQ==")
    private val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode("MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgJugm3H2Im4nMI/+5k8C4C+3IfOry5dP5JvyyTCVdDDyhRANCAASQAEc/uCY32CF3Ni4EDHFZqcB6fAiPy5T7OXzElJTSRUNkV4ApfLlPbcGuhgJrzhMcJ9yjGBuZsjMZIRYOKHRJ")))
    private val pin = MessageDigest.getInstance("SHA-256").digest(certificate)
    private val challenge = ByteArray(32) { it.toByte() }
    private fun sign(data:ByteArray, algorithm:String = "SHA256withECDSA") = Signature.getInstance(algorithm).run {
        initSign(key); update(data); sign()
    }

    @Test fun automaticProfileRequiresProofBeforeApproval() {
        var approvals = 0
        var verified:ByteArray? = null
        val auth = AutoAccessoryAuthenticator(null,null,approveFirstUse={ assertArrayEquals(pin,it); approvals++; true },onVerified={ verified=it })
        val peer = auth.validateCertificate(certificate)
        assertEquals(0,approvals)
        assertFalse(peer.verifyChallenge(challenge,sign(challenge + byteArrayOf(1))))
        assertEquals(0,approvals)
        assertNull(verified)
        assertTrue(peer.verifyChallenge(challenge,sign(challenge,"SHA384withECDSA")))
        assertEquals(1,approvals)
        assertArrayEquals(pin,verified)
    }

    @Test fun firstUseRejectionDoesNotVerifyOrRemember() {
        val peer = AutoAccessoryAuthenticator(null,null,approveFirstUse={ false },onVerified={ fail("must not remember") }).validateCertificate(certificate)
        assertFalse(peer.verifyChallenge(challenge,sign(challenge)))
    }

    @Test fun rememberedAndManualPinsNeverPromptAndStillVerifyChallenge() {
        for ((manual,remembered) in listOf(pin to null,null to pin,pin to pin)) {
            val peer = AutoAccessoryAuthenticator(manual,remembered,approveFirstUse={ fail("unexpected approval"); false },onVerified={ assertArrayEquals(pin,it) }).validateCertificate(certificate)
            assertFalse(peer.verifyChallenge(challenge,sign(challenge + byteArrayOf(1))))
            assertTrue(peer.verifyChallenge(challenge,sign(challenge)))
        }
    }

    @Test fun changedCertificateAndWrongManualPinFailClosed() {
        for ((manual,remembered) in listOf(ByteArray(32) to null,null to ByteArray(32),pin to ByteArray(32))) {
            val auth = AutoAccessoryAuthenticator(manual,remembered,approveFirstUse={ fail("must reject"); false },onVerified={ fail("must reject") })
            assertThrows(IOException::class.java) { auth.validateCertificate(certificate) }
        }
    }

    @Test fun malformedCertificateAndUnsupportedProfileAreRejected() {
        val auth = AutoAccessoryAuthenticator(null,null,"SHA256withRSA",{ fail("must reject"); false },{ fail("must reject") })
        assertThrows(IOException::class.java) { auth.validateCertificate(certificate) }
        assertThrows(IOException::class.java) { auth.validateCertificate(certificate + byteArrayOf(1)) }
    }
}
