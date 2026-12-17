package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.util.AppIdentity;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Dedicated outbound OpalCast v1.1 sender session with bounded video/audio queues,
 * two-tier soft/hard ABR congestion handling, pooled frame buffer return, and lock-free teardown.
 */
final class ClientSession {
    static final int SOFT_CONGESTION_VIDEO_FRAMES = 6;
    static final int MAX_QUEUED_VIDEO_FRAMES = 12;
    static final int MAX_QUEUED_AUDIO_FRAMES = 16;
    static final int MAX_TOTAL_QUEUED_FRAMES = 64;
    static final int BULK_QUEUE_HIGH_WATER = 16;
    static final int WIFI_TCP_SEND_BUF_MIN_BYTES = 64 * 1024;
    static final int WIFI_TCP_SEND_BUF_MAX_BYTES = 256 * 1024;
    static final int WIRED_SOCKET_SEND_BUF_BYTES = 512 * 1024;
    static final long SOFT_CONGESTION_NOTIFY_COOLDOWN_MS = 2_500L;
    static final long AWAITING_KEYFRAME_RETRY_MS = 450L;
    private static final long HEALTHY_NOTIFY_INTERVAL_MS = 2000L;

    /** Dynamically tightens Wi-Fi TCP SO_SNDBUF to ~40ms of target bitrate to eliminate bufferbloat. */
    static int computeWifiTcpSendBufferBytes(int bitrateKbps) {
        int safeKbps = Math.max(1, bitrateKbps);
        long bytes = ((long) safeKbps * 1000L * 40L) / 8_000L;
        return (int) Math.max(WIFI_TCP_SEND_BUF_MIN_BYTES, Math.min(WIFI_TCP_SEND_BUF_MAX_BYTES, bytes));
    }

    /** Scales soft congestion watermark (~100 ms), bounded to 16 frames even at high refresh rates. */
    static int resolveSoftCongestionWatermark(float targetFps) {
        float safeFps = (targetFps > 0f && !Float.isNaN(targetFps)) ? targetFps : 60f;
        int scaled = Math.round(safeFps * 0.10f);
        return Math.max(SOFT_CONGESTION_VIDEO_FRAMES, Math.min(16, scaled));
    }

    /** Scales hard congestion drop ceiling (~170–200 ms), bounded to 28 frames. */
    static int resolveHardCongestionWatermark(float targetFps) {
        float safeFps = (targetFps > 0f && !Float.isNaN(targetFps)) ? targetFps : 60f;
        int soft = resolveSoftCongestionWatermark(safeFps);
        int scaled = Math.round(safeFps * 0.17f);
        return Math.max(Math.max(MAX_QUEUED_VIDEO_FRAMES, soft + 6), Math.min(28, scaled));
    }

    static final class QueuedFrame {
        final int type;
        final int flags;
        final long timestampUs;
        final byte[] payload;
        final int payloadLength;
        final boolean isVideo;
        final boolean isAudio;
        final boolean isKeyFrame;
        private Consumer<byte[]> onRelease;

        QueuedFrame(int type, int flags, long timestampUs, byte[] payload, int payloadLength, Consumer<byte[]> onRelease) {
            this.type = type;
            this.flags = flags;
            this.timestampUs = timestampUs;
            this.payload = (payload != null) ? payload : OpalCastProtocol.EMPTY_BYTES;
            this.payloadLength = Math.max(0, Math.min(payloadLength, this.payload.length));
            this.isVideo = (type == OpalCastProtocol.TYPE_VIDEO_FRAME);
            this.isAudio = (type == OpalCastProtocol.TYPE_AUDIO_FRAME);
            this.isKeyFrame = this.isVideo && ((flags & OpalCastProtocol.FLAG_VIDEO_KEYFRAME) != 0);
            this.onRelease = onRelease;
        }

        void releaseBufferOnce() {
            Consumer<byte[]> cb = this.onRelease;
            if (cb != null) {
                this.onRelease = null;
                release(cb, payload);
            }
        }

        static void release(Consumer<byte[]> cb, byte[] payload) {
            try {
                cb.accept(payload);
            } catch (RuntimeException | LinkageError failure) {
                System.err.println("OPALDESK_FRAME_RELEASE_FAILED " + failure);
            }
        }
    }

