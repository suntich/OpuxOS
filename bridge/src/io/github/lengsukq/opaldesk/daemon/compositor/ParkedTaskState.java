package io.github.lengsukq.opaldesk.daemon.compositor;

/** KEEP also covers incomplete task snapshots, which cannot establish that a window exited. */
public enum ParkedTaskState {
    KEEP, ON_HOST, EMPTY;

    static boolean isTaskMovedToHostDisplay(int currentTaskDisplayId, int windowVirtualDisplayId) {
        return windowVirtualDisplayId > 0 && currentTaskDisplayId == 0;
    }
}
