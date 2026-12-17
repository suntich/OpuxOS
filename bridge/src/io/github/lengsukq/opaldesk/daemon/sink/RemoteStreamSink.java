package io.github.lengsukq.opaldesk.daemon.sink;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * MediaCodec hardware encoder with pooled output buffers.
 * Prefers HEVC (video/hevc) with graceful fallback to H.264 (video/avc), enforces encoder alignment
 * queried from the selected codec, ultra-low-latency flags, dynamic ABR bitrate, and on-demand IDR.
 */
public final class RemoteStreamSink implements EncodedDisplaySink {
    public static final int CODEC_PREF_AUTO_HEVC = 0;
    public static final int CODEC_PREF_H264 = 1;
    public static final int CODEC_PREF_AV1 = 3;
    public static final int CODEC_PREF_AV1_HEVC = 4;

    private static final String MIME_HEVC = "video/hevc";
    private static final String MIME_AVC = "video/avc";
    private static final String MIME_AV1 = "video/av01";
    private static final int MIN_BITRATE_KBPS = 1500;
    private static final int MAX_BITRATE_KBPS = DisplayGeometryUtil.WIRED_MAX_BITRATE_KBPS;
    public static final long AGGRESSIVE_REPEAT_FRAME_AFTER_US = DisplayGeometryUtil.AGGRESSIVE_REPEAT_FRAME_AFTER_US;
    public static final long DEFAULT_REPEAT_FRAME_AFTER_US = DisplayGeometryUtil.DEFAULT_REPEAT_FRAME_AFTER_US;
    private static final long DEQUEUE_TIMEOUT_US = 10_000L;
    private static final long FIRST_FRAME_TIMEOUT_MS = 10_000L;
    private static final long ABR_SOFT_CONGESTION_COOLDOWN_MS = 2_500L;
    private static final long ABR_CONGESTION_COOLDOWN_MS = 2_000L;
    private static final long ABR_IDR_COOLDOWN_MS = 350L;
    private static final long ABR_RECOVERY_INTERVAL_MS = 3_500L;
    private static final long ABR_SOFT_RECOVERY_HOLD_MS = 5_000L;

    public interface FrameListener {
        void onVideoConfig(VideoCodec codec, int width, int height, int dpi, int rotation,
                int fpsX100, int displayMode, byte[] csd, long timestampUs);

        /** On normal return the listener owns [0, length) until it releases the original array
         * exactly once, including on drop or shutdown. Throwing rejects ownership. */
        void onVideoFrame(byte[] data, int length, boolean keyFrame, boolean configInline,
                long timestampUs, Consumer<byte[]> release);
        void onEncoderError(String reason);
        default void onEncoderRuntimeError(String reason) { onEncoderError(reason); }
        default void onFirstVideoFrame() {}
    }

    /**
     * Callback invoked with the new Surface BEFORE tearing down the old encoder session,
     * ensuring seamless zero-flicker VirtualDisplay surface handover.
     */
    public interface SurfaceSwapper {
        void onNewSurfaceReady(Surface newSurface, int alignedW, int alignedH, int dpi);
    }

    private static final class EncoderSession {
        final MediaCodec codec;
        final Surface inputSurface;
        final VideoCodec codecId;
        final int width;
        final int height;
        volatile int dpi;
        final float fps;
        final int displayMode;
        final int rotation;
        volatile boolean running = true;
        Thread drainThread;
        byte[] lastCsd;
        volatile boolean av1ConfigReplayRequested;

        EncoderSession(
                MediaCodec codec, Surface inputSurface, VideoCodec codecId,
                int width, int height, int dpi, float fps, int displayMode, int rotation) {
            this.codec = codec;
            this.inputSurface = inputSurface;
            this.codecId = codecId;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.fps = fps;
            this.displayMode = displayMode;
            this.rotation = rotation;
        }
    }

