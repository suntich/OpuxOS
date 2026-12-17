package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/** Complete Apple Binary Plist (bplist00) encoder and decoder for AirPlay /info and RTSP bodies. */
internal object BinaryPlist {
    private val MAGIC = "bplist00".toByteArray(StandardCharsets.US_ASCII)
    private const val MAX_DEPTH = 32
    private const val MAX_OBJECTS = 16384

    fun decode(bytes: ByteArray): Any? = parse(bytes)

    fun parse(bytes: ByteArray): Any? {
        if (bytes.size < 40) throw IOException("Binary plist too short")
        for (i in MAGIC.indices) {
            if (bytes[i] != MAGIC[i]) throw IOException("Invalid bplist00 magic")
        }
        val trailer = ByteBuffer.wrap(bytes, bytes.size - 32, 32).order(ByteOrder.BIG_ENDIAN)
        trailer.position(trailer.position() + 6)
        val offsetIntSize = trailer.get().toInt() and 0xFF
        val objectRefSize = trailer.get().toInt() and 0xFF
        val numObjects = trailer.long
        val topObject = trailer.long
        val offsetTableOffset = trailer.long
        if (offsetIntSize !in setOf(1, 2, 4, 8) || objectRefSize !in setOf(1, 2, 4, 8)) {
            throw IOException("Unsupported bplist integer size")
        }
        if (numObjects <= 0 || numObjects > MAX_OBJECTS || topObject !in 0 until numObjects) {
            throw IOException("Invalid bplist object count")
        }
        val tableBytes = numObjects * offsetIntSize
        if (offsetTableOffset < 8 || offsetTableOffset + tableBytes > bytes.size - 32) {
            throw IOException("Invalid bplist offset table")
        }
        val offsets = LongArray(numObjects.toInt()) { idx ->
            readUInt(bytes, (offsetTableOffset + idx.toLong() * offsetIntSize).toInt(), offsetIntSize)
        }
        return readObject(bytes, offsets, objectRefSize, topObject.toInt(), 0)
    }

