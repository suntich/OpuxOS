package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import io.github.lengsukq.opaldesk.daemon.geometry.WindowSnapGeometry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static io.github.lengsukq.opaldesk.daemon.contract.WindowContract.*;

/**
 * A single renderer may replay one automatic batch. All mutable state is under the scene lock.
 * Only successful allocations belong to the batch. An Android launch is attempted at most once,
 * after surface attachment, via the non-destructive launcher path.
 */
public final class WorkspaceReplayController {
    private final CompositorEngine engine;
    private long generation, highestTicket, autoGeneration;
    private Batch batch;

    WorkspaceReplayController(CompositorEngine engine) { this.engine = engine; }

    private static final class Batch {
        final long generation, ticket;
        final int width, height, dpi, initialFocus;
        final boolean hadWindows;
        final Set<Integer> members, created = new HashSet<>();
        boolean finished;

        Batch(CompositorEngine engine, long generation, long ticket, int width, int height, int dpi) {
            this.generation = generation;
            this.ticket = ticket;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.members = new HashSet<>(engine.sessionsById.keySet());
            this.hadWindows = !members.isEmpty();
            this.initialFocus = focused(engine);
        }

        boolean matches(long generation, long ticket) { return this.generation == generation && this.ticket == ticket; }

        boolean current(CompositorEngine engine) {
            return !finished && DesktopOwnership.INSTANCE.replayReady(generation)
                    && width == engine.config.getCanvasWidth() && height == engine.config.getCanvasHeight()
                    && dpi == engine.config.getCanvasDpi() && members.equals(engine.sessionsById.keySet())
                    && initialFocus == focused(engine);
        }

        private static int focused(CompositorEngine engine) {
            for (WindowSession window : engine.sessionsById.values()) if (window.focused) return window.windowId;
            return -1;
        }
    }

    static final class Reservation {
        final Batch batch;
        final String presentation;
        boolean issued;

        Reservation(Batch batch, String presentation) { this.batch = batch; this.presentation = presentation; }

        boolean transientFrame() {
            return PRES_STAGE_AREA.equals(presentation) || PRES_MULTITASK_AREA.equals(presentation);
        }

        void applyFrameLocked(CompositorEngine engine, WindowSession window, int l, int t, int r, int b) {
            if (transientFrame()) {
                window.multitaskFrame = PRES_MULTITASK_AREA.equals(presentation);
                engine.layoutManager.applyFrameUpdateLocked(engine.sessionsById.values(), window,
                        l, t, r, b, PRES_STAGE_AREA, new ArrayList<>());
            } else if (!PRES_FLOATING.equals(presentation)) {
                window.presentation = presentation;
                window.frame = WindowSnapGeometry.computeSnapFrame(presentation, batch.width, batch.height, batch.dpi,
                        engine.config.getDockReservedBottomDp(), engine.config.getTopBarReservedDp(),
                        engine.config.getDockReservedLeftDp(), engine.config.getDockReservedRightDp());
                int[] spec = engine.layoutManager.computeWindowSpecLocked(window.frame, false, window.pkg);
                window.contentWidth = spec[0];
                window.contentHeight = spec[1];
                window.contentDpi = spec[2];
            }
        }
    }

    public String snapshot(long generation) {
        synchronized (engine.lock) {
            return DesktopOwnership.INSTANCE.replayReady(generation) ? engine.toSceneJson() : null;
        }
    }

    private static boolean validPresentation(String value) {
        return PRES_FLOATING.equals(value) || PRES_MAXIMIZED.equals(value) || PRES_STAGE_AREA.equals(value)
                || PRES_MULTITASK_AREA.equals(value) || PRES_SNAP_LEFT.equals(value) || PRES_SNAP_RIGHT.equals(value)
                || PRES_SNAP_TL.equals(value) || PRES_SNAP_TR.equals(value) || PRES_SNAP_BL.equals(value) || PRES_SNAP_BR.equals(value);
    }