    private final Object lock = new Object();
    private final FrameListener listener;
    private final int sinkType;
    private final VideoFrameBufferPool framePool = new VideoFrameBufferPool();
    private volatile EncoderSession session;
    private int av1FallbackPref = -1; // Scoped to this sink, not saved user preferences.
    private volatile int currentBitrateKbps = 12_000;
    private volatile int targetBitrateKbps = 12_000;
    private volatile int maxBitrateKbps = DisplayGeometryUtil.AUTO_RECOMMENDED_MAX_BITRATE_KBPS;
    private volatile long repeatPreviousFrameAfterUs = DEFAULT_REPEAT_FRAME_AFTER_US;
    private volatile int actualFpsX100 = 0;
    private volatile long lastSoftCongestionMs = 0L;
    private volatile long lastCongestionMs = 0L;
    private volatile long lastCongestionIdrMs = 0L;
    private volatile long lastRecoveryMs = 0L;

    public RemoteStreamSink(int sinkType, FrameListener listener) {
        this.sinkType = sinkType;
        this.listener = listener;
    }

    public void setMaxBitrateKbps(int maxKbps) {
        int clamped = DisplayGeometryUtil.clampBitrateKbps(maxKbps, MIN_BITRATE_KBPS, MAX_BITRATE_KBPS);
        this.maxBitrateKbps = clamped;
        if (currentBitrateKbps > clamped) {
            updateBitrateKbps(clamped);
        }
    }

    public void setRepeatPreviousFrameAfterUs(long repeatUs) {
        if (repeatUs <= 0L) {
            this.repeatPreviousFrameAfterUs = 0L;
        } else {
            this.repeatPreviousFrameAfterUs = Math.max(50_000L, Math.min(5_000_000L, repeatUs));
        }
    }

    /**
     * Updates the cached DPI metadata on the active encoder session without recreating MediaCodec,
     * used by DPI-only VirtualDisplay resize fast paths.
     */
    public void updateDpiOnly(int newDpi) {
        EncoderSession s = this.session;
        if (s != null && s.running) {
            s.dpi = DisplayGeometryUtil.clampDpi(newDpi, s.width, s.height);
        }
    }

    public static long resolveRepeatPreviousFrameAfterUs(String clientPlatform, float targetFps) {
        return DisplayGeometryUtil.resolveRepeatPreviousFrameAfterUs(clientPlatform, targetFps);
    }

    public static boolean shouldPreferCbrMode(String codecName) {
        return DisplayGeometryUtil.shouldPreferCbrMode(codecName);
    }

    public static int[] selectPreferredProfileLevel(String mime, int[] profiles, int[] levels) {
        return DisplayGeometryUtil.selectPreferredProfileLevel(mime, profiles, levels);
    }

    public static int resolveEncoderLevelForStream(
            String mime, int maxSupportedLevel, int width, int height, float fps) {
        return RemoteVideoEncoderConfig.resolveLevelForStream(mime, maxSupportedLevel, width, height, fps);
    }

    /**
     * Starts or reconfigures the hardware encoder and returns the active input {@link Surface}.
     */
    public Surface startOrReconfigure(
            int reqWidth,
            int reqHeight,
            int reqDpi,
            float reqFps,
            int reqBitrateKbps,
            int codecPref,
            int displayMode,
            int rotation) {
        synchronized (lock) {
            EncoderSession next = activateSessionLocked(
                    reqWidth, reqHeight, reqDpi, reqFps, reqBitrateKbps,
                    codecPref, displayMode, rotation, null, false,
                    "OPALDESK_ENCODER_START_FAILED", "Failed to start video encoder: ");
            return (next != null) ? next.inputSurface : null;
        }
    }

