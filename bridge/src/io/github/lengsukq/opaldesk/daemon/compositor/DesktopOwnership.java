package io.github.lengsukq.opaldesk.daemon.compositor;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Daemon-wide admission and renderer handoff. Background transport connections are not leases. */
public final class DesktopOwnership {
    public static final DesktopOwnership INSTANCE = new DesktopOwnership();
    // Different daemon processes must not reuse delayed launch tokens.
    private long generation = java.util.concurrent.ThreadLocalRandom.current().nextLong(1L << 40, 1L << 60);
    private Object helper;
    private long helperGeneration;
    private boolean remoteRenderer;
    private int rendererDisplayId = -1;
    private int expectedRemoteDisplay = -1;
    private int expectedRemoteSession = -1;
    private boolean rendererReady;
    private int readyDisplayId = -1;
    private boolean physicalRendererReady;
    private int operations;
    private boolean draining, cleanupRunning, processCleanup;
    private final Map<Integer, RemoteLease> remote = new HashMap<>();
    private long projection;
    private long physicalLaunch, physicalDeadline;
    private int physicalDisplay = -1;

    private static final class RemoteLease {
        final boolean desktop;
        boolean setup = true, disconnected;
        RemoteLease(boolean desktop) { this.desktop = desktop; }
    }

    /** Same renderer lease that authorizes surfaces; never reuse a stale display ID. */
    public synchronized boolean beginDirectRemoteInput(int displayId, long token) {
        if (token == 0 || token != helperGeneration || helper == null || !remoteRenderer || !rendererReady
                || draining || processCleanup || rendererDisplayId != displayId || expectedRemoteDisplay != displayId) return false;
        operations++;
        return true;
    }

    public synchronized boolean mayLaunchPhysical() {
        expirePhysicalLaunch();
        return !processCleanup && physicalLaunch == 0 && operations == 0 && helper == null && remote.isEmpty() && projection == 0;
    }

    public synchronized long reservePhysicalLaunch(int displayId) {
        if (displayId <= 0 || !mayLaunchPhysical()) return 0;
        physicalDisplay = displayId;
        physicalDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        return physicalLaunch = ++generation;
    }

    public synchronized boolean canLaunchPhysical(long reservation, int displayId) {
        expirePhysicalLaunch();
        return !processCleanup && reservation > 0 && reservation == physicalLaunch && displayId == physicalDisplay;
    }

    public synchronized void cancelPhysicalLaunch(long reservation) {
        if (reservation > 0 && physicalLaunch == reservation) clearPhysicalLaunch();
    }

    private void expirePhysicalLaunch() {
        if (physicalLaunch != 0 && System.nanoTime() - physicalDeadline >= 0) clearPhysicalLaunch();
    }

    private void clearPhysicalLaunch() {
        physicalLaunch = 0;
        physicalDeadline = 0;
        physicalDisplay = -1;
        notifyAll();
    }

    public synchronized long acquireHelper(Object owner) { return acquireHelper(owner, 0, -1); }

    public synchronized long acquireHelper(Object owner, long reservation, int displayId) {
        expirePhysicalLaunch();
        if (processCleanup || owner == null || !remote.isEmpty() || projection != 0) return 0;
        if (helper == null && operations != 0) return 0;
        if (reservation != 0 && !canLaunchPhysical(reservation, displayId)) return 0;
        if (physicalLaunch != 0 && reservation != physicalLaunch) return 0;
        if (helper != null) return helper == owner && !remoteRenderer && !draining ? helperGeneration : 0;
        if (reservation != 0) clearPhysicalLaunch();
        return grant(owner, false, displayId > 0 ? displayId : -1);
    }

    private long grant(Object owner, boolean remote, int displayId) {
        helper = owner;
        remoteRenderer = remote;
        rendererDisplayId = displayId;
        rendererReady = false;
        physicalRendererReady = false;
        helperGeneration = ++generation;
        notifyAll();
        return helperGeneration;
    }

    public synchronized boolean expectRemoteDisplay(int sessionId, int displayId) {
        RemoteLease lease = remote.get(sessionId);
        if (processCleanup || displayId <= 0 || lease == null || lease.disconnected || sessionId < expectedRemoteSession) return false;
        if (expectedRemoteDisplay != displayId || expectedRemoteSession != sessionId) rendererReady = false;
        expectedRemoteDisplay = displayId;
        expectedRemoteSession = sessionId;
        notifyAll();
        return true;
    }

