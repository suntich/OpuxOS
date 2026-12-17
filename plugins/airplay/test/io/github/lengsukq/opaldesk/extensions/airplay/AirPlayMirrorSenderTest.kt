package io.github.lengsukq.opaldesk.extensions.airplay

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

class AirPlayMirrorSenderTest {
    @Test
    fun parsesAnnexBPatchesSpsAndBuildsAvcC() {
        // SPS with profile=0x64, compat=0x00, level=31 (Level 3.1 -> patched to 40)
        val sps = byteArrayOf(0x67, 0x64, 0x00, 31, 0xAC.toByte(), 0xD9.toByte())
        val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0x80.toByte())
        val idr = byteArrayOf(0x65, 0x88.toByte(), 0x84.toByte(), 0x21, 0x43)

        val annexB = byteArrayOf(0, 0, 0, 1) + sps +
            byteArrayOf(0, 0, 0, 1) + pps +
            byteArrayOf(0, 0, 1) + idr

        val nals = AirPlayMirrorSender.parseAnnexBNals(annexB)
        assertEquals(3, nals.size)
        val patched = AirPlayMirrorSender.patchSpsLevel(nals[0])
        assertEquals(40, patched[3].toInt() and 0xFF)

        val avcc = AirPlayMirrorSender.buildAvcC(patched, nals[1])
        assertEquals(1, avcc[0].toInt())
        assertEquals(40, avcc[3].toInt())
        assertEquals(0xFF.toByte(), avcc[4])

        val packed = AirPlayMirrorSender.packAvccNals(listOf(nals[2]))
        assertEquals(4 + idr.size, packed.size)
        assertEquals(idr.size, ByteBuffer.wrap(packed).order(ByteOrder.BIG_ENDIAN).int)
    }

    @Test
    fun timingReplyCopiesClientTimestamp() {
        val req = ByteArray(32)
        req[0] = 0x80.toByte()
        req[1] = 0xD2.toByte()
        req[2] = 0x00
        req[3] = 0x07
        ByteBuffer.wrap(req).order(ByteOrder.BIG_ENDIAN).putLong(24, 0x1122334455667788L)

        val reply = AirPlayTimingServer.buildTimingReply(req, 100L, 200L)
        assertNotNull(reply)
        assertEquals(0xD3.toByte(), reply!![1])
        assertEquals(0x1122334455667788L, ByteBuffer.wrap(reply).order(ByteOrder.BIG_ENDIAN).getLong(8))
        assertEquals(100L, ByteBuffer.wrap(reply).order(ByteOrder.BIG_ENDIAN).getLong(16))
        assertEquals(200L, ByteBuffer.wrap(reply).order(ByteOrder.BIG_ENDIAN).getLong(24))
    }

    @Test
    fun mirrorSenderStreamsConfigAndChaChaEncryptedFrameOverTcp() {
        val key = ByteArray(32) { (it + 3).toByte() }
        val server = ServerSocket(0)
        val exec = Executors.newSingleThreadExecutor()
        try {
            val future = exec.submit<Pair<ByteArray, ByteArray>> {
                server.accept().use { conn ->
                    val input = DataInputStream(conn.getInputStream())
                    // Packet 1: Config (opcode 1, plaintext)
                    val hdr1 = ByteArray(128)
                    input.readFully(hdr1)
                    val len1 = ByteBuffer.wrap(hdr1).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
                    assertEquals(AirPlayMirrorSender.OPCODE_CONFIG, ByteBuffer.wrap(hdr1).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt())
                    val body1 = ByteArray(len1)
                    input.readFully(body1)

                    // Packet 2: Frame (opcode 0, ChaCha20-Poly1305 encrypted with 16-byte tag)
                    val hdr2 = ByteArray(128)
                    input.readFully(hdr2)
                    val len2 = ByteBuffer.wrap(hdr2).order(ByteOrder.LITTLE_ENDIAN).getInt(0)
                    assertEquals(AirPlayMirrorSender.OPCODE_FRAME, ByteBuffer.wrap(hdr2).order(ByteOrder.LITTLE_ENDIAN).getShort(4).toInt())
                    assertEquals(AirPlayMirrorSender.FLAG_ENCRYPTED, ByteBuffer.wrap(hdr2).order(ByteOrder.LITTLE_ENDIAN).getShort(6).toInt())
                    val sealed2 = ByteArray(len2 + 16)
                    input.readFully(sealed2)
                    val decrypted = AirPlayCrypto.chachaOpen(key, AirPlayCrypto.nonce64(0L), sealed2, hdr2)
                    body1 to decrypted
                }
            }

            val client = Socket("127.0.0.1", server.localPort)
            AirPlayMirrorSender(client, 1920, 1080, AirPlayMirrorSender.CipherMode.ChaCha20(key.clone())).use { sender ->
                val sps = byteArrayOf(0x67, 0x64, 0x00, 0x28, 0xAC.toByte())
                val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0x80.toByte())
                val idr = byteArrayOf(0x65, 0x88.toByte(), 0x84.toByte(), 0x21)
                val frame = byteArrayOf(0, 0, 0, 1) + sps + byteArrayOf(0, 0, 0, 1) + pps + byteArrayOf(0, 0, 0, 1) + idr
                assertTrue(sender.sendAnnexBFrame(frame, frame.size, true, 1_000_000L))
                assertEquals(1L, sender.totalFrames)
            }

            val (configBody, frameBody) = future.get()
            assertEquals(1, configBody[0].toInt())
            assertArrayEquals(
                AirPlayMirrorSender.packAvccNals(listOf(byteArrayOf(0x65, 0x88.toByte(), 0x84.toByte(), 0x21))),
                frameBody,
            )
        } finally {
            exec.shutdownNow()
            server.close()
        }
    }
}
