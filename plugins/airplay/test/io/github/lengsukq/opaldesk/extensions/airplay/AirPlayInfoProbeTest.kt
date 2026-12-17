package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayInfoProbeTest {
    @Test
    fun savedTargetsRespectReceiverCapabilitiesAndEncoderBounds() {
        val display = ReceiverDisplay(1280, 720, 30, 6_000_000)
        val settings = mapOf("resolution" to "1440p", "fps" to "60", "bitrate" to "16")
        assertEquals(AirPlayVideoProfile(1280, 720, 30, 6_000_000), AirPlayVideoProfile.resolve(display, settings))
        val huge = ReceiverDisplay(Int.MAX_VALUE, Int.MAX_VALUE, 185, 0)
        val bounded = AirPlayVideoProfile.resolve(huge, emptyMap())
        assertEquals(4096, bounded.width)
        assertEquals(4096, bounded.height)
        assertEquals(60, bounded.fps)
    }

    @Test
    fun relayRespectsManualAndReceiverBitratesBelowHostDefault() {
        fun read(rate: Int, setting: String): Int {
            val bytes = java.nio.ByteBuffer.allocate(4).putInt(rate).array()
            return AirPlayRelay.readBitrate(java.io.DataInputStream(bytes.inputStream()), mapOf("bitrate" to setting))
        }
        assertEquals(4000, read(6000, "4"))
        assertEquals(6000, read(6000, "16"))
        assertTrue(runCatching { read(Int.MAX_VALUE, "16") }.isFailure)
    }

    @Test
    fun unescapesDnsOctalAndParses64BitFeatures() {
        assertEquals("Living Room TV", AirPlayDiscovery.unescapeDnsLabel("Living\\032Room\\032TV"))
        assertEquals(0x1E_5A7FFFF7L, AirPlayDiscovery.parseFeaturesBitmask("0x5A7FFFF7,0x1E"))
        assertEquals("Apple TV", AirPlayDiscovery.cleanServiceName(AirPlayDiscovery.TYPE_RAOP, "AABBCCDDEEFF@Apple TV"))
    }

    @Test
    fun mergesRaopAndAirPlayServicesForSameHost() {
        val raop = AirPlayDiscovery.mergeDiscoveredService(
            existing = null,
            serviceType = AirPlayDiscovery.TYPE_RAOP,
            rawName = "112233445566@Bedroom TV",
            host = "192.168.1.50",
            port = 52244,
            txt = mapOf("am" to "HappyCast", "ft" to "0x5A7FFFF7,0x1E"),
        )!!
        val merged = AirPlayDiscovery.mergeDiscoveredService(
            existing = raop,
            serviceType = AirPlayDiscovery.TYPE_AIRPLAY,
            rawName = "Bedroom TV",
            host = "192.168.1.50",
            port = 7000,
            txt = mapOf("deviceid" to "11:22:33:44:55:66", "model" to "AppleTV6,2"),
        )!!
        assertEquals("11:22:33:44:55:66", merged.id)
        assertEquals(7000, merged.port)
        assertEquals(52244, merged.raopPort)
        assertEquals("AppleTV6,2", merged.model)
        assertTrue(merged.supportsScreenMirroring())
    }

    @Test
    fun candidatePortsRespectLegacyHappyCastPriority() {
        val standard = AirPlayReceiver("id1", "ATV", "192.168.1.10", port = 7000, raopPort = 49152, isLegacyHappyCastEndpoint = false)
        assertEquals(listOf(7000, 49152, 52244, 52245, 52246), AirPlayInfoProbe.candidatePorts(standard))

        val legacy = AirPlayReceiver("id2", "Lebo", "192.168.1.20", port = 7100, raopPort = 52244, isLegacyHappyCastEndpoint = true)
        assertEquals(listOf(52244, 7100, 7000, 52245, 52246), AirPlayInfoProbe.candidatePorts(legacy))
    }

    @Test
    fun parsesDisplayCapabilitiesAndComputesAdaptiveProfile() {
        val plist = BinaryPlist.encode(
            mapOf(
                "name" to "Studio Display",
                "model" to "Mac14,2",
                "features" to 0x1E_5A7FFFF7L,
                "displays" to listOf(
                    mapOf("widthPixels" to 2560, "heightPixels" to 1440, "maxFPS" to 60, "maxVideoBitRate" to 18000),
                ),
            ),
        )
        val fallback = AirPlayReceiver("id", "Fallback", "192.168.1.30", 7000)
        val probed = AirPlayInfoProbe.parseInfoPlist(plist, 7000, fallback)
        assertEquals(2560, probed.display?.width)
        assertEquals(1440, probed.display?.height)
        assertEquals(18_000_000, probed.display?.maxBitrateBps)

        val autoProfile = AirPlayVideoProfile.resolve(probed.display, emptyMap())
        assertEquals(2560, autoProfile.width)
        assertEquals(1440, autoProfile.height)
        assertEquals(60, autoProfile.fps)
        assertEquals(18_000_000, autoProfile.bitrateBps)

        val overridden = AirPlayVideoProfile.resolve(
            probed.display,
            mapOf("resolution" to "720p", "fps" to "30", "bitrate" to "8"),
        )
        assertEquals(1280, overridden.width)
        assertEquals(720, overridden.height)
        assertEquals(30, overridden.fps)
        assertEquals(8_000_000, overridden.bitrateBps)
    }
}
