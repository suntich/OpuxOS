package io.github.lengsukq.opalcast

import io.github.lengsukq.opalcast.net.OpalCastWireCodec
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64

class OpalCastWireContractTest {
    @Test fun sharedFrameBytesEncodeAndDecodeExactly() {
        val path = "shared/opalcast/test-vectors/frames.tsv"
        val file = File(path).takeIf { it.isFile } ?: File("..", path)
        val rows = file.readLines().filter { it.isNotEmpty() && !it.startsWith("#") }
        assertTrue(rows.isNotEmpty())
        val codec = OpalCastWireCodec()
        for (line in rows) {
            val v = line.split('\t')
            assertEquals(6, v.size)
            val type = v[1].toInt()
            val flags = v[2].toInt()
            val timestamp = v[3].toLong()
            val payload = if (v[4] == "-") byteArrayOf() else Base64.getDecoder().decode(v[4])
            val expected = Base64.getDecoder().decode(v[5])
            val out = ByteArrayOutputStream()
            codec.writeFrame(out, type, flags, timestamp, payload)
            assertArrayEquals(v[0], expected, out.toByteArray())
            val input = expected.inputStream()
            val frame = requireNotNull(codec.readFrame(input))
            assertEquals(type, frame.type)
            assertEquals(flags, frame.flags)
            assertEquals(timestamp, frame.timestampUs)
            assertEquals(payload.size, frame.length)
            assertArrayEquals(payload, frame.payload.copyOf(frame.length))
            assertNull(codec.readFrame(input))
            when (v[0]) {
                "PING" -> assertArrayEquals(payload, ByteArray(8).also {
                    OpalCastWireCodec.writePingId(it, 0x1122334455667788L)
                })
                "INPUT_KEY" -> assertArrayEquals(payload, OpalCastWireCodec.encodeKeyEvent(1, 66, 4096, 2))
                "INPUT_TEXT" -> assertArrayEquals(payload, OpalCastWireCodec.encodeTextEvent("中文", 4L, false))
                "SYSTEM_ACTION" -> assertArrayEquals(payload, OpalCastWireCodec.encodeSystemAction(7, 1))
            }
        }
    }

    @Test fun rejectPartialOrOversizedFramesAndPreserveUnknownFields() {
        val codec = OpalCastWireCodec()
        val out = ByteArrayOutputStream()
        codec.writeFrame(out, 255, 255, Long.MAX_VALUE, byteArrayOf(1))
        val bytes = out.toByteArray()
        for (n in 1 until bytes.size) {
            assertThrows(java.io.IOException::class.java) { codec.readFrame(bytes.copyOf(n).inputStream()) }
        }
        val frame = requireNotNull(codec.readFrame(bytes.inputStream()))
        assertEquals(255, frame.type)
        assertEquals(255, frame.flags)
        assertEquals(Long.MAX_VALUE, frame.timestampUs)
        java.nio.ByteBuffer.wrap(bytes).putInt(6, OpalCastWireCodec.MAX_PAYLOAD_LEN + 1)
        assertThrows(java.io.IOException::class.java) { codec.readFrame(bytes.inputStream()) }
    }
}
