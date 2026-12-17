package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryPlistTest {
    @Test
    fun roundTripsNestedAirPlayInfoPlist() {
        val original = linkedMapOf<String, Any?>(
            "name" to "Living Room Apple TV 中文",
            "model" to "AppleTV11,1",
            "features" to 0x1E_5A7FFFF7L,
            "audioLatencies" to listOf(
                mapOf("type" to 100, "audioType" to "default", "inputLatencyMicros" to 0),
            ),
            "displays" to listOf(
                mapOf(
                    "widthPixels" to 1920,
                    "heightPixels" to 1080,
                    "maxFPS" to 60,
                    "maxVideoBitRate" to 16_000_000,
                    "overscanned" to false,
                    "refreshRate" to 60.0,
                ),
            ),
            "pk" to byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
        )

        val encoded = BinaryPlist.encode(original)
        assertTrue(encoded.size > 40)
        @Suppress("UNCHECKED_CAST")
        val decoded = BinaryPlist.decode(encoded) as Map<String, Any?>
        assertEquals("Living Room Apple TV 中文", decoded["name"])
        assertEquals("AppleTV11,1", decoded["model"])
        assertEquals(0x1E_5A7FFFF7L, (decoded["features"] as Number).toLong())
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), decoded["pk"] as ByteArray)

        @Suppress("UNCHECKED_CAST")
        val displays = decoded["displays"] as List<Map<String, Any?>>
        assertEquals(1, displays.size)
        assertEquals(1920, (displays[0]["widthPixels"] as Number).toInt())
        assertEquals(1080, (displays[0]["heightPixels"] as Number).toInt())
        assertEquals(false, displays[0]["overscanned"])
        assertEquals(60.0, (displays[0]["refreshRate"] as Number).toDouble(), 1e-6)
    }
}