    public int create(long generation, long ticket, long seq, boolean first, boolean allowNonEmpty,
                      int width, int height, int dpi, String pkg, String cls, int user, int slot,
                      boolean independent, String presentation, int left, int top, int right, int bottom) {
        if (ticket <= 0 || seq <= 0 || PackagePolicy.isBlockedWindowPkg(pkg) || cls == null
                || !cls.isEmpty() && !PackagePolicy.isValidClassName(cls) || user < 0 || slot < 0 || slot > 9999
                || slot > 0 && !independent || !validPresentation(presentation) || width < 360 || height < 360
                || left >= right || top >= bottom || left < -width || top < -height
                || right > 2L * width || bottom > 2L * height || right <= 0 || bottom <= 0
                || left >= width || top >= height) return REPLAY_INVALID;
        synchronized (engine.lock) {
            if (!DesktopOwnership.INSTANCE.replayReady(generation) || seq != engine.stateSeq.get()
                    || width != engine.config.getCanvasWidth() || height != engine.config.getCanvasHeight()
                    || dpi != engine.config.getCanvasDpi()) return REPLAY_CHANGED;
            if (first) {
                if (this.generation == generation && ticket <= highestTicket) return REPLAY_CHANGED;
                if (!allowNonEmpty && (autoGeneration == generation || !engine.sessionsById.isEmpty()
                        || engine.vdPool.getActiveCount() != 0)) return REPLAY_CHANGED;
            } else if (batch == null || !batch.matches(generation, ticket) || !batch.current(engine)) return REPLAY_CHANGED;
            if (engine.findGeometrySlotLocked(pkg, user, slot) != null) return REPLAY_EXISTS;
            if (!capacityLocked()) return REPLAY_BUDGET;
            for (WindowSession other : engine.sessionsById.values()) {
                if (other.matchesApp(pkg, user) && (!independent || !other.independentTask ||
                        other.displayId <= 0 || other.taskId <= 0 || other.taskConfirmedDisplayId != other.displayId)) return REPLAY_CONFLICT;
            }
            if (first) {
                this.generation = generation;
                highestTicket = ticket;
                if (!allowNonEmpty) autoGeneration = generation;
                batch = new Batch(engine, generation, ticket, width, height, dpi);
            }
            int id = WindowSurfaceLifecycle.allocateLocked(engine, pkg, cls, user, left, top, right, bottom,
                    independent, false, slot, System.currentTimeMillis(), new Reservation(batch, presentation), null);
            if (id > 0) {
                batch.members.add(id);
                batch.created.add(id);
            }
            return id;
        }
    }

    private boolean capacityLocked() {
        int used = engine.vdPool.getActiveCount();
        for (WindowSession other : engine.sessionsById.values()) {
            if (other.displayId <= 0 && !other.isMinimized() && !other.isHibernated()) used++;
        }
        return engine.vdPool.getMemoryPressureLevel() < 2 &&
                used < Math.min(engine.vdPool.getSoftBudget(), engine.vdPool.getEffectiveMaxDisplays());
    }

    boolean canAttachLocked(WindowSession ws) {
        Reservation pending = ws.replay;
        if (pending.issued) return ws.displayId > 0 && engine.vdPool.getLease(ws.windowId) != null;
        return pending.batch == batch && batch.current(engine) && !ws.isMinimized() && !ws.isHibernated();
    }

