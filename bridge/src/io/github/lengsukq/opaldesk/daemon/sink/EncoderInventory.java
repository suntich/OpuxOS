package io.github.lengsukq.opaldesk.daemon.sink;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import java.util.ArrayList;
import java.util.List;

/**
 * A read-only inventory, not a promise of runtime availability. RemoteStreamSink
 * still validates actual configure/start results. No probe runs on media callbacks.
 */
public final class EncoderInventory {
    public static final String AVC = "video/avc", HEVC = "video/hevc", AV1 = "video/av01";
    private static volatile EncoderInventory cached;
    private final List<MediaCodecInfo> encoders;
    private final List<Candidate> candidates;

    private static final class Candidate {
        final MediaCodecInfo codec;
        final String type;
        final MediaCodecInfo.VideoCapabilities caps;
        Candidate(MediaCodecInfo codec, String type, MediaCodecInfo.VideoCapabilities caps) {
            this.codec = codec;
            this.type = type;
            this.caps = caps;
        }
        boolean supports(String mime, int width, int height, double fps, int kbps) {
            if (!type.equalsIgnoreCase(mime)) return false;
            try {
                if (!caps.areSizeAndRateSupported(width, height, fps)) return false;
                var range = caps.getBitrateRange();
                return kbps == 0 || range == null || range.contains(Math.multiplyExact(kbps, 1000));
            } catch (RuntimeException vendorError) { return false; }
        }
    }

    private EncoderInventory(MediaCodecInfo[] codecs) {
        var all = new ArrayList<MediaCodecInfo>();
        var hardware = new ArrayList<Candidate>();
        for (var codec : codecs) {
            try {
                if (!codec.isEncoder()) continue;
                all.add(codec);
                if (!codec.isHardwareAccelerated() || codec.isSoftwareOnly()) continue;
                for (String type : codec.getSupportedTypes()) {
                    if (!AVC.equalsIgnoreCase(type) && !HEVC.equalsIgnoreCase(type) && !AV1.equalsIgnoreCase(type)) continue;
                    try {
                        var caps = codec.getCapabilitiesForType(type);
                        boolean surface = false;
                        for (int format : caps.colorFormats)
                            if (format == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) surface = true;
                        if (!surface || caps.getVideoCapabilities() == null) continue;
                        if (AV1.equalsIgnoreCase(type) && caps.profileLevels.length > 0) {
                            boolean main8 = false;
                            for (var level : caps.profileLevels)
                                if (level.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain8) main8 = true;
                            if (!main8) continue;
                        }
                        hardware.add(new Candidate(codec, type, caps.getVideoCapabilities()));
                    } catch (RuntimeException ignored) { /* one broken vendor MIME must not hide other encoders */ }
                }
            } catch (RuntimeException ignored) { /* continue probing */ }
        }
        encoders = List.copyOf(all);
        candidates = List.copyOf(hardware);
    }

    public static EncoderInventory current() {
        EncoderInventory snapshot = cached;
        if (snapshot != null) return snapshot;
        synchronized (EncoderInventory.class) {
            if (cached != null) return cached;
            try {
                snapshot = new EncoderInventory(new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos());
                if (!snapshot.encoders.isEmpty()) cached = snapshot;
                return snapshot;
            } catch (RuntimeException unavailable) {
                // Do not cache a transient media-service failure.
                return new EncoderInventory(new MediaCodecInfo[0]);
            }
        }
    }

    List<MediaCodecInfo> encoders() { return encoders; }

    List<MediaCodecInfo> hardware(String mime) {
        var result = new ArrayList<MediaCodecInfo>();
        for (var candidate : candidates)
            if (candidate.type.equalsIgnoreCase(mime)) result.add(candidate.codec);
        return result;
    }

    MediaCodecInfo preferred(String mime, int width, int height, double fps, int kbps) {
        for (var candidate : candidates)
            if (candidate.supports(mime, width, height, fps, kbps)) return candidate.codec;
        return null;
    }

    /** kbps == 0 is for enumerating size/rate envelopes before a bitrate is negotiated. */
    public boolean supports(String mime, int width, int height, double fps, int kbps) {
        return preferred(mime, width, height, fps, kbps) != null;
    }
}
