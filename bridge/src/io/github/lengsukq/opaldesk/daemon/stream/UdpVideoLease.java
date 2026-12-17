package io.github.lengsukq.opaldesk.daemon.stream;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Optional OPU1 delivery lease. Only the sender thread changes transport or writes media.
 * TLS PONG(fence) follows VIDEO_CONFIG. Its PING echo proves the new configuration was seen;
 * subsequent PING(progress) reports authenticated, in-order video, never an audio packet or punch.
 * Both carry [udpSessionId, videoSeq] as the existing big-endian ping ID.
 */
final class UdpVideoLease {
    static final int FENCE = 0x40;
    static final int PROGRESS = 0x20;
    private static final long LEASE_MS = 1500;
    private static final long RETRY_IDR_MS = 500;

    private final OpalCastUdpMediaChannel channel;
    private final OpalCastFrameTransport reliable;
    private final LongSupplier clock;
    private final Runnable requestIdr;
    private final AtomicInteger acknowledged = new AtomicInteger();
    private volatile int fence;
    private ClientSession.QueuedFrame config;
    private boolean usingUdp;
    private boolean disabled;
    private boolean requestedCutover;
    private boolean awaitingReliableKey;
    private long lastRequestMs;
    private int observedAck;
    private int pendingKey;
    private long outstandingSince;
    private long lastVideoMs;

    UdpVideoLease(OpalCastUdpMediaChannel channel, OpalCastFrameTransport reliable,
            LongSupplier clock, Runnable requestIdr) {
        this.channel = channel;
        this.reliable = reliable;
        this.clock = clock;
        this.requestIdr = requestIdr;
    }

    // TLS reader thread: a delayed echo can never reset a newer, monotonically increasing fence.
    boolean acceptFeedback(int flags, long id) {
        if (flags != FENCE && flags != PROGRESS) return false;
        int seq = (int) id;
        int generation = fence;
        if ((int) (id >>> 32) != channel.getSessionId() || generation <= 0) return true;
        if (flags == FENCE ? seq != generation
                : seq <= generation || seq > channel.lastVideoSequence() || acknowledged.get() < generation) {
            return true;
        }
        acknowledged.accumulateAndGet(seq, Math::max);
        return true;
    }

    boolean streaming() { return usingUdp; }

    void tick() throws IOException {
        long now = clock.getAsLong();
        if (awaitingReliableKey && now - lastRequestMs >= RETRY_IDR_MS) askForKey(now);
        if (disabled || fence == 0 || !channel.isReadyForMedia()) return;
        int ack = acknowledged.get();
        if (ack < fence) return;
        if (!usingUdp) {
            if (!requestedCutover) {
                requestedCutover = true;
                askForKey(now);
            }
            return;
        }
        if (ack > observedAck) {
            observedAck = ack;
            outstandingSince = now;
            if (pendingKey <= ack) pendingKey = 0;
        }
        // A static desktop can be idle indefinitely. A key must always be acknowledged;
        // ordinary frames require sustained production, not just an elapsed wall clock.
        if (now - outstandingSince >= LEASE_MS
                && (pendingKey != 0 || lastVideoMs - outstandingSince >= LEASE_MS)) {
            fallBack(now);
        }
    }

    void send(ClientSession.QueuedFrame frame) throws IOException {
        if (frame.type == OpalCastProtocol.TYPE_VIDEO_CONFIG) {
            configure(frame);
            return;
        }
        if (awaitingReliableKey && !frame.isKeyFrame) return;
        if (frame.isKeyFrame) awaitingReliableKey = false;
        long now = clock.getAsLong();
        if (!disabled && fence > 0 && acknowledged.get() >= fence && (usingUdp || frame.isKeyFrame)
                && channel.isReadyForMedia()) {
            if (channel.trySendMediaFrame(frame.type, frame.flags, frame.timestampUs, frame.payload, frame.payloadLength)) {
                if (!usingUdp || (pendingKey == 0 && now - lastVideoMs >= LEASE_MS)) outstandingSince = now;
                if (frame.isKeyFrame) pendingKey = channel.lastVideoSequence();
                usingUdp = true;
                lastVideoMs = now;
                return;
            }
            if (usingUdp) {
                fallBack(now);
                if (!frame.isKeyFrame) return;
                awaitingReliableKey = false;
            }
        }
        writeReliable(frame);
        reliable.flush();
    }

    private void configure(ClientSession.QueuedFrame frame) throws IOException {
        usingUdp = false;
        requestedCutover = false;
        pendingKey = 0;
        writeReliable(frame);
        if (!disabled) {
            config = new ClientSession.QueuedFrame(frame.type, frame.flags, frame.timestampUs,
                    Arrays.copyOf(frame.payload, frame.payloadLength), frame.payloadLength, null);
            fence = channel.reserveVideoFence();
            observedAck = fence;
            long id = ((long) channel.getSessionId() << 32) | Integer.toUnsignedLong(fence);
            byte[] payload = OpalCastProtocol.encodePingPong(id);
            reliable.writeFrame(OpalCastProtocol.TYPE_PONG, FENCE, frame.timestampUs, payload, 0, payload.length);
        }
        reliable.flush();
    }

    private void fallBack(long now) throws IOException {
        disabled = true;
        usingUdp = false;
        fence = 0;
        channel.close();
        // No new fence: the receiver rejects any late packets from the abandoned GOP.
        writeReliable(config);
        reliable.flush();
        awaitingReliableKey = true;
        askForKey(now);
    }

    private void askForKey(long now) {
        lastRequestMs = now;
        requestIdr.run();
    }

    private void writeReliable(ClientSession.QueuedFrame frame) throws IOException {
        reliable.writeFrame(frame.type, frame.flags, frame.timestampUs, frame.payload, 0, frame.payloadLength);
    }
}