    int attach(Reservation pending, int id, int display, long attachment) {
        WindowSession window;
        Map<Integer, Integer> siblings = new HashMap<>();
        synchronized (engine.lock) {
            window = engine.sessionsById.get(id);
            if (window == null || window.replay != pending || window.displayId != display) return -1;
            if (pending.issued) return display; // Rebinding a TextureView never repeats an accepted launch.
            for (WindowSession sibling : engine.sessionsById.values()) {
                if (sibling != window && sibling.matchesApp(window.pkg, window.userId)
                        && sibling.taskId > 0 && sibling.displayId > 0 && sibling.taskConfirmedDisplayId == sibling.displayId) {
                    siblings.put(sibling.taskId, sibling.displayId);
                }
            }
        }
        // Queries can block. Recheck the exact grant, display and surface after querying Android,
        // immediately before the only startActivity call; never hold the scene lock across Binder.
        boolean accepted = false;
        try {
            accepted = engine.runtimeBridge.launchReplayApp(window.pkg, window.activityClass,
                    window.userId, display, window.independentTask, siblings, () -> {
                        synchronized (engine.lock) {
                            if (window.replay != pending || pending.issued || window.surfaceGeneration != attachment ||
                                    window.displayId != display || window.taskId > 0 || !canAttachLocked(window) ||
                                    engine.vdPool.getMemoryPressureLevel() >= 2 ||
                                    engine.vdPool.getActiveCount() > engine.vdPool.getSoftBudget()) return false;
                            pending.issued = true;
                            return true;
                        }
                    });
        } catch (RuntimeException failure) {
            // An exception after dispatch does not establish failure. Never retry or tear down a possible task.
            if (pending.issued) return display;
        }
        if (!accepted) {
            synchronized (engine.lock) {
                if (window.surfaceGeneration != attachment || window.replay != pending) return -1;
                if (pending.issued) {
                    // Android may have received the request despite a failed Binder reply. Don't destroy its VD.
                    System.out.println("OPALDESK_REPLAY_UNCONFIRMED wid=" + id);
                    return display;
                }
            }
            discard(pending.batch.generation, pending.batch.ticket, id);
            System.out.println("OPALDESK_REPLAY_SKIPPED wid=" + id + " reason=unsafe_or_rejected");
            return -1;
        }
        return display; // Acknowledgement is not confirmation. The task reconciler must observe the actual task.
    }

    public boolean focus(long generation, long ticket, long seq, int id) {
        synchronized (engine.lock) {
            if (batch == null || !batch.matches(generation, ticket) || batch.hadWindows || !batch.current(engine)
                    || engine.stateSeq.get() != seq || !batch.created.contains(id)) return false;
            WindowSession window = engine.sessionsById.get(id);
            if (window == null || !window.isLive() || window.isMinimized() || window.taskId <= 0 ||
                    window.taskConfirmedDisplayId != window.displayId || !engine.attachedSurfaces.containsKey(id)) return false;
            batch.finished = true;
            engine.layoutManager.focusWindowLocked(engine.sessionsById.values(), window, System.currentTimeMillis());
            engine.markDirtyAndNotifyLocked();
            return true;
        }
    }

    /** Remove only this ticket's unlaunched reservation. Never use CLOSE, task removal or package force-stop. */
    public boolean discard(long generation, long ticket, int id) {
        int display;
        Object surface;
        synchronized (engine.lock) {
            WindowSession window = engine.sessionsById.get(id);
            if (window == null || window.replay == null || window.replay.issued || window.taskId > 0 ||
                    !window.replay.batch.matches(generation, ticket)) return false;
            window.replay.batch.members.remove(id);
            engine.sessionsById.remove(id);
            surface = engine.attachedSurfaces.remove(id);
            display = window.displayId;
            engine.markDirtyAndNotifyLocked();
        }
        if (display > 0) {
            engine.vdPool.releaseLease(id);
            engine.runtimeBridge.onDisplayReleased(display);
        }
        if (surface != null) engine.runtimeBridge.releaseSurfaceHandle(surface);
        return true;
    }

    public void cancel(long generation, long ticket) {
        ArrayList<Integer> reservations = new ArrayList<>();
        synchronized (engine.lock) {
            if (DesktopOwnership.INSTANCE.replayReady(generation)) {
                if (this.generation != generation) highestTicket = 0;
                this.generation = generation;
                highestTicket = Math.max(highestTicket, ticket); // A cancelled, delayed first request cannot reopen.
            }
            if (batch != null && batch.matches(generation, ticket)) batch.finished = true;
            for (WindowSession window : engine.sessionsById.values()) {
                if (window.replay != null && window.replay.batch.matches(generation, ticket)) reservations.add(window.windowId);
            }
        }
        for (int id : reservations) discard(generation, ticket, id);
    }

    void onRendererDetached() {
        Batch prior;
        synchronized (engine.lock) { prior = batch; }
        if (prior != null) cancel(prior.generation, prior.ticket);
    }
}
