package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CarlinkOfferReaderTest {
    private fun offer() = JSONObject()
        .put("type", 1002).put("ssid", "车}机").put("psk", "abc}xy\\\"z")
        .put("extra", JSONObject().put("flag", "value")).toString().encodeToByteArray()

    @Test fun everySplitIncludingQuotedBracesUtf8EscapesAndNestedObjects() {
        val bytes = offer()
        for (split in 1 until bytes.size) {
            val reader = CarlinkOfferReader()
            assertNull("split $split", reader.append(bytes.copyOfRange(0, split)))
            val result = requireNotNull(reader.append(bytes.copyOfRange(split, bytes.size)))
            assertEquals("车}机", result.ssid)
            assertEquals("abc}xy\\\"z", result.passphrase)
            assertFalse(result.direct)
        }
    }

    @Test fun acceptsSingleByteFragmentsAndTransportPadding() {
        val reader = CarlinkOfferReader()
        val data = offer()
        data.dropLast(1).forEach { assertNull(reader.append(byteArrayOf(it))) }
        assertNotNull(reader.append(byteArrayOf(data.last(), 10, 0, 0)))
        assertNotNull(reader.append(data))
    }

    @Test fun rejectsBadFramingGarbageAndOverflowWithoutJoining() {
        for (bad in listOf(offer() + offer(), byteArrayOf(1) + offer(), "[]".encodeToByteArray(),
            "{".encodeToByteArray() + ByteArray(4096))) {
            assertThrows(IllegalArgumentException::class.java) { CarlinkOfferReader().append(bad) }
        }
        val reader = CarlinkOfferReader()
        assertNull(reader.append(byteArrayOf(123, 34)))
        reader.clear()
        assertNotNull(reader.append(offer()))
    }

    @Test fun preservesUnicastPinsAndDoesNotGuessMalformedAddresses() {
        for (value in listOf("0203040506AB", "02-03-04-05-06-AB", " 02:03:04:05:06:ab ")) {
            assertEquals("02:03:04:05:06:ab", carlinkPeerAddress(value))
        }
        for (placeholder in listOf(null, "", "00:00:00:00:00:00", "020000000000", "FF:FF:FF:FF:FF:FF")) {
            assertEquals("", carlinkPeerAddress(placeholder))
        }
        for (bad in listOf("aa:bb", "03:11:11:11:11:11", "0A-11:11:11:11:11", "not a MAC")) {
            assertThrows(RuntimeException::class.java) { carlinkPeerAddress(bad) }
        }
    }
}