    public synchronized void invalidateRemoteDisplay(int sessionId, int displayId) {
        if (expectedRemoteSession == sessionId && expectedRemoteDisplay == displayId) {
            expectedRemoteDisplay = -1;
            rendererReady = false;
            notifyAll();
        }
    }

    /** Explicit console maintenance (clear saved windows) remains available when no session is running. */
    public synchronized boolean beginIdleMaintenance() {
        if (!mayLaunchPhysical()) return false;
        operations++;
        return true;
    }

    public synchronized boolean expectProjectionDisplay(long token, int displayId) {
        if (processCleanup || displayId <= 0 || token == 0 || projection != token) return false;
        if (expectedRemoteDisplay != displayId) rendererReady = false;
        expectedRemoteDisplay = displayId;
        notifyAll();
        return true;
    }

    public synchronized long acquireRemoteRenderer(Object owner, int displayId) {
        if (processCleanup || owner == null || displayId <= 0 || displayId != expectedRemoteDisplay
                || (remote.isEmpty() && projection == 0)) return 0;
        if (helper != null) return helper == owner && remoteRenderer && rendererDisplayId == displayId && !draining ? helperGeneration : 0;
        return grant(owner, true, displayId);
    }

    public synchronized boolean rendererReady(Object owner, long token) {
        return rendererReady(owner, token, -1);
    }

    public synchronized boolean rendererReady(Object owner, long token, int actualDisplayId) {
        if (!owns(owner, token) || draining || processCleanup
                || (remoteRenderer && rendererDisplayId != expectedRemoteDisplay)) return false;
        physicalRendererReady = !remoteRenderer && rendererDisplayId > 0 && actualDisplayId == rendererDisplayId;
        rendererReady = true;
        readyDisplayId = actualDisplayId;
        notifyAll();
        return true;
    }

    /** The Binder dispatcher has already checked the owner as well as the generation. */
    public synchronized boolean replayReady(long token) {
        return token > 0 && token == helperGeneration && helper != null && rendererReady
                && !draining && !processCleanup && (!remoteRenderer || rendererDisplayId == expectedRemoteDisplay);
    }

    /** A local fallback on Display 0, an in-flight launch or a draining renderer is not an extended desktop. */
    public synchronized int activePhysicalRendererDisplayId() {
        return helper != null && !remoteRenderer && !draining && !processCleanup && rendererReady && physicalRendererReady
                ? rendererDisplayId : -1;
    }

    private boolean owns(Object owner, long token) {
        return helper == owner && token != 0 && token == helperGeneration;
    }

    /** Wait only on session setup workers; no wait or extra RPC on the media path. */
    public synchronized boolean awaitRendererReady(int sessionId, long projectionToken, int displayId, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (isExpected(sessionId, projectionToken, displayId)) {
            if (helper != null && !draining && !processCleanup && remoteRenderer
                    && rendererDisplayId == displayId && rendererReady) return true;
            if (!awaitChange(deadline)) return false;
        }
        return false;
    }

    public synchronized boolean isExpected(int sessionId, long projectionToken, int displayId) {
        if (processCleanup || displayId != expectedRemoteDisplay) return false;
        if (projectionToken != 0) return projection == projectionToken;
        RemoteLease lease = remote.get(sessionId);
        return expectedRemoteSession == sessionId && lease != null && !lease.disconnected;
    }

    public synchronized long remoteDesktopRendererGeneration(int sessionId, int displayId) {
        RemoteLease lease = remote.get(sessionId);
        return lease != null && lease.desktop && !lease.disconnected && projection == 0 && displayId > 0
                && isExpected(sessionId, 0, displayId) && remoteRenderer && rendererDisplayId == displayId && readyDisplayId == displayId
                && replayReady(helperGeneration) ? helperGeneration : 0L;
    }

    /** Resolve the stream from the releasing renderer grant, not from arbitrary display or client IDs. */
    public synchronized int remoteDesktopSessionForExit(Object owner, long token, int displayId) {
        if (!owns(owner, token) || !remoteRenderer || !draining || !cleanupRunning || processCleanup
                || projection != 0 || displayId <= 0 || rendererDisplayId != displayId) return -1;
        RemoteLease lease = remote.get(expectedRemoteSession);
        return expectedRemoteDisplay == displayId && lease != null && lease.desktop && !lease.disconnected
                ? expectedRemoteSession : -1;
    }

