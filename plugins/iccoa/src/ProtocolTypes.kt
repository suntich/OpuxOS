package io.github.lengsukq.opaldesk.extensions.iccoa

import java.io.ByteArrayOutputStream

internal data class CarTouch(val action:Int,val x:Int,val y:Int,val x2:Int,val y2:Int,val index:Int)

/** Align codec clocks (elapsed realtime and surface timestamps) while preserving sample intervals. */
internal class TrackClock {
    private var offset: Long? = null
    @Synchronized fun reset() { offset = null }
    @Synchronized fun map(pts: Long, now: Long = System.nanoTime() / 1000): Long {
        val delta = offset ?: (now - pts).also { offset = it }
        return pts + delta
    }
}

internal class ProtoWriter {
    private val data = ByteArrayOutputStream()
    private fun varint(value: Long) {
        var bits = value
        while (bits and 127L.inv() != 0L) {
            data.write(bits.toInt() or 128)
            bits = bits ushr 7
        }
        data.write(bits.toInt())
    }
    fun int64(field:Int, value:Long) = apply { varint(field * 8L); varint(value) }
    fun int32(field:Int, value:Int) = int64(field, value.toLong())
    fun enum(field:Int, value:Int) = int32(field, value)
    fun bool(field:Int, value:Boolean) = int32(field, if (value) 1 else 0)
    fun string(field:Int, value:String) = bytes(field, value.toByteArray())
    fun bytes(field:Int, value:ByteArray) = apply {
        varint(field * 8L + 2)
        varint(value.size.toLong())
        data.write(value)
    }
    fun toByteArray() = data.toByteArray()
}
