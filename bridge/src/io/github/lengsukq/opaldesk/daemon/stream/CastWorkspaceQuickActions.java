package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;

import java.util.LinkedHashSet;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One authenticated desktop, one bounded control job. No calls on the media or stream reader. */
final class CastWorkspaceQuickActions {
    private static final long REQUEST_INTERVAL_NS = TimeUnit.MILLISECONDS.toNanos(240L);
    private static final int RECENT_IDS = 64;
    private static final int MAX_BURST = 4;
    private final ThreadPoolExecutor commands = new ThreadPoolExecutor(
            0, 1, 15, TimeUnit.SECONDS, new SynchronousQueue<>(),
            runnable -> {
                Thread thread = new Thread(runnable, "OpalWorkspaceQuick");
                thread.setDaemon(true);
                return thread;
            });
    private final LinkedHashSet<String> recent = new LinkedHashSet<>();
    private volatile OpalCastCompositorBridge.WorkspaceQuickRenderer renderer;
    private ActiveRemoteSession owner;
    private long nextRefillNs;
    private int credits = MAX_BURST;

    void bind(OpalCastCompositorBridge.WorkspaceQuickRenderer value) { renderer = value; }
    void close() { renderer = null; commands.shutdownNow(); }

    synchronized void disconnect(ActiveRemoteSession session) {
        if (session != null && owner == session) {
            owner = null;
            recent.clear();
        }
    }

    long readyGeneration(OpalCastCompositorBridge bridge, ActiveRemoteSession session) {
        if (renderer == null || session == null || session.closed || session.companion || session.standalone
                || session.isMirror() || session.displayId <= 0 || bridge.desktopSessionId != session.sessionId
                || bridge.sessions.get(session.sessionId) != session) return 0L;
        return DesktopOwnership.INSTANCE.remoteDesktopRendererGeneration(session.sessionId, session.displayId);
    }

    void request(OpalCastCompositorBridge bridge, int sessionId, WorkspaceQuickRequest request) {
        if (request == null) return;
        ActiveRemoteSession session = bridge.sessions.get(sessionId);
        long generation = readyGeneration(bridge, session);
        if (generation == 0L || !admit(session, request.requestId)) return;
        int displayId = session.displayId;
        try {
            commands.execute(() -> dispatch(bridge, session, displayId, generation, request));
        } catch (RejectedExecutionException busy) {
            if (readyGeneration(bridge, session) == generation)
                CastCompanionEvents.pushWorkspaceQuickReply(bridge, session, WorkspaceQuickRequest.status(request.requestId, "busy"));
        }
    }

    private synchronized boolean admit(ActiveRemoteSession session, String requestId) {
        if (owner != session) {
            owner = session;
            nextRefillNs = 0L;
            credits = MAX_BURST;
            recent.clear();
        }
        long now = System.nanoTime();
        if (recent.contains(requestId)) return false;
        if (nextRefillNs == 0L || now - nextRefillNs >= 0L) {
            long gained = nextRefillNs == 0L ? MAX_BURST : 1 + (now - nextRefillNs) / REQUEST_INTERVAL_NS;
            credits = (int) Math.min(MAX_BURST, credits + gained);
            nextRefillNs = now + REQUEST_INTERVAL_NS;
        }
        if (credits == 0) return false;
        credits--;
        recent.add(requestId);
        if (recent.size() > RECENT_IDS) recent.remove(recent.iterator().next());
        return true;
    }

    private void dispatch(OpalCastCompositorBridge bridge, ActiveRemoteSession session, int displayId, long generation,
            WorkspaceQuickRequest request) {
        var current = renderer;
        if (current == null || readyGeneration(bridge, session) != generation || session.displayId != displayId) return;
        String response;
        try {
            response = current.request(session.sessionId, displayId, generation, request);
        } catch (RuntimeException failure) {
            System.err.println("OPALDESK_WORKSPACE_QUICK_REQUEST_FAILED " + failure.getClass().getSimpleName());
            response = null;
        }
        if (readyGeneration(bridge, session) != generation || session.displayId != displayId) return;
        CastCompanionEvents.pushWorkspaceQuickReply(bridge, session,
                response != null ? response : WorkspaceQuickRequest.status(request.requestId, "failed"));
    }
}