    /** Reject new operations while draining; keep admission closed until daemon cleanup succeeds. */
    public boolean releaseConfirmed(Object owner, long token, Runnable cleanup) {
        synchronized (this) {
            if (token <= 0 || token > generation) return false;
            if (!owns(owner, token)) return true;
            draining = true;
            rendererReady = false;
            if (operations != 0 || cleanupRunning || processCleanup) return false;
            cleanupRunning = true;
        }
        boolean ok = false;
        try {
            cleanup.run();
            ok = true;
            return true;
        } finally {
            synchronized (this) {
                cleanupRunning = false;
                if (ok && owns(owner, token) && !processCleanup) clearRenderer();
                notifyAll();
            }
        }
    }

    /** Used by the single Helper process death hook, not by individual renderer binders. */
    public boolean cleanupDeadHelper(Runnable cleanup) {
        synchronized (this) {
            processCleanup = true;
            draining = true;
            rendererReady = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (operations != 0 || cleanupRunning) {
                if (!awaitChange(deadline)) return false;
            }
            cleanupRunning = true;
        }
        boolean ok = false;
        try {
            cleanup.run();
            ok = true;
            return true;
        } finally {
            synchronized (this) {
                cleanupRunning = false;
                if (ok) {
                    clearRenderer();
                    clearPhysicalLaunch();
                    processCleanup = false;
                }
                notifyAll();
            }
        }
    }

    private void clearRenderer() {
        helper = null;
        helperGeneration = 0;
        remoteRenderer = false;
        rendererDisplayId = -1;
        readyDisplayId = -1;
        rendererReady = false;
        physicalRendererReady = false;
        draining = false;
    }

    public synchronized boolean beginSurface(Object owner, long token, boolean attaching) {
        if (!owns(owner, token) || draining || processCleanup) return false;
        if (attaching && remoteRenderer && rendererDisplayId != expectedRemoteDisplay) return false;
        operations++;
        return true;
    }

    public synchronized void endSurface() {
        if (operations > 0) operations--;
        notifyAll();
    }

    public synchronized boolean reserveRemote(int id) { return reserveRemote(id, true); }

    public synchronized boolean reserveRemote(int id, boolean desktop) {
        expirePhysicalLaunch();
        if (processCleanup || physicalLaunch != 0 || (helper == null && operations != 0) || (helper != null && !remoteRenderer) || projection != 0 || remote.containsKey(id)) return false;
        remote.put(id, new RemoteLease(desktop));
        notifyAll();
        return true;
    }

    /** Desktop replacement waits for the previous desktop's transport/resource cleanup. */
    public synchronized boolean awaitRemotePredecessor(int id, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            RemoteLease lease = remote.get(id);
            if (processCleanup || lease == null || lease.disconnected) return false;
            if (!lease.desktop) return true;
            boolean older = false;
            for (Map.Entry<Integer, RemoteLease> entry : remote.entrySet()) {
                if (!entry.getValue().desktop || entry.getKey() == id) continue;
                if (entry.getKey() > id) return false;
                older = true;
            }
            if (!older) return true;
            if (!awaitChange(deadline)) return false;
        }
    }

    private boolean awaitChange(long deadline) {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) return false;
        try {
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Retain admission until setup and disconnect cleanup both finish. */
    public synchronized void finishRemoteSetup(int id) {
        RemoteLease lease = remote.get(id);
        if (lease == null) return;
        lease.setup = false;
        if (lease.disconnected) remote.remove(id);
        resetRemoteExpectationIfIdle();
        notifyAll();
    }

    public synchronized void finishRemoteDisconnect(int id) {
        RemoteLease lease = remote.get(id);
        if (lease == null) return;
        lease.disconnected = true;
        if (!lease.setup) remote.remove(id);
        if (expectedRemoteSession == id) {
            expectedRemoteDisplay = -1;
            rendererReady = false;
        }
        resetRemoteExpectationIfIdle();
        notifyAll();
    }

    private void resetRemoteExpectationIfIdle() {
        if (remote.isEmpty() && projection == 0) {
            expectedRemoteDisplay = -1;
            expectedRemoteSession = -1;
            rendererReady = false;
        }
    }

    public synchronized long reserveProjection() {
        if (!mayLaunchPhysical()) return 0;
        return projection = ++generation;
    }

    public synchronized void releaseProjection(long token) {
        if (projection != 0 && projection == token) {
            projection = 0;
            expectedRemoteDisplay = -1;
            rendererReady = false;
            notifyAll();
        }
    }
}
