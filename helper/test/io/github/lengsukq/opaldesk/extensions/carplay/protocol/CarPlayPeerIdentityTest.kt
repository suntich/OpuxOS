package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import org.junit.Assert.*
import org.junit.Test

class CarPlayPeerIdentityTest {
    @Test fun combinedRecordRoundTripAndWipe() {
        val pin = ByteArray(32) { it.toByte() }
        val airPlay = ByteArray(65) { (it + 1).toByte() }
        val encoded = CarPlayPeerIdentity.encode(pin, airPlay)
        val decoded = CarPlayPeerIdentity.decode(encoded)
        assertArrayEquals(pin, decoded.pin)
        assertArrayEquals(airPlay, decoded.airPlay)
        assertArrayEquals(ByteArray(encoded.size), encoded)
    }
    @Test fun rejectTruncatedOrUnknownRecordAndWipe() {
        val truncated = ByteArray(100) { 1 }
        assertThrows(IllegalArgumentException::class.java) { CarPlayPeerIdentity.decode(truncated) }
        assertArrayEquals(ByteArray(100), truncated)
        val unknown = ByteArray(101) { 1 }
        assertThrows(IllegalArgumentException::class.java) { CarPlayPeerIdentity.decode(unknown) }
        assertArrayEquals(ByteArray(101), unknown)
    }
    @Test fun refuseInvalidPinOrAirPlayIdentity() {
        assertThrows(IllegalArgumentException::class.java) { CarPlayPeerIdentity.encode(ByteArray(31), ByteArray(65)) }
        assertThrows(IllegalArgumentException::class.java) { CarPlayPeerIdentity.encode(ByteArray(32), ByteArray(64)) }
    }
}