    final int sessionId;
    final int sinkType;
    final boolean isAdbLocalSocket;
    final boolean permanentTrust;
    final String sessionRole;
    final String appKey;
    final String clientId;
    final String clientName;
    private final Closeable transport;
    private final OpalCastFrameTransport frameWriter;
    private final RemoteStreamServer.SessionListener listener;

    private final Object queueLock = new Object();
    private final ArrayDeque<QueuedFrame> priorityQueue = new ArrayDeque<>();
    private final ArrayDeque<QueuedFrame> videoQueue = new ArrayDeque<>();
    private final ArrayDeque<QueuedFrame> bulkQueue = new ArrayDeque<>();
    private int queuedVideoFrames = 0;
    private long droppedVideoFrames; // queueLock
    private int queuedAudioFrames = 0;
    private int softVideoWatermark = SOFT_CONGESTION_VIDEO_FRAMES;
    private int hardVideoWatermark = MAX_QUEUED_VIDEO_FRAMES;
    private boolean awaitingKeyFrame = false;
    private long lastKeyFrameRequestMs = 0L;
    private long lastSoftCongestionNotifyMs = 0L;
    private long lastHealthyNotifyMs = 0L;
    private final java.util.function.LongSupplier monotonicClockMs;

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile boolean desktopExitPending;
    private volatile boolean companionEventsSubscribed = false;
    private volatile OpalCastUdpMediaChannel udpMediaChannel;
    private volatile UdpVideoLease videoLease;
    private boolean tcpVideoStickyUntilKeyFrame = false;
    volatile String closeReason = "";
    private Thread senderThread;

    static ClientSession fromHello(
            int sessionId, int sinkType, boolean isAdbLocalSocket, boolean permanentTrust,
            OpalCastProtocol.HelloMsg hello, String clientId, String clientName,
            Closeable transport, OpalCastFrameTransport frames, RemoteStreamServer.SessionListener listener) {
        String appKey = AppIdentity.formatAppKey(hello.appPackage, hello.appUserId);
        return new ClientSession(sessionId, sinkType, isAdbLocalSocket, permanentTrust,
                hello.sessionRole, appKey, clientId, clientName, transport, frames, listener);
    }

    ClientSession(
            int sessionId,
            int sinkType,
            boolean isAdbLocalSocket,
            boolean permanentTrust,
            String sessionRole,
            String appKey,
            String clientId,
            String clientName,
            Closeable transport,
            OutputStream out,
            RemoteStreamServer.SessionListener listener) {
        this(sessionId, sinkType, isAdbLocalSocket, permanentTrust, sessionRole, appKey,
                clientId, clientName, transport, OpalCastFrameTransport.raw(null, out), listener);
    }

    ClientSession(
            int sessionId,
            int sinkType,
            boolean isAdbLocalSocket,
            boolean permanentTrust,
            String sessionRole,
            String appKey,
            String clientId,
            String clientName,
            Closeable transport,
            OpalCastFrameTransport frameWriter,
            RemoteStreamServer.SessionListener listener) {
        this(sessionId, sinkType, isAdbLocalSocket, permanentTrust, sessionRole, appKey,
                clientId, clientName, transport, frameWriter, listener,
                () -> System.nanoTime() / 1_000_000L);
    }

    ClientSession(
            int sessionId,
            int sinkType,
            boolean isAdbLocalSocket,
            boolean permanentTrust,
            String sessionRole,
            String appKey,
            String clientId,
            String clientName,
            Closeable transport,
            OpalCastFrameTransport frameWriter,
            RemoteStreamServer.SessionListener listener,
            java.util.function.LongSupplier monotonicClockMs) {
        this.sessionId = sessionId;
        this.sinkType = sinkType;
        this.isAdbLocalSocket = isAdbLocalSocket;
        this.permanentTrust = permanentTrust;
        this.sessionRole = (sessionRole != null && !sessionRole.isEmpty())
                ? sessionRole : OpalCastProtocol.SESSION_ROLE_DESKTOP;
        this.appKey = (appKey != null) ? appKey : "";
        this.clientId = clientId;
        this.clientName = clientName;
        this.transport = transport;
        this.frameWriter = frameWriter;
        this.listener = listener;
        this.monotonicClockMs = (monotonicClockMs != null)
                ? monotonicClockMs : (() -> System.nanoTime() / 1_000_000L);
    }