    private fun readObject(
        bytes: ByteArray,
        offsets: LongArray,
        refSize: Int,
        index: Int,
        depth: Int,
    ): Any? {
        if (depth > MAX_DEPTH) throw IOException("bplist nesting too deep")
        if (index !in offsets.indices) throw IOException("bplist object ref out of range")
        val offset = offsets[index].toInt()
        if (offset !in 8 until bytes.size - 32) throw IOException("bplist object offset out of range")
        val marker = bytes[offset].toInt() and 0xFF
        val type = marker ushr 4
        val info = marker and 0x0F
        return when (type) {
            0x0 -> when (info) {
                0x0 -> null
                0x8 -> false
                0x9 -> true
                else -> null
            }
            0x1 -> {
                val byteCount = 1 shl info
                if (byteCount !in setOf(1, 2, 4, 8) || offset + 1 + byteCount > bytes.size - 32) {
                    throw IOException("Invalid bplist integer")
                }
                val raw = readUInt(bytes, offset + 1, byteCount)
                if (byteCount == 8) raw else raw
            }
            0x2 -> {
                val byteCount = 1 shl info
                if (offset + 1 + byteCount > bytes.size - 32) throw IOException("Invalid bplist real")
                when (byteCount) {
                    4 -> java.lang.Float.intBitsToFloat(readUInt(bytes, offset + 1, 4).toInt()).toDouble()
                    8 -> java.lang.Double.longBitsToDouble(readUInt(bytes, offset + 1, 8))
                    else -> throw IOException("Unsupported bplist real size $byteCount")
                }
            }
            0x3 -> {
                if (offset + 9 > bytes.size - 32) throw IOException("Invalid bplist date")
                java.lang.Double.longBitsToDouble(readUInt(bytes, offset + 1, 8))
            }
            0x4 -> {
                val (len, dataPos) = readLength(bytes, info, offset + 1)
                if (dataPos + len > bytes.size - 32) throw IOException("Truncated bplist data")
                bytes.copyOfRange(dataPos, dataPos + len)
            }
            0x5 -> {
                val (len, dataPos) = readLength(bytes, info, offset + 1)
                if (dataPos + len > bytes.size - 32) throw IOException("Truncated bplist ascii")
                String(bytes, dataPos, len, StandardCharsets.US_ASCII)
            }
            0x6 -> {
                val (chars, dataPos) = readLength(bytes, info, offset + 1)
                val byteLen = chars * 2
                if (dataPos + byteLen > bytes.size - 32) throw IOException("Truncated bplist utf16")
                String(bytes, dataPos, byteLen, StandardCharsets.UTF_16BE)
            }
            0x8 -> {
                val byteCount = info + 1
                if (byteCount > 8 || offset + 1 + byteCount > bytes.size - 32) throw IOException("Invalid bplist UID")
                readUInt(bytes, offset + 1, byteCount)
            }
            0xA -> {
                val (count, dataPos) = readLength(bytes, info, offset + 1)
                if (dataPos + count * refSize > bytes.size - 32) throw IOException("Truncated bplist array")
                List(count) { i ->
                    val ref = readUInt(bytes, dataPos + i * refSize, refSize).toInt()
                    readObject(bytes, offsets, refSize, ref, depth + 1)
                }
            }
            0xD -> {
                val (count, dataPos) = readLength(bytes, info, offset + 1)
                val keyBase = dataPos
                val valBase = dataPos + count * refSize
                if (valBase + count * refSize > bytes.size - 32) throw IOException("Truncated bplist dict")
                val result = LinkedHashMap<Any?, Any?>(count)
                for (i in 0 until count) {
                    val keyRef = readUInt(bytes, keyBase + i * refSize, refSize).toInt()
                    val valRef = readUInt(bytes, valBase + i * refSize, refSize).toInt()
                    val key = readObject(bytes, offsets, refSize, keyRef, depth + 1)
                    val value = readObject(bytes, offsets, refSize, valRef, depth + 1)
                    result[key] = value
                }
                result
            }
            else -> throw IOException("Unsupported bplist marker 0x${marker.toString(16)}")
        }
    }

    private fun readLength(bytes: ByteArray, info: Int, pos: Int): Pair<Int, Int> {
        if (info < 0x0F) return info to pos
        if (pos >= bytes.size - 32) throw IOException("Truncated bplist length")
        val intMarker = bytes[pos].toInt() and 0xFF
        if ((intMarker ushr 4) != 0x1) throw IOException("Expected bplist length int")
        val byteCount = 1 shl (intMarker and 0x0F)
        if (byteCount !in setOf(1, 2, 4, 8) || pos + 1 + byteCount > bytes.size - 32) {
            throw IOException("Invalid bplist length int")
        }
        val len = readUInt(bytes, pos + 1, byteCount)
        if (len < 0 || len > 8 * 1024 * 1024) throw IOException("bplist length out of bounds")
        return len.toInt() to (pos + 1 + byteCount)
    }

    private fun readUInt(bytes: ByteArray, offset: Int, count: Int): Long {
        var acc = 0L
        for (i in 0 until count) {
            acc = (acc shl 8) or (bytes[offset + i].toLong() and 0xFFL)
        }
        return acc
    }

