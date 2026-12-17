package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.Display;

import io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

import io.github.lengsukq.opaldesk.daemon.util.Cleanup;

import java.util.concurrent.ExecutorService;

import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge.DirectImeTextCommitter;

final class CastSessionEvents {
    private CastSessionEvents() {}

    static void onSessionConnected(OpalCastCompositorBridge self,
            int sessionId, int sinkType, String clientId, String clientName, OpalCastProtocol.HelloMsg hello) {
        final boolean desktopAdmission = hello == null || (!hello.isCompanion() && !hello.isAppCatalog());
        final var ownership = io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE;
        if (desktopAdmission && !ownership.reserveRemote(sessionId, hello == null || !hello.isStandaloneApp())) {
            System.out.println("OPALDESK_DESKTOP_ADMISSION_DENIED remote sid=" + sessionId);
            self.server.disconnectSession(sessionId, "desktop_session_busy");
            return;
        }
        // Setup runs synchronously on the transport reader, before any business frames.
        try {
            boolean stopped;
            synchronized (self.sessionLifecycleLock) {
                stopped = self.shuttingDown;
                if (!stopped) self.activeTransportSessionIds.add(sessionId);
            }
            if (stopped) {
                if (desktopAdmission) ownership.finishRemoteDisconnect(sessionId);
                throw new IllegalStateException("Daemon shutting down");
            }
            // Keep the authenticated transport available to onListApps, but a pure
            // catalog subscription does not claim a display or own Wi-Fi state.
            if (hello != null && hello.isAppCatalog()) return;
            if (hello == null || !hello.isCompanion()) self.wifiCoordinator.onSessionConnected();
            if (!self.server.beginOpalCastSetup(sessionId)) return;
            try {
                if (desktopAdmission && !ownership.awaitRemotePredecessor(sessionId, 8000)) {
                    self.server.disconnectSession(sessionId, "desktop_handoff_timeout");
                    return;
                }
                self.sessionHandler.setupSession(sessionId, sinkType, hello);
            } finally {
                self.server.finishOpalCastSetup(sessionId);
            }
        } finally {
            if (desktopAdmission) ownership.finishRemoteSetup(sessionId);
        }
    }

    static void onSessionDisconnected(OpalCastCompositorBridge self, int sessionId, int sinkType, String sessionRole, String reason) {
        Cleanup.run("fileManager", () -> self.fileManager.disconnectPulls(sessionId));
        Cleanup.run("hostShareOffers", () -> self.hostShareOffers.disconnect(sessionId));
        ActiveRemoteSession s;
        boolean wasDesktop;
        boolean noSessionsRemain;
        synchronized (self.sessionLifecycleLock) {
            // A transport rejected before admission must not run desktop/global cleanup.
            if (!self.activeTransportSessionIds.remove(sessionId) && !self.sessions.containsKey(sessionId)) return;
            self.catalogSubscribers.remove(sessionId);
            synchronized (self.catalogRefreshLock) {
                self.pendingCatalogRequests.remove(sessionId);
            }
            // Closing the picker must never clear held input, wake the host, or
            // tear down another owner's projection/network state.
            if (OpalCastProtocol.SESSION_ROLE_APP_CATALOG.equalsIgnoreCase(sessionRole)) return;
            s = self.sessions.remove(sessionId);
            self.clipboardRoute.clearLocked(sessionId);
            wasDesktop = (sessionId == self.desktopSessionId);
            if (wasDesktop) {
                self.desktopSessionId = -1;
                self.localHostTextFieldFocused = false;
            }
            noSessionsRemain = self.sessions.isEmpty();
        }
        boolean wasCompanion = (s != null && s.companion)
                || OpalCastProtocol.SESSION_ROLE_COMPANION.equalsIgnoreCase(sessionRole);
        self.workspaceQuick.disconnect(s);
        if (s != null) {
            synchronized (s.inputStateLock) { s.closed = true; }
            s.mediaQueue.close();
            Cleanup.run("held input", () -> self.inputAdapter.releaseSessionHeldInput(s, noSessionsRemain));
        }
        try {
            Cleanup.run("media devices", () -> self.mediaDevices.onSessionDisconnected(sessionId));
            if (wasDesktop) {
                Cleanup.run("mirror listener", self.displayModeCoordinator::unregisterMirrorDisplayListener);
                if (self.mouseRouter != null) Cleanup.run("mouse route", self.mouseRouter::releaseToLocal);
                self.restoreHostPower();
            }
            if (s != null) Cleanup.run("session resources", () -> self.sessionHandler.closeSessionResources(s));
            if (s != null && !wasCompanion) {
                final boolean wasStandalone = s.standalone;
                Cleanup.run("audio reconciliation", () -> self.worker.execute(() -> {
                    self.mediaDevices.reconcileAudioOwner();
                    if (wasStandalone) self.onCompositorWindowsChanged();
                }));
            }
            if (noSessionsRemain && self.sessions.isEmpty()) {
                Cleanup.run("input bindings", self.inputBindingEngine::clearActiveHeldState);
            }
            if (!self.hasAnyActiveSession()) {
                if (!wasDesktop) self.restoreHostPower();
                Cleanup.run("wireless sessions", self.wifiCoordinator::onAllSessionsDisconnected);
            }
        } finally {
            // Keep admission closed until session cleanup and global resets finish.
            io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE.finishRemoteDisconnect(sessionId);
            if (!wasCompanion) self.notifyRemoteStateChanged();
        }
    }

