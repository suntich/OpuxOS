package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.util.Cleanup;
import io.github.lengsukq.opaldesk.daemon.util.SimpleJson;
import java.util.Map;
import java.util.function.IntSupplier;

/** Uses the bridge lifecycle lock for subscription changes and final delivery checks. */
final class RemoteClipboard {
    private final Object sessionLifecycleLock;
    private final Map<Integer, ActiveRemoteSession> sessions;
    private final IntSupplier desktopSessionId;
    private final RemoteStreamServer server;
    private final ClipboardSyncService clipboard;
    private volatile int companionClipboardSubscriber = -1;
    // Guarded by sessionLifecycleLock, used for acknowledgements and stale unsubscriptions.
    private String companionClipboardKey = "";
    // Only the poll worker reads/writes this; route changes are checked again before sending.
    private int lastClipboardPollOwner = -1;

    RemoteClipboard(Object lock, Map<Integer, ActiveRemoteSession> sessions, IntSupplier desktop,
            RemoteStreamServer server, ClipboardSyncService clipboard) {
        this.sessionLifecycleLock = lock;
        this.sessions = sessions;
        this.desktopSessionId = desktop;
        this.server = server;
        this.clipboard = clipboard;
    }

    void clearLocked(int sessionId) {
        if (companionClipboardSubscriber == sessionId) {
            companionClipboardSubscriber = -1;
            companionClipboardKey = "";
        }
    }

    void revokeLocked() {
        int previous = companionClipboardSubscriber;
        String key = companionClipboardKey;
        clearLocked(previous);
        if (previous >= 0) Cleanup.run("clipboard subscription", () -> sendClipboardSubscription(previous, false, key));
    }

    boolean canWriteClipboard(int sessionId, ActiveRemoteSession session, int mode) {
        return sessions.get(sessionId) == session && !session.closed
                && (mode == OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY
                    || (mode == OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY
                        && session.companion && clipboardPollOwner() == sessionId)
                    || (mode == OpalCastProtocol.TEXT_MODE_COMMIT_PASTE && !session.companion));
    }

    int clipboardPollOwner() {
        int desktop = desktopSessionId.getAsInt();
        ActiveRemoteSession main = sessions.get(desktop);
        if (main != null && !main.closed && !main.companion) return desktop;
        // A pop-out cast owns input even when there is no primary desktop.
        for (ActiveRemoteSession session : sessions.values()) if (!session.closed && !session.companion) return -1;
        int selected = companionClipboardSubscriber;
        ActiveRemoteSession session = sessions.get(selected);
        return session != null && !session.closed && session.companion ? selected : -1;
    }

    ClipboardSyncService.ClipboardHost clipboardTarget(int sessionId) {
        return new ClipboardSyncService.ClipboardHost() {
            public void sendClipboardPush(long seq, String text) { server.sendClipboardPush(sessionId, seq, text); }
            public void sendClipboardImagePush(long seq, byte[] png) { server.sendClipboardImagePush(sessionId, seq, png); }
        };
    }

    void pollOwnedClipboard() {
        try {
            int owner = clipboardPollOwner();
            ActiveRemoteSession session = sessions.get(owner);
            if (session == null || session.closed) { lastClipboardPollOwner = -1; return; }
            if (lastClipboardPollOwner != owner) {
                clipboard.primeClipboard(); lastClipboardPollOwner = owner; return;
            }
            clipboard.pollAndroidClipboardOnce(clipboardTarget(owner), () -> clipboardPollOwner() == owner && sessions.get(owner) == session, sessionLifecycleLock);
        } catch (RuntimeException e) { System.err.println("OPALDESK_CLIPBOARD_POLL_ERR: " + e.getClass().getSimpleName()); }
    }

    private void sendClipboardSubscription(int sessionId, boolean active, String key) {
        server.sendCompanionControlEvent(sessionId, new SimpleJson.ObjectBuilder()
                .put("action", "clipboard_subscription").put("active", active).put("key", key).build()
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    void updateClipboardSubscription(int sessionId, boolean enable, String key) {
        ActiveRemoteSession session;
        boolean subscribed = false;
        synchronized (sessionLifecycleLock) {
            session = sessions.get(sessionId);
            if (session == null || session.closed || !session.companion) return;
            int previous = companionClipboardSubscriber;
            String previousKey = companionClipboardKey;
            if (!enable) {
                if (previous == sessionId && (key.isEmpty() || key.equals(previousKey))) {
                    clearLocked(sessionId);
                }
            } else if (sessions.values().stream().noneMatch(v -> !v.closed && !v.companion)) {
                companionClipboardSubscriber = sessionId;
                companionClipboardKey = key;
                subscribed = true;
                if (previous >= 0 && previous != sessionId) sendClipboardSubscription(previous, false, previousKey);
            }
            sendClipboardSubscription(sessionId, subscribed, key);
        }
        if (subscribed && clipboardPollOwner() == sessionId)
            clipboard.pushCurrentClipboard(clipboardTarget(sessionId), () -> clipboardPollOwner() == sessionId, sessionLifecycleLock);
    }
}