    boolean isClosed() {
        return closed.get();
    }

    boolean acceptsUplink() {
        return !closed.get() && !desktopExitPending;
    }

    boolean usesTransport(Closeable candidate) {
        return transport == candidate;
    }

    boolean isCompanionEventsSubscribed() {
        return companionEventsSubscribed;
    }

    void setCompanionEventsSubscribed(boolean subscribed) {
        this.companionEventsSubscribed = subscribed;
    }

    void setTargetFps(float targetFps) {
        int nextSoft = resolveSoftCongestionWatermark(targetFps);
        int nextHard = resolveHardCongestionWatermark(targetFps);
        synchronized (queueLock) {
            this.softVideoWatermark = nextSoft;
            this.hardVideoWatermark = nextHard;
        }
    }

    void updateTargetBitrateKbps(int bitrateKbps) {
        if (closed.get() || isAdbLocalSocket || DisplayGeometryUtil.isWiredSinkType(sinkType)) {
            return;
        }
        int sendBufBytes = computeWifiTcpSendBufferBytes(bitrateKbps);
        if (transport instanceof Socket) {
            try { ((Socket) transport).setSendBufferSize(sendBufBytes); } catch (SocketException ignored) {}
        }
    }

    void attachUdpMediaChannel(OpalCastUdpMediaChannel channel) {
        attachUdpMediaChannel(channel, false);
    }

    boolean acceptUdpFeedback(int flags, long value) {
        UdpVideoLease lease = videoLease;
        return lease != null && lease.acceptFeedback(flags, value);
    }

    void attachUdpMediaChannel(OpalCastUdpMediaChannel channel, boolean feedback) {
        this.udpMediaChannel = channel;
        videoLease = channel != null && feedback ? new UdpVideoLease(
                channel, frameWriter, monotonicClockMs,
                () -> { if (listener != null) listener.onRequestIdr(sessionId); }) : null;
        if (channel != null && closed.get()) {
            closeTransportQuietly(channel);
        }
    }

    void startSenderThread() {
        senderThread = new Thread(this::sendLoop, "ExtStreamSender-" + sessionId);
        senderThread.setDaemon(true);
        senderThread.start();
    }

    boolean queueDesktopUserExit(byte[] payload, long timestampUs) {
        synchronized (queueLock) {
            if (!acceptsUplink() || !OpalCastProtocol.SESSION_ROLE_DESKTOP.equals(sessionRole)) return false;
            desktopExitPending = true;
            // The single writer finishes its current frame before the final reliable notification.
            droppedVideoFrames += queuedVideoFrames;
            discardQueuedFramesLocked();
            priorityQueue.addLast(new QueuedFrame(OpalCastProtocol.TYPE_DEVICE_STATE, 0,
                    timestampUs, payload, payload.length, null));
            queueLock.notifyAll();
            return true;
        }
    }

    void expireDesktopUserExit() {
        if (desktopExitPending && !closed.get()) {
            System.err.println("OPALDESK_DESKTOP_EXIT_FLUSH_TIMEOUT sid=" + sessionId);
            close(OpalCastSessionPayloads.END_REASON_DEX_USER_EXIT);
        }
    }

    void enqueue(int type, int flags, long timestampUs, byte[] payload) {
        int len = (payload != null) ? payload.length : 0;
        enqueue(type, flags, timestampUs, payload, len, null);
    }

