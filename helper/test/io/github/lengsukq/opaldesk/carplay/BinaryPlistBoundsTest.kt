package io.github.lengsukq.opaldesk.carplay

import com.mcarplay.app.airplay.BinaryPlist
import org.junit.Assert.assertThrows
import org.junit.Test

class BinaryPlistBoundsTest {
    @Test fun rejectsRecursiveObjectGraph() {
        val payload=BinaryPlist.encode(listOf("child"))
        // Upstream encoder puts the root array at byte 8; point its single child at the root object.
        val root=payload[payload.size-9].toInt() and 255
        payload[9]=root.toByte()
        assertThrows(IllegalArgumentException::class.java){BinaryPlist.parse(payload)}
    }
    @Test fun rejectsOverflowingTableOffset() {
        val payload=BinaryPlist.encode(mapOf("a" to 1L))
        payload[payload.size-8]=0x7f
        for(i in payload.size-7 until payload.size)payload[i]=0xff.toByte()
        assertThrows(IllegalArgumentException::class.java){BinaryPlist.parse(payload)}
    }
}
