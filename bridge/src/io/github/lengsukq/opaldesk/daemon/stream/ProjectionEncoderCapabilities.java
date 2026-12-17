package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionCapabilities;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources.VideoProfile;
import io.github.lengsukq.opaldesk.daemon.sink.EncoderInventory;

/** Advertised modes and the actual hardware selector share the same inventory. */
final class ProjectionEncoderCapabilities implements ProjectionCapabilities {
    @FunctionalInterface interface Probe {
        boolean supports(String mime, int width, int height, double fps, int kbps);
    }
    private static final int POLICY_MAX_KBPS = 80_000;
    private final Probe probe;
    private final boolean available;
    private int maxW, maxH, maxFps, maxHevcPixels, fpsAtMaxSize;

    static ProjectionEncoderCapabilities detect() {
        return new ProjectionEncoderCapabilities(EncoderInventory.current()::supports);
    }

    ProjectionEncoderCapabilities(Probe probe) {
        this.probe = probe;
        boolean baseline = false;
        for (int[] mode : new int[][] {{960,540},{1280,720},{1920,1080},{2560,1440},{3840,2160}}) {
            for (int fps : new int[]{30,60,90,120}) {
                int w = mode[0], h = mode[1];
                boolean avc = probe.supports(EncoderInventory.AVC, w, h, fps, 0);
                boolean hevc = probe.supports(EncoderInventory.HEVC, w, h, fps, 0);
                if (avc && w <= 1920) baseline = true;
                if (avc || hevc) {
                    maxW = w;
                    maxH = h;
                    fpsAtMaxSize = fps;
                    maxFps = Math.max(maxFps, fps);
                }
                if (hevc) maxHevcPixels = Math.max(maxHevcPixels, w * h);
            }
        }
        available = baseline;
    }

    public boolean available() { return available; }

    @Override public boolean supports(VideoProfile profile) {
        if (profile == null || profile.bitrateKbps > POLICY_MAX_KBPS) return false;
        String mime = profile.codec == VideoProfile.H264 ? EncoderInventory.AVC :
                profile.codec == VideoProfile.AV1 ? EncoderInventory.AV1 : EncoderInventory.HEVC;
        return probe.supports(mime, profile.width, profile.height, profile.fps, profile.bitrateKbps);
    }

    // Sampled for display only. The protocol parser has independent safety bounds;
    // prepare() calls supports() on the actual profile including its bitrate.
    public int maxWidth() { return maxW; }
    public int maxHeight() { return maxH; }
    public int maxFps() { return maxFps; }
    int fpsAtMaxSize() { return fpsAtMaxSize; }
    public int maxBitrateKbps() { return POLICY_MAX_KBPS; }
    public boolean hevc() { return maxHevcPixels > 0; }
    public int hevcPixels() { return maxHevcPixels; }
}
