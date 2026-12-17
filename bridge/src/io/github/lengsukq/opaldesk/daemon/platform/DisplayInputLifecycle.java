package io.github.lengsukq.opaldesk.daemon.platform;

/** Display teardown and resize must invalidate input targeting the old display geometry. */
public interface DisplayInputLifecycle {
    void cancelMotionsForDisplay(int displayId);
    void releaseDisplayResources(int displayId);
}
