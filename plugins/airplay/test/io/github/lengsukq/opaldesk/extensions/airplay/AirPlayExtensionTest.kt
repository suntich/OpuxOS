package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class AirPlayExtensionTest {
    @Test
    fun extensionMetadataAndSettingsContract() {
        val ext = AirPlayExtensionImpl()
        assertEquals(3, ext.apiVersion())
        val keys = ext.settings().options.map { it.id }.toSet()
        assertTrue(keys.containsAll(setOf("manual_host", "resolution", "fps", "bitrate", "pairing_mode", "audio")))
    }

    @Test
    fun parsesManualHostAndSetupStreams() {
        assertNull(AirPlayConnector.parseManualReceiver("   "))
        val defaultPort = AirPlayConnector.parseManualReceiver("192.168.1.99")
        assertNotNull(defaultPort)
        assertEquals("192.168.1.99", defaultPort!!.host)
        assertEquals(7000, defaultPort.port)

        val customPort = AirPlayConnector.parseManualReceiver("10.0.0.5:52244")
        assertEquals("10.0.0.5", customPort!!.host)
        assertEquals(52244, customPort.port)

        val setupBody = BinaryPlist.encode(
            mapOf(
                "streams" to listOf(
                    mapOf("type" to 110, "dataPort" to 7100),
                    mapOf("type" to 100, "dataPort" to 7200),
                ),
            ),
        )
        val parsed = AirPlayConnector.parseSetupStreams(setupBody)
        assertEquals(7100, parsed.videoPort)
        assertEquals(7200, parsed.audioPort)
    }

    @Test
    fun relayFrameRoundTrip() {
        val out = ByteArrayOutputStream()
        val payload = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
        AirPlayRelay.Frame(video = true, key = true, pts = 123_456L, data = payload).write(DataOutputStream(out))
        val decoded = AirPlayRelay.read(DataInputStream(ByteArrayInputStream(out.toByteArray())))
        assertTrue(decoded.video)
        assertTrue(decoded.key)
        assertEquals(123_456L, decoded.pts)
        assertArrayEquals(payload, decoded.data)
    }
}