    /**
     * Enqueues a streaming data control frame (e.g. {@code TYPE_FILE_PULL_CHUNK}) with bounded
     * backpressure so large multi-megabyte file pulls never trigger {@link #MAX_TOTAL_QUEUED_FRAMES}
     * overflow disconnects on slow Wi-Fi links.
     *
     * @return {@code true} if queued, {@code false} if the session closed or timed out while waiting.
     */
    boolean enqueueBackpressured(int type, int flags, long timestampUs, byte[] payload, long timeoutMs) {
        if (!acceptsUplink()) return false;
        int len = (payload != null) ? payload.length : 0;
        QueuedFrame qf = new QueuedFrame(type, flags, timestampUs, payload, len, null);
        long deadlineMs = monotonicClockMs.getAsLong() + Math.max(100L, timeoutMs);
        synchronized (queueLock) {
            while (acceptsUplink() && (bulkQueue.size() >= BULK_QUEUE_HIGH_WATER
                    || totalQueuedLocked() >= MAX_TOTAL_QUEUED_FRAMES)) {
                long remaining = deadlineMs - monotonicClockMs.getAsLong();
                if (remaining <= 0L) {
                    return false;
                }
                try {
                    queueLock.wait(Math.min(remaining, 250L));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            if (acceptsUplink() && (!videoQueue.isEmpty() || !priorityQueue.isEmpty())) {
                long remaining = deadlineMs - monotonicClockMs.getAsLong();
                if (remaining > 0L) {
                    try {
                        queueLock.wait(Math.min(remaining, 8L));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
            if (!acceptsUplink()) return false;
            bulkQueue.addLast(qf);
            queueLock.notifyAll();
            return true;
        }
    }

    void enqueue(int type, int flags, long timestampUs, byte[] payload, int payloadLength, Consumer<byte[]> onRelease) {
        if (!acceptsUplink()) {
            if (onRelease != null && payload != null) QueuedFrame.release(onRelease, payload);
            return;
        }
        QueuedFrame qf = new QueuedFrame(type, flags, timestampUs, payload, payloadLength, onRelease);
        boolean triggerSoftCongestion = false;
        boolean triggerCongestion = false;
        boolean triggerIdrRetry = false;
        boolean triggerHealthy = false;
        boolean overflowClose = false;
        boolean accepted = false;
        long nowMs = monotonicClockMs.getAsLong();

        synchronized (queueLock) {
            if (!acceptsUplink()) {
                qf.releaseBufferOnce();
                return;
            }

            if (type == OpalCastProtocol.TYPE_VIDEO_CONFIG) {
                dropAllQueuedVideoLocked(false);
                awaitingKeyFrame = false;
                lastKeyFrameRequestMs = 0L;
                videoQueue.addLast(qf);
                accepted = true;
                queueLock.notifyAll();
                return;
            }

            if (qf.isVideo) {
                if (qf.isKeyFrame) {
                    if (queuedVideoFrames >= hardVideoWatermark / 2) {
                        dropAllQueuedVideoLocked(false);
                    }
                    awaitingKeyFrame = false;
                    lastKeyFrameRequestMs = 0L;
                    videoQueue.addLast(qf);
                    queuedVideoFrames++;
                    accepted = true;
                    queueLock.notifyAll();
                    return;
                }
                if (awaitingKeyFrame) {
                    droppedVideoFrames++;
                    // Self-heal if an earlier congestion IDR was coalesced/cooled-down or dropped by HW encoder:
                    // periodically request a sync frame without further crushing ABR bitrate.
                    if (nowMs - lastKeyFrameRequestMs >= AWAITING_KEYFRAME_RETRY_MS) {
                        lastKeyFrameRequestMs = nowMs;
                        triggerIdrRetry = true;
                    }
                } else if (queuedVideoFrames >= hardVideoWatermark) {
                    droppedVideoFrames++;
                    dropAllQueuedVideoLocked(true);
                    awaitingKeyFrame = true;
                    lastKeyFrameRequestMs = nowMs;
                    triggerCongestion = true;
                } else {
                    videoQueue.addLast(qf);
                    queuedVideoFrames++;
                    accepted = true;
                    if (queuedVideoFrames >= softVideoWatermark) {
                        if (nowMs - lastSoftCongestionNotifyMs >= SOFT_CONGESTION_NOTIFY_COOLDOWN_MS) {
                            lastSoftCongestionNotifyMs = nowMs;
                            triggerSoftCongestion = true;
                        }
                    } else if (queuedVideoFrames <= 1) {
                        if (nowMs - lastHealthyNotifyMs >= HEALTHY_NOTIFY_INTERVAL_MS) {
                            lastHealthyNotifyMs = nowMs;
                            triggerHealthy = true;
                        }
                    }
                    queueLock.notifyAll();
                }
            } else if (qf.isAudio) {
                if (queuedAudioFrames >= MAX_QUEUED_AUDIO_FRAMES) {
                    dropOldestAudioLocked();
                }
                priorityQueue.addLast(qf);
                queuedAudioFrames++;
                accepted = true;
                queueLock.notifyAll();
            } else {
                if (totalQueuedLocked() >= MAX_TOTAL_QUEUED_FRAMES) {
                    dropAllQueuedVideoLocked(false);
                    awaitingKeyFrame = true;
                    lastKeyFrameRequestMs = nowMs;
                    triggerCongestion = true;
                }
                if (totalQueuedLocked() >= MAX_TOTAL_QUEUED_FRAMES) {
                    overflowClose = true;
                } else {
                    priorityQueue.addLast(qf);
                    accepted = true;
                    queueLock.notifyAll();
                }
            }
        }

        if (!accepted) {
            qf.releaseBufferOnce();
        }
        if (overflowClose) {
            close("Outbound queue overflow (unresponsive peer)");
            return;
        }
        if (triggerCongestion && listener != null) {
            listener.onVideoCongestion(sessionId);
        } else if (triggerSoftCongestion && listener != null) {
            listener.onVideoSoftCongestion(sessionId);
        } else if (triggerIdrRetry && listener != null) {
            System.out.println("OPALDESK_STREAM_IDR_RETRY sid=" + sessionId);
            listener.onRequestIdr(sessionId);
        } else if (triggerHealthy && listener != null) {
            listener.onVideoQueueHealthy(sessionId);
        }
    }

    private int totalQueuedLocked() {
        return priorityQueue.size() + videoQueue.size() + bulkQueue.size();
    }

    private void dropAllQueuedVideoLocked(boolean keepKeyFrames) {
        Iterator<QueuedFrame> it = videoQueue.iterator();
        while (it.hasNext()) {
            QueuedFrame item = it.next();
            if (item.isVideo && (!keepKeyFrames || !item.isKeyFrame)) {
                it.remove();
                droppedVideoFrames++;
                queuedVideoFrames = Math.max(0, queuedVideoFrames - 1);
                item.releaseBufferOnce();
            }
        }
    }

    private void dropOldestAudioLocked() {
        Iterator<QueuedFrame> it = priorityQueue.iterator();
        while (it.hasNext()) {
            QueuedFrame item = it.next();
            if (item.isAudio) {
                it.remove();
                queuedAudioFrames = Math.max(0, queuedAudioFrames - 1);
                item.releaseBufferOnce();
                return;
            }
        }
    }

    private void sendLoop() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        } catch (Throwable ignored) {
            // Safe no-op in pure JVM unit tests.
        }
        try {
            while (!closed.get()) {
                UdpVideoLease lease = videoLease;
                if (lease != null) lease.tick();
                QueuedFrame next;
                boolean fromBulk = false;
                boolean shouldFlush;
                boolean isDesktopExit;
                synchronized (queueLock) {
                    if (!closed.get() && priorityQueue.isEmpty() && videoQueue.isEmpty() && bulkQueue.isEmpty()) {
                        queueLock.wait(250L);
                        continue;
                    }
                    if (closed.get()) break;
                    // Always drain audio & control frames ahead of queued video frames so large HEVC
                    // frames never head-of-line block tiny ~350-byte AAC packets on Wi-Fi, and only
                    // dispatch at most 1 bulk file chunk when both real-time queues are empty.
                    if (!priorityQueue.isEmpty()) {
                        next = priorityQueue.pollFirst();
                    } else if (!videoQueue.isEmpty()) {
                        next = videoQueue.pollFirst();
                    } else {
                        next = bulkQueue.pollFirst();
                        fromBulk = (next != null);
                    }
                    if (next == null) continue;
                    isDesktopExit = desktopExitPending;
                    if (next.isVideo) queuedVideoFrames = Math.max(0, queuedVideoFrames - 1);
                    if (next.isAudio) queuedAudioFrames = Math.max(0, queuedAudioFrames - 1);
                    queueLock.notifyAll();
                    shouldFlush = isDesktopExit || (priorityQueue.isEmpty() && videoQueue.isEmpty() && bulkQueue.isEmpty())
                            || next.isVideo
                            || (next.isAudio && priorityQueue.isEmpty())
                            || fromBulk
                            || next.type == OpalCastProtocol.TYPE_VIDEO_CONFIG
                            || next.type == OpalCastProtocol.TYPE_WIFI_UPGRADE_READY
                            || next.type == OpalCastProtocol.TYPE_APP_LIST
                            || next.type == OpalCastProtocol.TYPE_IME_REQUEST
                            || next.type == OpalCastProtocol.TYPE_MIC_STATE
                            || next.type == OpalCastProtocol.TYPE_CAMERA_STATE
                            || next.type == OpalCastProtocol.TYPE_NOTIFICATION_EVENT
                            || next.type == OpalCastProtocol.TYPE_MEDIA_STATE
                            || next.type == OpalCastProtocol.TYPE_FILE_OP_RESPONSE
                            || next.type == OpalCastProtocol.TYPE_FILE_PULL_CHUNK
                            || next.type == OpalCastProtocol.TYPE_APK_INSTALL_STATUS
                            || next.type == OpalCastProtocol.TYPE_CALL_STATE
                            || next.type == OpalCastProtocol.TYPE_PONG;
                }
                try {
                    if (lease != null && (next.type == OpalCastProtocol.TYPE_VIDEO_CONFIG || next.isVideo)) {
                        lease.send(next);
                        continue;
                    }
                    if (next.type == OpalCastProtocol.TYPE_VIDEO_CONFIG || next.isKeyFrame) {
                        tcpVideoStickyUntilKeyFrame = false;
                    }
                    OpalCastUdpMediaChannel udp = this.udpMediaChannel;
                    boolean allowUdp = (next.isAudio && (lease == null || lease.streaming()))
                            || (next.isVideo && !tcpVideoStickyUntilKeyFrame);
                    boolean sentOverUdp = allowUdp
                            && udp != null
                            && udp.trySendMediaFrame(
                                    next.type, next.flags, next.timestampUs, next.payload, next.payloadLength);
                    if (!sentOverUdp) {
                        if (next.isVideo && udp != null && udp.isReadyForMedia()) {
                            // Keep the rest of this GOP on TCP/TLS so later small P-frames sent
                            // over UDP cannot overtake this larger TCP frame and corrupt decoding.
                            tcpVideoStickyUntilKeyFrame = true;
                        }
                        frameWriter.writeFrame(
                                next.type, next.flags, next.timestampUs,
                                next.payload, 0, next.payloadLength);
                        if (shouldFlush) {
                            frameWriter.flush();
                        }
                    }
                } finally {
                    next.releaseBufferOnce();
                }
                if (isDesktopExit) {
                    close(OpalCastSessionPayloads.END_REASON_DEX_USER_EXIT);
                    return;
                }
                if (fromBulk) {
                    Thread.yield();
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            if (!closed.get()) {
                close("Sender interrupted");
            }
        } catch (Throwable t) {
            if (!closed.get()) {
                System.err.println("OPALDESK_SENDER_ERR sid=" + sessionId + ": " + t.getMessage());
                close("Send error: " + t.getMessage());
            }
        }
    }

    void close(String reason) {
        if (!closed.compareAndSet(false, true)) return;
        closeReason = (reason != null) ? reason : "";
        long drops;
        int pending;
        synchronized (queueLock) {
            drops = droppedVideoFrames;
            pending = queuedVideoFrames;
            discardQueuedFramesLocked();
            queueLock.notifyAll();
        }
        OpalCastUdpMediaChannel udp = this.udpMediaChannel;
        this.udpMediaChannel = null;
        closeTransportQuietly(udp);
        closeTransportQuietly(transport);
        System.out.println("OPALDESK_REMOTE_QUEUE_END sid=" + sessionId
                + " dropped=" + drops + " pending=" + pending);
    }

    private void discardQueuedFramesLocked() {
        priorityQueue.forEach(QueuedFrame::releaseBufferOnce);
        videoQueue.forEach(QueuedFrame::releaseBufferOnce);
        bulkQueue.forEach(QueuedFrame::releaseBufferOnce);
        priorityQueue.clear();
        videoQueue.clear();
        bulkQueue.clear();
        queuedVideoFrames = 0;
        queuedAudioFrames = 0;
    }

    static void closeTransportQuietly(Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException | RuntimeException ignored) {
            // Expected during concurrent shutdown / peer disconnect.
        }
    }
}
