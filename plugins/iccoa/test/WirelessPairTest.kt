package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.Signature
import java.security.interfaces.ECPublicKey

class WirelessPairTest {
    private fun offer(type:Int, ssid:String, channel:Int) = WirelessOffer(JSONObject()
        .put("type",type).put("ssid",ssid).put("psk","12345678").put("channel",channel))

    @Test fun distinguishesAutonomousGroupFromHotspot() {
        assertTrue(offer(1001,"DIRECT-ab-unit",11).direct)
        assertEquals(2462,offer(1001,"DIRECT-ab-unit",11).frequency)
        assertEquals(5180,offer(1001,"DIRECT-zz",36).frequency)
        assertEquals(5745,offer(1001,"DIRECT-zz",5745).frequency)
        assertFalse(offer(1002,"car",0).direct)
        assertThrows(IllegalArgumentException::class.java) { offer(1001,"car",1) }
        assertThrows(IllegalStateException::class.java) { offer(1003,"car",1) }
    }
    @Test fun quickProofIsBoundToStoredKeysAndFreshNonce() {
        val phone = IccoaAuth.newKeyPair()
        val car = IccoaAuth.newKeyPair()
        val pinned = IccoaAuth.publicBytes(car.public as ECPublicKey)
        val pair = WirelessPair.decode(WirelessPair(phone,pinned).encode())
        val auth = IccoaAuth(null,"test","test",pair.phone,pair.car)
        val fields = IccoaControl.Fields(auth.request())
        assertNull(fields.optionalBytes(2))
        assertNull(fields.optionalBytes(3))
        assertTrue(Signature.getInstance("SHA256withECDSA").run {
            initVerify(phone.public)
            update(fields.bytes(4)+fields.bytes(6))
            verify(fields.bytes(5))
        })
        val agreement = IccoaAuth.publicBytes(IccoaAuth.newKeyPair().public as ECPublicKey)
        val nonce = ByteArray(32) { it.toByte() }
        val proof = Signature.getInstance("SHA256withECDSA").run {
            initSign(car.private)
            update(agreement+fields.bytes(4)+nonce+fields.bytes(6))
            sign()
        }
        val response = ProtoWriter().bytes(4,agreement).bytes(5,proof).bytes(6,nonce).int32(7,0)
        auth.accept(response.toByteArray())
        assertArrayEquals(pinned,auth.verifiedCarIdentity)
        val next = IccoaAuth(null,"test","test",pair.phone,pair.car)
        assertThrows(IccoaHandshakeException::class.java) { next.accept(response.toByteArray()) }
        assertThrows(IccoaHandshakeException::class.java) {
            next.accept(response.bytes(2,ByteArray(64)).toByteArray())
        }
        assertNull(next.verifiedCarIdentity)
    }
}