    /**
     * Reconfigures and invokes {@code swapper} with the new Surface BEFORE tearing down
     * the old Surface, ensuring seamless zero-flicker VirtualDisplay surface handover.
     */
    public boolean reconfigureAndSwap(
            int reqWidth,
            int reqHeight,
            int reqDpi,
            float reqFps,
            int reqBitrateKbps,
            int codecPref,
            int displayMode,
            int rotation,
            SurfaceSwapper swapper) {
        synchronized (lock) {
            EncoderSession next = activateSessionLocked(
                    reqWidth, reqHeight, reqDpi, reqFps, reqBitrateKbps,
                    codecPref, displayMode, rotation, swapper, true,
                    "OPALDESK_ENCODER_RECONFIG_FAILED", "Encoder reconfigure failed: ");
            return next != null;
        }
    }

    private EncoderSession activateSessionLocked(
            int reqWidth,
            int reqHeight,
            int reqDpi,
            float reqFps,
            int reqBitrateKbps,
            int codecPref,
            int displayMode,
            int rotation,
            SurfaceSwapper swapper,
            boolean requestIdrAfterSwap,
            String failLogTag,
            String failReasonPrefix) {
        int clampedTarget = DisplayGeometryUtil.clampBitrateKbps(
                reqBitrateKbps, MIN_BITRATE_KBPS, Math.max(MIN_BITRATE_KBPS, maxBitrateKbps));
        float clampedFps = DisplayGeometryUtil.clampFps(reqFps, 60f);
        int clampedRot = DisplayGeometryUtil.normalizeRotation(rotation);

        EncoderSession oldSession = this.session;
        EncoderSession nextSession;
        try {
            nextSession = createAndStartEncoder(
                    reqWidth, reqHeight, reqDpi, clampedFps, clampedTarget, codecPref, displayMode, clampedRot);
        } catch (Throwable firstErr) {
            // Some SoCs limit concurrent HW encoders: tear down old session first and retry once.
            if (oldSession != null) {
                stopSessionQuietly(oldSession);
                this.session = null;
                oldSession = null;
            }
            try {
                nextSession = createAndStartEncoder(
                        reqWidth, reqHeight, reqDpi, clampedFps, clampedTarget, codecPref, displayMode, clampedRot);
            } catch (Throwable secondErr) {
                System.err.println(failLogTag + ": " + secondErr);
                secondErr.printStackTrace();
                if (listener != null) {
                    String reason = failReasonPrefix + secondErr.getMessage();
                    if (swapper != null) listener.onEncoderRuntimeError(reason);
                    else listener.onEncoderError(reason);
                }
                return null;
            }
        }

        if (oldSession != null) {
            // Silence oldSession's drain thread before starting nextSession so stale frames from
            // the old encoder can never interleave after nextSession's VIDEO_CONFIG during surface swap.
            oldSession.running = false;
        }
        this.targetBitrateKbps = clampedTarget;
        this.currentBitrateKbps = clampedTarget;
        this.session = nextSession;
        try {
            if (swapper != null) {
                swapper.onNewSurfaceReady(
                        nextSession.inputSurface, nextSession.width, nextSession.height, nextSession.dpi);
            }
        } catch (RuntimeException e) {
            // The callback owns attaching the Surface. A failed attachment is not a
            // successful resize; retire both encoders and let the existing recovery path run.
            this.session = null;
            stopSessionQuietly(nextSession);
            if (oldSession != null) stopSessionQuietly(oldSession);
            System.err.println("OPALDESK_ENCODER_SURFACE_SWAP_FAILED: " + e);
            if (listener != null) listener.onEncoderRuntimeError("Surface swap failed: " + e.getMessage());
            return null;
        }
        startDrainThread(nextSession);
        if (oldSession != null) {
            stopSessionQuietly(oldSession);
        }
        if (requestIdrAfterSwap) {
            requestKeyFrame();
        }
        return nextSession;
    }

    @Override
    public int getSinkType() {
        return isActive() ? sinkType : SINK_NONE;
    }

    @Override
    public boolean isActive() {
        EncoderSession s = this.session;
        return s != null && s.running;
    }

