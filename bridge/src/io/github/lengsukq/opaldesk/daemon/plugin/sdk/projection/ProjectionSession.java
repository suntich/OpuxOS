package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

/** Protocol-owned session; transport is implementation-specific. Host manages admission and teardown. */
public interface ProjectionSession extends AutoCloseable {
    boolean isPlaying();
    ProjectionResources.Geometry projectionGeometry();
    /** True only after queued buffers, input and host resources have been released.
     * A timeout retains exclusive ownership until drain completion is reported. */
    boolean awaitDrained(long millis);
    void syncAudioUids();
    /** Idempotent stop request, including after partially successful startup. */
    @Override void close();
}
