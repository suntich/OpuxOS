package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

final class HeldKeyTarget {
    final int keyCode;
    final int windowId;
    final int displayId;
    final String uniqueId;
    final int width;
    final int height;
    final int taskId;

    HeldKeyTarget(int keyCode, int windowId, int displayId, String uniqueId, int width, int height, int taskId) {
        this.keyCode = keyCode;
        this.windowId = windowId;
        this.displayId = displayId;
        this.uniqueId = uniqueId != null ? uniqueId : "";
        this.width = width;
        this.height = height;
        this.taskId = taskId;
    }

    boolean matchesWindow(WindowSession ws) {
        return ws != null && ws.isLive() && ws.windowId == windowId && ws.displayId == displayId
                && (taskId < 0 || ws.taskId == taskId) && uniqueId.equals(ws.vdUniqueId == null ? "" : ws.vdUniqueId);
    }
}