    @Override
    public int getWidth() {
        EncoderSession s = this.session;
        return (s != null) ? s.width : 0;
    }

    @Override
    public int getHeight() {
        EncoderSession s = this.session;
        return (s != null) ? s.height : 0;
    }

    @Override
    public int getDpi() {
        EncoderSession s = this.session;
        return (s != null) ? s.dpi : 240;
    }

    @Override
    public float getFps() {
        EncoderSession s = this.session;
        return (s != null) ? s.fps : 60f;
    }

    @Override
    public int getBitrateKbps() {
        return currentBitrateKbps;
    }

    @Override
    public int getActualFpsX100() {
        return actualFpsX100;
    }

    public VideoCodec getVideoCodec() {
        EncoderSession s = this.session;
        return (s != null) ? s.codecId : VideoCodec.H264;
    }

    public int getRotation() {
        EncoderSession s = this.session;
        return (s != null) ? s.rotation : 0;
    }

    public int getDisplayMode() {
        EncoderSession s = this.session;
        return (s != null) ? s.displayMode : 0;
    }

    @Override
    public Surface getInputSurface() {
        EncoderSession s = this.session;
        return (s != null && s.running) ? s.inputSurface : null;
    }

    @Override
    public void requestKeyFrame() {
        EncoderSession s = this.session;
        if (s == null || !s.running) return;
        if (s.codecId == VideoCodec.AV1) s.av1ConfigReplayRequested = true;
        try {
            Bundle params = new Bundle();
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            s.codec.setParameters(params);
        } catch (Throwable t) {
            System.err.println("OPALDESK_ENCODER_IDR_ERR: " + t.getMessage());
        }
    }

    @Override
    public void updateBitrateKbps(int bitrateKbps) {
        tryUpdateBitrateKbps(bitrateKbps);
    }

    /** The current bitrate is the last value accepted by the active MediaCodec. */
    public boolean tryUpdateBitrateKbps(int bitrateKbps) {
        int clamped = DisplayGeometryUtil.clampBitrateKbps(
                bitrateKbps, MIN_BITRATE_KBPS, Math.max(MIN_BITRATE_KBPS, maxBitrateKbps));
        this.targetBitrateKbps = clamped;
        return applyBitrateToCodec(clamped);
    }

    /**
     * Soft ABR step-down (~10%) invoked when outbound video queue hits its soft watermark BEFORE
     * any frames are dropped. Smoothly lowers bitrate with zero IDR spike and holds recovery long
     * enough to prevent Qualcomm C2 rate-control sawtooth oscillation.
     */
    public void onSoftNetworkCongestion() {
        long now = SystemClock.uptimeMillis();
        if (now - lastSoftCongestionMs < ABR_SOFT_CONGESTION_COOLDOWN_MS
                || now - lastCongestionMs < ABR_SOFT_CONGESTION_COOLDOWN_MS) {
            return;
        }
        lastSoftCongestionMs = now;
        lastRecoveryMs = now;
        int reduced = Math.max(MIN_BITRATE_KBPS, (currentBitrateKbps * 90) / 100);
        if (reduced < currentBitrateKbps) {
            applyBitrateToCodec(reduced);
        }
    }

