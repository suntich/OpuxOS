package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.util.Cleanup;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One close-all batch. Only collect and claim run under the scene lock. */
final class WindowTeardown {
    private final VirtualDisplayPool pool;
    private final CompositorEngine.AppRuntimeBridge runtime;
    private final boolean removeTasks;
    private final List<Integer> displays = new ArrayList<>();
    private final Map<Integer, Integer> tasks = new LinkedHashMap<>();
    private final List<Object> surfaces = new ArrayList<>();
    private List<VirtualDisplayPool.Lease> leases;

    WindowTeardown(VirtualDisplayPool pool, CompositorEngine.AppRuntimeBridge runtime, boolean removeTasks) {
        this.pool = pool;
        this.runtime = runtime;
        this.removeTasks = removeTasks;
    }

    void collect(WindowSession window) {
        if (window.displayId > 0) {
            Cleanup.run("detach window", () -> pool.detachSurfaceOnly(window.windowId));
            displays.add(window.displayId);
        }
        if (removeTasks && window.taskId > 0) tasks.put(window.taskId, window.displayId);
    }

    void claim(Collection<Object> attached) {
        surfaces.addAll(attached);
        leases = pool.claimAll();
    }

    void release() {
        for (Object surface : surfaces) Cleanup.run("surface", () -> runtime.releaseSurfaceHandle(surface));
        for (int id : displays) Cleanup.run("display inset", () -> runtime.prepareDisplayRelease(id));
        if (removeTasks) {
            for (int id : displays) Cleanup.run("display tasks", () -> {
                List<Integer> ids = runtime.findAllTaskIdsOnDisplay(id);
                if (ids != null) for (Integer task : ids) if (task != null && task > 0) tasks.put(task, id);
            });
            tasks.forEach((id, display) -> Cleanup.run("window task", () -> runtime.removeTaskOnOwnedDisplay(id, display)));
        }
        pool.releaseClaimed(leases);
        for (int id : displays) Cleanup.run("display input", () -> runtime.onDisplayReleased(id));
    }
}
