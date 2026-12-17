package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;

/**
 * Immutable renderer snapshot for validating a live window under the scene lock.
 * Subclasses may add routing state, never override the checks or run callbacks under that lock.
 */
public abstract class RenderedWindowGeometry {
    public final int desktopDisplay, desktopWidth, desktopHeight;
    public final int windowId, displayId, taskId, width, height;
    public final String uniqueId;
    public final String presentation;
    public final IntRect frame, surface, safe;
    public final java.util.Map<Integer, IntRect> blockers;
    public final java.util.Map<Integer, Integer> layerOrders;
    public final java.util.Set<Integer> occludingIds;

    protected RenderedWindowGeometry(int desktopDisplay, int desktopWidth, int desktopHeight,
            int windowId, int displayId, int taskId, String uniqueId, int width, int height,
            String presentation, IntRect frame, IntRect surface, IntRect safe,
            java.util.Map<Integer, IntRect> blockers, java.util.Map<Integer, Integer> layerOrders,
            java.util.Set<Integer> occludingIds) {
        this.desktopDisplay = desktopDisplay; this.desktopWidth = desktopWidth; this.desktopHeight = desktopHeight;
        this.windowId = windowId; this.displayId = displayId; this.taskId = taskId;
        this.uniqueId = uniqueId; this.width = width; this.height = height;
        this.presentation = presentation; this.frame = frame; this.surface = surface; this.safe = safe;
        this.blockers = java.util.Collections.unmodifiableMap(new java.util.HashMap<>(blockers));
        this.layerOrders = java.util.Collections.unmodifiableMap(new java.util.HashMap<>(layerOrders));
        this.occludingIds = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(occludingIds));
    }

    public final boolean matchesLayer(int id, int rawZ) {
        return layerOrders.isEmpty() || java.util.Objects.equals(layerOrders.get(id), rawZ);
    }

    public final boolean validGeometry() {
        if (blockers.size() > 64 || blockers.containsKey(windowId)) return false;
        if (!blockers.keySet().containsAll(occludingIds)) return false;
        if (!layerOrders.isEmpty() && (layerOrders.size() != blockers.size() + 1
                || !layerOrders.containsKey(windowId) || !layerOrders.keySet().containsAll(blockers.keySet()))) return false;
        if (layerOrders.isEmpty() && !occludingIds.equals(blockers.keySet())) return false;
        for (IntRect r : blockers.values()) if (!withinDesktop(r)) return false;
        return desktopWidth > 1 && desktopHeight > 1 && width > 1 && height > 1 && presentation != null
                && withinDesktop(frame) && withinDesktop(surface) && withinDesktop(safe)
                && surface.left >= frame.left && surface.top >= frame.top
                && surface.right <= frame.right && surface.bottom <= frame.bottom;
    }

    private boolean withinDesktop(IntRect r) {
        return r != null && !r.isEmpty() && r.left >= 0 && r.top >= 0 && r.right <= desktopWidth && r.bottom <= desktopHeight;
    }
}