    fun encode(root: Any?): ByteArray {
        val objects = ArrayList<Any?>()
        val refMap = HashMap<Any, Int>()

        // Build flat list and child reference arrays deterministically.
        val childRefs = HashMap<Int, IntArray>()
        fun collect(node: Any?): Int {
            val normalized = when (node) {
                is Int -> node.toLong()
                is Short -> node.toLong()
                is Byte -> node.toLong()
                is Float -> node.toDouble()
                else -> node
            }
            if (normalized is String || normalized is Long || normalized is Boolean || normalized is Double) {
                refMap[normalized]?.let { return it }
            }
            val index = objects.size
            objects.add(normalized)
            if (normalized is String || normalized is Long || normalized is Boolean || normalized is Double) {
                refMap[normalized] = index
            }
            when (normalized) {
                is List<*> -> {
                    val refs = IntArray(normalized.size)
                    for (i in normalized.indices) refs[i] = collect(normalized[i])
                    childRefs[index] = refs
                }
                is Map<*, *> -> {
                    val entries = normalized.entries.toList()
                    val refs = IntArray(entries.size * 2)
                    for (i in entries.indices) refs[i] = collect(entries[i].key)
                    for (i in entries.indices) refs[entries.size + i] = collect(entries[i].value)
                    childRefs[index] = refs
                }
            }
            return index
        }
        val topIndex = collect(root)
        val refSize = when {
            objects.size < 256 -> 1
            objects.size < 65536 -> 2
            else -> 4
        }

        val out = ByteArrayOutputStream(256)
        out.write(MAGIC)
        val offsets = IntArray(objects.size)
        for (i in objects.indices) {
            offsets[i] = out.size()
            writeObject(out, objects[i], childRefs[i], refSize)
        }
        val offsetTableOffset = out.size()
        val offsetSize = when {
            offsetTableOffset < 256 -> 1
            offsetTableOffset < 65536 -> 2
            else -> 4
        }
        for (off in offsets) writeUInt(out, off.toLong(), offsetSize)

        val trailer = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        trailer.put(ByteArray(6))
        trailer.put(offsetSize.toByte())
        trailer.put(refSize.toByte())
        trailer.putLong(objects.size.toLong())
        trailer.putLong(topIndex.toLong())
        trailer.putLong(offsetTableOffset.toLong())
        out.write(trailer.array())
        return out.toByteArray()
    }

    private fun writeObject(out: ByteArrayOutputStream, value: Any?, refs: IntArray?, refSize: Int) {
        when (value) {
            null -> out.write(0x00)
            false -> out.write(0x08)
            true -> out.write(0x09)
            is Long -> writeInt(out, value)
            is Double -> {
                out.write(0x23)
                writeUInt(out, java.lang.Double.doubleToRawLongBits(value), 8)
            }
            is ByteArray -> {
                writeHeader(out, 0x4, value.size)
                out.write(value)
            }
            is String -> {
                val ascii = value.all { it.code in 0..127 }
                if (ascii) {
                    val bytes = value.toByteArray(StandardCharsets.US_ASCII)
                    writeHeader(out, 0x5, bytes.size)
                    out.write(bytes)
                } else {
                    val bytes = value.toByteArray(StandardCharsets.UTF_16BE)
                    writeHeader(out, 0x6, value.length)
                    out.write(bytes)
                }
            }
            is List<*> -> {
                val arrayRefs = refs ?: IntArray(0)
                writeHeader(out, 0xA, arrayRefs.size)
                for (ref in arrayRefs) writeUInt(out, ref.toLong(), refSize)
            }
            is Map<*, *> -> {
                val dictRefs = refs ?: IntArray(0)
                writeHeader(out, 0xD, dictRefs.size / 2)
                for (ref in dictRefs) writeUInt(out, ref.toLong(), refSize)
            }
            else -> throw IOException("Unsupported bplist value: ${value.javaClass.name}")
        }
    }

    private fun writeHeader(out: ByteArrayOutputStream, typeNibble: Int, count: Int) {
        if (count < 15) {
            out.write((typeNibble shl 4) or count)
        } else {
            out.write((typeNibble shl 4) or 0x0F)
            writeInt(out, count.toLong())
        }
    }

    private fun writeInt(out: ByteArrayOutputStream, value: Long) {
        when {
            value in 0..0xFF -> {
                out.write(0x10)
                out.write(value.toInt())
            }
            value in 0..0xFFFF -> {
                out.write(0x11)
                writeUInt(out, value, 2)
            }
            value in 0..0xFFFFFFFFL -> {
                out.write(0x12)
                writeUInt(out, value, 4)
            }
            else -> {
                out.write(0x13)
                writeUInt(out, value, 8)
            }
        }
    }

    private fun writeUInt(out: ByteArrayOutputStream, value: Long, byteCount: Int) {
        for (shift in (byteCount - 1) * 8 downTo 0 step 8) {
            out.write(((value ushr shift) and 0xFFL).toInt())
        }
    }
}
