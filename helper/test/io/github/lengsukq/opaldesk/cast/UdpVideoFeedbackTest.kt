package io.github.lengsukq.opaldesk.cast

import io.github.lengsukq.opaldesk.net.UdpVideoFeedback
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class UdpVideoFeedbackTest {
    private val frames = mutableListOf<Int>()
    private val receipts = mutableListOf<Pair<Int, Long>>()
    private var gaps = 0
    private val gate = UdpVideoFeedback(7,
        { flag, data -> receipts.add(flag to ByteBuffer.wrap(data).long) },
        { gaps++ }, { raw, _, _, _ -> frames.add(raw[0].toInt()) })
    private fun stamp(seq: Int, session: Int = 7) = (session.toLong() shl 32) or seq.toLong()
    private fun fence(seq: Int, session: Int = 7) =
        gate.onPong(0x40, ByteBuffer.allocate(8).putLong(stamp(seq, session)).array())
    private fun udp(seq: Int, key: Boolean = false) =
        gate.authenticated(seq, if (key) 1 else 0, byteArrayOf(seq.toByte()), 123L, seq * 100L)
    private fun tls() = gate.reliable(byteArrayOf(99), 1, 0, 321)

    @Test
    fun keyAndSequenceFenceProtectDecoderEvenWithLateAndMissingDatagrams() {
        gate.beforeConfig()
        fence(1, 8)
        fence(1)
        tls()
        udp(2, true)
        tls()
        udp(3)
        udp(5)
        udp(4, true)
        udp(6)
        udp(7, true)
        udp(7, true)
        udp(10)
        assertEquals(2, gaps)
        assertEquals(listOf(99, 2, 3, 7), frames)
        assertEquals(listOf(0x40 to stamp(1), 0x20 to stamp(2), 0x20 to stamp(7)), receipts)
        gate.beforeConfig()
        udp(11, true)
        tls()
        fence(1)
        fence(12)
        udp(11, true)
        udp(13, true)
        assertEquals(listOf(99, 2, 3, 7, 99, 13), frames)
    }

    @Test
    fun legacyHostDoesNotReceiveNewMessagesOrLoseReliableFrames() {
        gate.beforeConfig()
        udp(1, true)
        udp(2)
        tls()
        assertEquals(listOf(1, 2, 99), frames)
        assertEquals(0, receipts.size)
    }
}
