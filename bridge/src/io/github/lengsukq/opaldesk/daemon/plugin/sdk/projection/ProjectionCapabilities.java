package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

/** Actual hardware surface encoder capabilities; no wire protocol SDP fields. */
public interface ProjectionCapabilities {
    boolean available();
    boolean supports(ProjectionResources.VideoProfile profile);
    int maxWidth();
    int maxHeight();
    int maxFps();
    int maxBitrateKbps();
    boolean hevc();
    int hevcPixels();
}
