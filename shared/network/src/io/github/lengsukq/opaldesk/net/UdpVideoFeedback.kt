package io.github.lengsukq.opaldesk.net

import java.nio.ByteBuffer

/**
 * Serializes video handoff between the TLS reader and the UDP worker. A host that does not
 * send a fence stays in legacy mode: no new uplink messages, no suppression of TCP frames.
 */
internal class UdpVideoFeedback(
    private val sessionId: Int,
    private val sendPing: (Int, ByteArray) -> Unit,
    private val onGap: () -> Unit,
    private val deliver: (ByteArray, Int, Int, Long) -> Unit,
) {
    private companion object {
        const val FENCE = 0x40
        const val PROGRESS = 0x20
        const val KEY_FRAME = 1
        const val ACK_INTERVAL_MS = 250L
    }

    private var negotiated = false
    private var awaitingFence = false
    private var streaming = false
    private var waitingForKey = false
    private var lastSeq = -1
    private var lastAckMs = 0L

    @Synchronized
    fun beforeConfig() {
        awaitingFence = true
        streaming = false
        waitingForKey = false
    }

    @Synchronized
    fun onPong(flags: Int, payload: ByteArray) {
        if (!awaitingFence || flags != FENCE || payload.size != 8) return
        val bytes = ByteBuffer.wrap(payload)
        if (bytes.int != sessionId) return
        val fence = bytes.int
        if (fence <= 0 || fence <= lastSeq) return
        negotiated = true
        awaitingFence = false
        lastSeq = fence
        sendPing(FENCE, payload.copyOf())
    }

    @Synchronized
    fun reliable(raw: ByteArray, length: Int, flags: Int, timestampUs: Long) {
        // A final older TLS frame may have been overtaken by the first UDP keyframe.
        if (!streaming) deliver(raw, length, flags, timestampUs)
    }

    @Synchronized
    fun canReceive(seq: Int): Boolean = seq > lastSeq && !(negotiated && awaitingFence)

    @Synchronized
    fun authenticated(seq: Int, flags: Int, raw: ByteArray, timestampUs: Long, nowMs: Long) {
        if (raw.isEmpty() || !canReceive(seq)) return
        val key = flags and KEY_FRAME != 0
        val gap = lastSeq >= 0 && seq != lastSeq + 1
        lastSeq = seq
        if (!key && (gap || (negotiated && !streaming) || waitingForKey)) {
            if (!waitingForKey) onGap()
            waitingForKey = negotiated
            return
        }
        waitingForKey = false
        deliver(raw, raw.size, flags, timestampUs)
        if (!negotiated) return
        streaming = true
        if (key || nowMs - lastAckMs >= ACK_INTERVAL_MS) {
            lastAckMs = nowMs
            sendPing(PROGRESS, ByteBuffer.allocate(8).putInt(sessionId).putInt(seq).array())
        }
    }
}