    static void onResizeConfig(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.ResizeConfig cfg) {
        ActiveRemoteSession s = self.sessions.get(sessionId);
        if (s == null || s.companion || cfg == null) return;
        s.mediaQueue.submit(self.worker, () -> self.displayModeCoordinator.reconfigureSession(s, cfg));
    }

    static void onTextEvent(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.TextEventMsg msg) {
        if (msg == null) return;
        ExecutorService target = msg.mode == OpalCastProtocol.TEXT_MODE_COMMIT_PASTE ? self.imeWorker : self.textAndClipboardWorker;
        target.execute(() -> {
            ActiveRemoteSession s = self.sessions.get(sessionId);
            if (s == null || s.closed) return;
            if (msg.mode == OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY && (!s.companion || self.clipboardRoute.clipboardPollOwner() != sessionId)) return;
            if (s.companion && msg.mode != OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY && msg.mode != OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY) return;
            if (!s.companion && msg.mode == OpalCastProtocol.TEXT_MODE_COMMIT_PASTE
                    && msg.text != null && !msg.text.isEmpty()
                    && self.tryDirectImeCommitForSession(s, msg.text)) {
                return;
            }
            if (msg.mode == OpalCastProtocol.TEXT_MODE_COMMIT_PASTE) {
                self.clipboard.pasteText(msg.text, () -> { if (self.clipboardRoute.canWriteClipboard(sessionId, s, msg.mode)) self.sessionHandler.triggerPasteKey(s); },
                        () -> self.clipboardRoute.canWriteClipboard(sessionId, s, msg.mode), self.sessionLifecycleLock);
            } else if (msg.mode == OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY || msg.mode == OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY) {
                self.clipboard.writeText(msg.text, () -> self.clipboardRoute.canWriteClipboard(sessionId, s, msg.mode), self.sessionLifecycleLock);
            }
        });
    }

    static boolean tryDirectImeCommitForSession(OpalCastCompositorBridge self, ActiveRemoteSession s, String text) {
        DirectImeTextCommitter committer = self.directImeCommitter;
        if (committer == null) return false;
        if (s.standalone) {
            return s.displayId > 0 && committer.tryCommitText(text, s.displayId, s.appPackage, true);
        }
        if (s.isMirror()) {
            if (self.services == null || !self.services.isHostScreenOff()) return false;
            return committer.tryCommitText(text, Display.DEFAULT_DISPLAY, "", false);
        }
        if (self.localHostTextFieldFocused) {
            return committer.tryCommitText(text, s.displayId, BridgeBuildConfig.HELPER_PACKAGE, false);
        }
        WindowSession focused = (self.compositor != null) ? self.compositor.getFocusedLiveWindow() : null;
        if (focused != null && focused.isLive() && focused.displayId > 0) {
            return committer.tryCommitText(text, focused.displayId, focused.pkg, true);
        }
        return s.displayId > 0 && committer.tryCommitText(text, s.displayId, "", false);
    }

    static void onImageClipboardEvent(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.ImageClipboardEventMsg msg) {
        if (msg == null) return;
        ExecutorService target = msg.mode == OpalCastProtocol.TEXT_MODE_COMMIT_PASTE ? self.imeWorker : self.textAndClipboardWorker;
        target.execute(() -> {
            ActiveRemoteSession s = self.sessions.get(sessionId);
            if (s != null && !s.closed) {
                if (msg.mode == OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY && (!s.companion || self.clipboardRoute.clipboardPollOwner() != sessionId)) return;
                if (s.companion && msg.mode != OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY && msg.mode != OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY) return;
                if (msg.mode != OpalCastProtocol.TEXT_MODE_COMMIT_PASTE && msg.mode != OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY && msg.mode != OpalCastProtocol.TEXT_MODE_AUTO_CLIPBOARD_ONLY) return;
                if (self.clipboard.writeImage(msg.pngData, () -> self.clipboardRoute.canWriteClipboard(sessionId, s, msg.mode), self.sessionLifecycleLock)
                        && msg.mode == OpalCastProtocol.TEXT_MODE_COMMIT_PASTE) {
                    android.os.SystemClock.sleep(40L);
                    self.sessionHandler.triggerPasteKey(s);
                }
            }
        });
    }

}