    /**
     * Called by RemoteStreamServer when outbound video queue drops frames due to network congestion.
     * Applies immediate ABR step-down (~25%) with cooldown and throttled IDR recovery so weak Wi-Fi
     * links never spiral into an IDR storm.
     */
    public void onNetworkCongestion() {
        long now = SystemClock.uptimeMillis();
        int nextBitrate = -1;
        if (now - lastCongestionMs >= ABR_CONGESTION_COOLDOWN_MS) {
            lastCongestionMs = now;
            lastRecoveryMs = now;
            int reduced = Math.max(MIN_BITRATE_KBPS, (currentBitrateKbps * 3) / 4);
            if (reduced < currentBitrateKbps) {
                nextBitrate = reduced;
            }
        }
        boolean wantIdr = (now - lastCongestionIdrMs >= ABR_IDR_COOLDOWN_MS);
        if (wantIdr) {
            lastCongestionIdrMs = now;
        }
        if (nextBitrate > 0 || wantIdr) {
            EncoderSession s = this.session;
            if (s != null && s.running) {
                try {
                    // Combine bitrate step-down and sync-frame request in one atomic setParameters()
                    // so HW C2 encoders (e.g. c2.qti.hevc.encoder) never swallow back-to-back calls.
                    Bundle params = new Bundle();
                    if (nextBitrate > 0) {
                        params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, nextBitrate * 1000);
                    }
                    if (wantIdr) {
                        params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    }
                    s.codec.setParameters(params);
                    if (nextBitrate > 0 && this.session == s && s.running) this.currentBitrateKbps = nextBitrate;
                } catch (Throwable t) {
                    System.err.println("OPALDESK_ENCODER_CONGESTION_PARAM_ERR: " + t.getMessage());
                }
            }
        }
    }

    /**
     * Called periodically when outbound queue stays healthy so ABR can gradually climb back
     * toward {@code targetBitrateKbps}.
     */
    public void maybeRecoverBitrate() {
        int target = Math.min(targetBitrateKbps, maxBitrateKbps);
        if (currentBitrateKbps >= target) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastCongestionMs < ABR_RECOVERY_INTERVAL_MS
                || now - lastSoftCongestionMs < ABR_SOFT_RECOVERY_HOLD_MS
                || now - lastRecoveryMs < ABR_RECOVERY_INTERVAL_MS) {
            return;
        }
        lastRecoveryMs = now;
        int next = Math.min(target, currentBitrateKbps + Math.max(500, (target - currentBitrateKbps) / 4));
        applyBitrateToCodec(next);
    }

    private boolean applyBitrateToCodec(int kbps) {
        EncoderSession s = this.session;
        if (s == null || !s.running) return false;
        try {
            Bundle params = new Bundle();
            params.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, kbps * 1000);
            s.codec.setParameters(params);
            if (this.session != s || !s.running) return false;
            this.currentBitrateKbps = kbps;
            return true;
        } catch (Throwable t) {
            System.err.println("OPALDESK_ENCODER_BITRATE_ERR kbps=" + kbps + ": " + t.getMessage());
            return false;
        }
    }

    @Override
    public void stop() {
        synchronized (lock) {
            EncoderSession old = this.session;
            this.session = null;
            this.actualFpsX100 = 0;
            if (old != null) {
                stopSessionQuietly(old);
            }
            framePool.clear();
        }
    }

    private EncoderSession createAndStartEncoder(
            int reqW, int reqH, int reqDpi, float fps, int bitrateKbps,
            int codecPref, int displayMode, int rotation) throws Exception {
        boolean av1Requested = codecPref == CODEC_PREF_AV1 || codecPref == CODEC_PREF_AV1_HEVC;
        if (av1Requested && av1FallbackPref >= 0) codecPref = av1FallbackPref;
        String[] mimes = codecPref == CODEC_PREF_H264 ? new String[]{MIME_AVC}
                : codecPref == CODEC_PREF_AV1_HEVC ? new String[]{MIME_AV1, MIME_HEVC, MIME_AVC}
                : codecPref == CODEC_PREF_AV1 ? new String[]{MIME_AV1, MIME_AVC}
                : new String[]{MIME_HEVC, MIME_AVC};

        Throwable lastErr = null;
        for (String mime : mimes) {
            boolean av1 = MIME_AV1.equals(mime);
            VideoCodec codecId = av1 ? VideoCodec.AV1 : MIME_HEVC.equals(mime)
                    ? VideoCodec.HEVC
                    : VideoCodec.H264;
            java.util.List<RemoteVideoEncoderConfig.SelectedEncoder> selections = av1
                    ? RemoteVideoEncoderConfig.selectAv1Encoders()
                    : java.util.Collections.singletonList(RemoteVideoEncoderConfig.selectPreferredEncoder(mime, reqW, reqH, fps, bitrateKbps));
            for (RemoteVideoEncoderConfig.SelectedEncoder selected : selections) {
            int effectiveBitrateKbps = (selected.maxBitrateKbps > 0)
                    ? Math.min(bitrateKbps, Math.max(MIN_BITRATE_KBPS, selected.maxBitrateKbps))
                    : bitrateKbps;
            int[][] dimCandidates = RemoteVideoEncoderConfig.buildDimensionCandidates(
                    reqW, reqH, selected.alignW, selected.alignH, selected.maxW, selected.maxH);
            String[] codecNames = av1 ? new String[]{selected.codecName} : (selected.codecName != null)
                    ? new String[]{selected.codecName, null}
                    : new String[]{null};

            for (String codecName : codecNames) {
                for (int[] dims : dimCandidates) {
                    int w = dims[0];
                    int h = dims[1];
                    int dpi = DisplayGeometryUtil.clampDpi(reqDpi, w, h);
                    float ceiling = codecName != null ? selected.maxFpsAt(w, h) : 0f;
                    for (float candFps : DisplayGeometryUtil.buildEncoderFpsCandidates(fps, ceiling)) {
                        // Cascade: OPTIMAL (BT.709 + High/Main profile + max-fps cap + low-latency)
                        // -> LOW_LATENCY_COMPAT (proven CBR low-latency) -> MINIMAL safe fallback.
                        for (RemoteVideoEncoderConfig.ConfigTier tier : RemoteVideoEncoderConfig.ConfigTier.values()) {
                            MediaCodec codec = null;
                            Surface surf = null;
                            try {
                                codec = (codecName != null)
                                        ? MediaCodec.createByCodecName(codecName)
                                        : MediaCodec.createEncoderByType(mime);
                                String activeName = (codecName != null) ? codecName : codec.getName();
                                if (!RemoteVideoEncoderConfig.supportsSizeAndRate(codec.getCodecInfo(), mime, w, h, candFps)) {
                                    codec.release();
                                    codec = null;
                                    break;
                                }
                                MediaFormat fmt = RemoteVideoEncoderConfig.buildVideoFormat(
                                        mime, activeName, w, h, candFps, effectiveBitrateKbps,
                                        selected.preferredProfile, selected.preferredLevel,
                                        repeatPreviousFrameAfterUs, tier);
                                codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                                surf = codec.createInputSurface();
                                // Do NOT call surf.setFrameRate(fps, FIXED_SOURCE) on MediaCodec's GraphicBufferSource:
                                // on Android 14-16 / HyperOS it pins VirtualDisplay refreshRateOverride to `fps`, which
                                // stalls SurfaceFlinger output to 0 FPS whenever Display 0 switches to 120Hz Touch Boost.
                                codec.start();
                                System.out.println("OPALDESK_ENCODER_STARTED mime=" + mime
                                        + " codec=" + (activeName != null ? activeName : "default")
                                        + " size=" + w + "x" + h + "@" + dpi + "dpi fps=" + candFps
                                        + " bitrate=" + effectiveBitrateKbps + "kbps tier=" + tier
                                        + " repeatUs=" + repeatPreviousFrameAfterUs);
                                if (av1Requested && !av1) av1FallbackPref = codecId == VideoCodec.HEVC
                                        ? CODEC_PREF_AUTO_HEVC : CODEC_PREF_H264;
                                return new EncoderSession(codec, surf, codecId, w, h, dpi, candFps, displayMode, rotation);
                            } catch (Throwable t) {
                                lastErr = t;
                                if (surf != null) {
                                    try { surf.release(); } catch (RuntimeException e) {
                                        System.err.println("OPALDESK_ENCODER_SURF_CLEANUP_WARN: " + e.getMessage());
                                    }
                                }
                                if (codec != null) {
                                    try { codec.release(); } catch (RuntimeException e) {
                                        System.err.println("OPALDESK_ENCODER_CODEC_CLEANUP_WARN: " + e.getMessage());
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        System.err.println("OPALDESK_ENCODER_ALL_FAILED req=" + reqW + "x" + reqH + "@" + fps
                + " bitrate=" + bitrateKbps + "kbps err=" + lastErr);
        if (lastErr instanceof Exception) {
            throw (Exception) lastErr;
        }
        throw new RuntimeException("Unable to configure video encoder", lastErr);
    }

    private void startDrainThread(final EncoderSession s) {
        Thread t = new Thread(() -> drainLoop(s), "ExtVideoEncoder");
        t.setDaemon(true);
        s.drainThread = t;
        t.start();
    }

    private void drainLoop(EncoderSession s) {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        } catch (Throwable ignored) {
        }
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long fpsWindowStartMs = SystemClock.uptimeMillis();
        long firstFrameDeadlineMs = fpsWindowStartMs + FIRST_FRAME_TIMEOUT_MS;
        boolean emittedFrame = false;
        int fpsWindowFrames = 0;

        while (s.running && this.session == s) {
            try {
                if (!emittedFrame && SystemClock.uptimeMillis() >= firstFrameDeadlineMs) {
                    handleDrainFailure(s, "OPALDESK_ENCODER_FIRST_FRAME_TIMEOUT",
                            "Video encoder first frame timeout", new IllegalStateException("No video frame"));
                    break;
                }
                int outIndex = s.codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US);
                if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    continue;
                }
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFmt = s.codec.getOutputFormat();
                    byte[] csd = RemoteVideoEncoderConfig.extractCsd(outFmt);
                    if (s.codecId == VideoCodec.AV1) {
                        csd = Av1Obu.extractSequenceHeader(csd, csd.length);
                    }
                    if (csd != null && csd.length > 0 &&
                            (s.codecId != VideoCodec.AV1 || !Arrays.equals(s.lastCsd, csd))) {
                        s.lastCsd = csd;
                        emitVideoConfig(s, csd, SystemClock.elapsedRealtimeNanos() / 1000L);
                    }
                    continue;
                }
                if (outIndex < 0) {
                    continue;
                }

                try {
                    ByteBuffer buf = s.codec.getOutputBuffer(outIndex);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        long ptsUs = (info.presentationTimeUs > 0)
                                ? info.presentationTimeUs
                                : (SystemClock.elapsedRealtimeNanos() / 1000L);
                        boolean isConfig = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                        boolean isKey = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;

                        if (isConfig && !(s.codecId == VideoCodec.AV1 && isKey)) {
                            byte[] data = new byte[info.size];
                            buf.get(data);
                            if (s.codecId == VideoCodec.AV1) {
                                data = Av1Obu.extractSequenceHeader(data, data.length);
                            }
                            if (data != null && (s.lastCsd == null || !Arrays.equals(s.lastCsd, data))) {
                                s.lastCsd = data;
                                emitVideoConfig(s, data, ptsUs);
                            }
                        } else {
                            int frameLen = info.size;
                            VideoFrameBufferPool.Lease lease = framePool.checkout(frameLen);
                            byte[] data = lease.data();
                            boolean transferred = false;
                            try {
                                buf.get(data, 0, frameLen);
                                boolean inline = isKey && handleKeyFrameConfig(s, data, frameLen, ptsUs);
                                if (s.codecId == VideoCodec.AV1 &&
                                        (s.lastCsd == null || (!emittedFrame && !isKey) ||
                                                (isConfig && !Av1Obu.hasFrameData(data, frameLen)))) {
                                    if (isKey && s.lastCsd == null) requestKeyFrame();
                                    continue; // first-frame watchdog handles an encoder that never emits valid CSD
                                }
                                if (listener != null && s.running && this.session == s) {
                                    listener.onVideoFrame(data, frameLen, isKey, inline, ptsUs, lease);
                                    transferred = true;
                                    if (!emittedFrame) {
                                        emittedFrame = true;
                                        listener.onFirstVideoFrame();
                                    }
                                }
                            } finally {
                                if (!transferred) lease.accept(data);
                            }
                            fpsWindowFrames++;
                            long nowMs = SystemClock.uptimeMillis();
                            long elapsed = nowMs - fpsWindowStartMs;
                            if (elapsed >= 1000L) {
                                actualFpsX100 = Math.round(fpsWindowFrames * 100_000f / elapsed);
                                fpsWindowFrames = 0;
                                fpsWindowStartMs = nowMs;
                            }
                        }
                    }
                } finally {
                    s.codec.releaseOutputBuffer(outIndex, false);
                }

                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    handleDrainFailure(s, "OPALDESK_ENCODER_UNEXPECTED_EOS",
                            "Video encoder unexpectedly ended", new IllegalStateException("Unexpected EOS"));
                    break;
                }
            } catch (IllegalStateException ise) {
                handleDrainFailure(s, "OPALDESK_ENCODER_DRAIN_STATE_ERR",
                        "Video encoder illegal state: " + ise.getMessage(), ise);
                break;
            } catch (Throwable t) {
                handleDrainFailure(s, "OPALDESK_ENCODER_DRAIN_ERR",
                        "Video encoder drain failure: " + t.getMessage(), t);
                break;
            }
        }
    }

    private void handleDrainFailure(EncoderSession s, String tag, String reason, Throwable err) {
        boolean wasActive = s.running && this.session == s;
        s.running = false;
        if (wasActive) {
            System.err.println(tag + ": " + err);
            if (listener != null) {
                listener.onEncoderRuntimeError(reason);
            }
        }
    }

    private boolean handleKeyFrameConfig(EncoderSession s, byte[] data, int length, long ptsUs) {
        if (s.codecId != VideoCodec.AV1) {
            return RemoteVideoEncoderConfig.hasInlineParameterSets(s.codecId, data, length);
        }
        byte[] sequence = Av1Obu.extractSequenceHeader(data, length);
        if (sequence != null) {
            if (!Arrays.equals(s.lastCsd, sequence) || s.av1ConfigReplayRequested) {
                s.lastCsd = sequence;
                emitVideoConfig(s, sequence, ptsUs);
            }
            s.av1ConfigReplayRequested = false;
            return true;
        }
        if (s.av1ConfigReplayRequested && s.lastCsd != null && s.lastCsd.length > 0) {
            s.av1ConfigReplayRequested = false;
            emitVideoConfig(s, s.lastCsd, ptsUs);
        }
        return false;
    }

    private void emitVideoConfig(EncoderSession s, byte[] csd, long ptsUs) {
        if (listener == null || !s.running || this.session != s) return;
        listener.onVideoConfig(
                s.codecId,
                s.width,
                s.height,
                s.dpi,
                s.rotation,
                Math.round(s.fps * 100f),
                s.displayMode,
                csd, ptsUs);
    }

    private static void stopSessionQuietly(EncoderSession s) {
        if (s == null) return;
        s.running = false;
        try {
            s.codec.signalEndOfInputStream();
        } catch (RuntimeException e) {
            // Expected if codec was already stopped or in error state.
        }
        Thread t = s.drainThread;
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(350L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            s.codec.stop();
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_ENCODER_STOP_WARN: " + e.getMessage());
        }
        try {
            s.codec.release();
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_ENCODER_RELEASE_WARN: " + e.getMessage());
        }
        if (s.inputSurface != null) {
            try {
                s.inputSurface.release();
            } catch (RuntimeException e) {
                System.err.println("OPALDESK_ENCODER_SURF_RELEASE_WARN: " + e.getMessage());
            }
        }
    }
}
