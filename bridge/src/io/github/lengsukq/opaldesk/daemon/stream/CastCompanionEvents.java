package io.github.lengsukq.opaldesk.daemon.stream;

import android.os.ParcelFileDescriptor;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.sink.RemoteStreamSink;

import io.github.lengsukq.opaldesk.daemon.util.SimpleJson;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge.MediaActionConsumer;
import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge.resolveMaxBitrateKbpsForSink;

final class CastCompanionEvents {
    private CastCompanionEvents() {}

    static void onMediaStateSyncedFromHelper(OpalCastCompositorBridge self, String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) return;
        self.worker.execute(() -> {
            try {
                OpalCastProtocol.MediaStateMsg msg =
                        OpalCastProtocol.decodeMediaState(rawJson.getBytes(StandardCharsets.UTF_8));
                byte[] normalized = OpalCastProtocol.encodeMediaState(msg);
                self.lastMediaStatePayload = normalized;
                self.server.broadcastMediaState(normalized);
            } catch (OpalCastProtocol.ProtocolException | RuntimeException e) {
                System.err.println("OPALDESK_MEDIA_SYNC_WARN: " + e.getMessage());
            }
        });
    }

    static void refreshHostTopAppIfChanged(OpalCastCompositorBridge self) {
        if (!self.hasDesktopOrCompanionSession()) return;
        if (!self.appCatalog.refreshHostTopAppIfChanged()) return;
        for (int sid : self.server.getDesktopAndCompanionSessionIds()) {
            ActiveRemoteSession s = self.sessions.get(sid);
            if (s != null && !s.closed) self.pushDeviceState(s);
        }
    }

    static void pushCachedCompanionSnapshotsToSession(OpalCastCompositorBridge self, int sessionId, boolean requestSyncIfEmpty) {
        if (requestSyncIfEmpty) {
            self.notificationRelay.pushInitialSnapshotOrRequestSync(sessionId);
        } else {
            self.notificationRelay.pushCachedSnapshotToSession(sessionId);
        }
        self.pushCachedMediaStateOnly(sessionId);
        self.callRelay.pushCachedCallStateToSession(sessionId, true);
    }

    static void onListApps(OpalCastCompositorBridge self, int sessionId) {
        synchronized (self.sessionLifecycleLock) {
            if (!self.activeTransportSessionIds.contains(sessionId)) return;
            self.catalogSubscribers.add(sessionId);
            synchronized (self.catalogRefreshLock) {
                self.pendingCatalogRequests.add(sessionId);
                self.scheduleCatalogRefreshLocked(0);
            }
        }
    }

    static void onAppCatalogChanged(OpalCastCompositorBridge self, String pkg) {
        self.appCatalog.invalidateHostAppLabel(pkg);
        synchronized (self.catalogRefreshLock) {
            if (self.catalogWorker.isShutdown() || self.catalogSubscribers.isEmpty()) return;
            self.catalogBroadcastPending = true;
            self.scheduleCatalogRefreshLocked(350);
        }
    }

    static void scheduleCatalogRefreshLocked(OpalCastCompositorBridge self, long delayMs) {
        if (self.catalogRefreshQueued || self.catalogWorker.isShutdown()) return;
        self.catalogRefreshQueued = true;
        try {
            self.catalogWorker.schedule(self::drainCatalogRefresh, delayMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            self.catalogRefreshQueued = false;
        }
    }

    static void drainCatalogRefresh(OpalCastCompositorBridge self) {
        Set<Integer> recipients;
        synchronized (self.catalogRefreshLock) {
            self.catalogRefreshQueued = false;
            recipients = new HashSet<>(self.pendingCatalogRequests);
            self.pendingCatalogRequests.clear();
            if (self.catalogBroadcastPending) recipients.addAll(self.catalogSubscribers);
            self.catalogBroadcastPending = false;
        }
        recipients.retainAll(self.catalogSubscribers);
        if (recipients.isEmpty()) return;
        OpalCastProtocol.AppListMsg list = new OpalCastProtocol.AppListMsg(self.appCatalog.queryInstalledApps());
        for (int sid : recipients) {
            if (self.catalogSubscribers.contains(sid)) self.server.sendAppList(sid, list);
        }
    }

    static void onWindowAction(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.WindowActionMsg msg) {
        if (msg == null || msg.action.isEmpty()) return;
        String act = msg.action.toLowerCase(Locale.ROOT);
        if ("launch".equals(act) || "focus".equals(act) || "open".equals(act)) {
            if (!msg.pkg.isEmpty()) {
                self.compositor.openOrFocusWindow(msg.pkg, msg.cls, msg.userId, 0, 0, 0, 0);
            }
        } else if ("close_all".equals(act)) {
            self.compositor.closeAllWindows(true);
        } else {
            self.inputAdapter.executeInputBindingAction(act, self.sessions.get(sessionId));
        }
    }

    static void onNotificationAction(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.NotificationActionMsg msg) {
        if (msg == null || msg.op.isEmpty()) return;
        String op = msg.op.toLowerCase(Locale.ROOT);
        if ("clipboard_subscribe".equals(op) || "clipboard_unsubscribe".equals(op)) {
            if (msg.key.length() <= 64) self.textAndClipboardWorker.execute(() -> self.clipboardRoute.updateClipboardSubscription(sessionId, "clipboard_subscribe".equals(op), msg.key));
            return;
        }
        if ("share_ready".equals(op)) {
            ActiveRemoteSession s = self.sessions.get(sessionId);
            String name = self.server.companionPeerName(sessionId);
            if (s != null && !s.closed && s.companion && name != null) {
                self.hostShareOffers.register(sessionId, name);
                if (s.closed || self.server.companionPeerName(sessionId) == null) self.hostShareOffers.disconnect(sessionId);
            }
            return;
        }
        if ("share_done".equals(op) || "share_reject".equals(op)) {
            self.hostShareOffers.remove(sessionId, msg.key);
            return;
        }
        if ("share_open_link".equals(op)) {
            String url = SharedWebLink.validated(msg.replyText);
            ActiveRemoteSession s = self.sessions.get(sessionId);
            if (url != null && s != null && !s.closed && s.companion && self.hostShareOffers.allowRemoteLink(sessionId)) {
                self.worker.execute(() -> {
                    if (self.sessions.get(sessionId) != s || s.closed || !self.hostShareOffers.remoteLinksAllowed(sessionId)) { self.sendLinkResult(sessionId, msg.key, false); return; }
                    android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            .addCategory(android.content.Intent.CATEGORY_BROWSABLE).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    boolean opened = false;
                    try { opened = self.services.startActivityAsShell(intent, null); } catch (RuntimeException ignored) { }
                    self.sendLinkResult(sessionId, msg.key, opened);
                });
            } else self.sendLinkResult(sessionId, msg.key, false);
            return;
        }
        if ("clipboard_sync".equals(op)) {
            self.textAndClipboardWorker.execute(() -> {
                ActiveRemoteSession s = self.sessions.get(sessionId);
                if (s != null && !s.closed) self.clipboard.pushCurrentClipboard(self.clipboardRoute.clipboardTarget(sessionId), () -> self.sessions.get(sessionId) == s && !s.closed, self.sessionLifecycleLock);
            });
            return;
        }
        if ("device_status".equals(op)) {
            self.worker.execute(() -> {
                ActiveRemoteSession s = self.sessions.get(sessionId);
                if (s != null && !s.closed && s.companion) self.pushDeviceState(s);
            });
            return;
        }
        self.server.markSessionCompanionEventsSubscribed(sessionId);
        self.worker.execute(() -> {
            self.notificationRelay.handleRemoteAction(sessionId, msg);
            if ("sync".equals(op)) {
                self.pushCachedMediaStateOnly(sessionId);
                self.callRelay.pushCachedCallStateToSession(sessionId, true);
            }
        });
    }

    static void onMediaAction(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.MediaActionMsg msg) {
        if (msg == null || msg.op.isEmpty()) return;
        if (self.server.markSessionCompanionEventsSubscribed(sessionId)) {
            self.worker.execute(() -> self.pushCachedMediaStateOnly(sessionId));
        }
        MediaActionConsumer mac = self.mediaActionConsumer;
        if (mac != null) mac.accept(msg.op.toLowerCase(Locale.ROOT), msg.positionMs);
    }

    static void sendLinkResult(OpalCastCompositorBridge self, int sessionId, String key, boolean opened) {
        if (key == null || key.length() > 64) return;
        self.server.sendCompanionControlEvent(sessionId, new SimpleJson.ObjectBuilder().put("action", "link_result")
                .put("key", key).put("opened", opened).build().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static boolean offerHostLink(OpalCastCompositorBridge self, String target, String url) {
        HostShareOffers.Offer offer = self.hostShareOffers.createLink(target, url);
        if (offer == null) return false;
        boolean sent = false;
        try {
            sent = self.server.sendCompanionControlEvent(offer.session, offer.json().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return sent;
        } finally { if (!sent) self.hostShareOffers.remove(offer.session, offer.id); }
    }

    static boolean offerHostFile(OpalCastCompositorBridge self, String target, String name, android.os.ParcelFileDescriptor descriptor) {
        if (descriptor == null || !HostShareOffers.validName(name)) return false;
        android.os.ParcelFileDescriptor retained = null;
        HostShareOffers.Offer published = null;
        try {
            java.io.FileDescriptor fd = descriptor.getFileDescriptor();
            android.system.StructStat stat = android.system.Os.fstat(fd);
            int mode = android.system.Os.fcntlInt(fd, android.system.OsConstants.F_GETFL, 0);
            if (!android.system.OsConstants.S_ISREG(stat.st_mode)
                    || (mode & android.system.OsConstants.O_ACCMODE) != android.system.OsConstants.O_RDONLY
                    || stat.st_size < 0 || stat.st_size > HostShareOffers.MAX_FILE) return false;
            retained = android.os.ParcelFileDescriptor.dup(fd);
            final android.os.ParcelFileDescriptor owned = retained;
            HostShareOffers.Offer offer = self.hostShareOffers.create(target, name, stat.st_size, new HostShareOffers.Source() {
                @Override public java.io.InputStream open() throws java.io.IOException {
                    android.os.ParcelFileDescriptor copy = android.os.ParcelFileDescriptor.dup(owned.getFileDescriptor());
                    android.os.ParcelFileDescriptor.AutoCloseInputStream input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(copy);
                    try { input.getChannel().position(0); return input; }
                    catch (java.io.IOException | RuntimeException e) { input.close(); throw e; }
                }
                @Override public void close() throws java.io.IOException { owned.close(); }
            });
            if (offer == null) return false;
            published = offer;
            retained = null; // Registry now owns the descriptor.
            if (self.server.sendCompanionControlEvent(offer.session, offer.json().getBytes(java.nio.charset.StandardCharsets.UTF_8))) return true;
            self.hostShareOffers.remove(offer.session, offer.id);
        } catch (Exception e) {
            if (published != null) self.hostShareOffers.remove(published.session, published.id);
            System.err.println("OPALDESK_HOST_SHARE_REJECTED " + e.getClass().getSimpleName());
        } finally {
            if (retained != null) try { retained.close(); } catch (java.io.IOException ignored) { }
        }
        return false;
    }

    static void onApkInstallRequest(OpalCastCompositorBridge self, int sessionId, OpalCastProtocol.ApkInstallRequestMsg msg) {
        ActiveRemoteSession s = self.sessions.get(sessionId);
        if (s == null || s.closed || msg == null) return;
        self.apkInstallWorker.execute(() -> self.apkInstaller.install(
                msg, status -> { if (!s.closed) self.server.sendApkInstallStatus(sessionId, status); }));
    }

    static int resolveSessionBitrateKbps(
            int requestedBitrateKbps, int w, int h, float fps, int codecPref, int sinkType) {
        return DisplayGeometryUtil.resolveSessionBitrateKbps(
                requestedBitrateKbps, w, h, fps,
                codecPref != RemoteStreamSink.CODEC_PREF_H264,
                resolveMaxBitrateKbpsForSink(sinkType));
    }

    static void onCompositorWindowsChanged(OpalCastCompositorBridge self) {
        self.projectionSessions.syncAudioUids();
        self.mediaDevices.syncSplitAudioUidsIfActive();
        int deskSid = self.desktopSessionId;
        if (deskSid > 0) {
            ActiveRemoteSession s = self.sessions.get(deskSid);
            if (s != null && !s.closed && !s.standalone && !s.isMirror()) {
                String fsTitle = self.compositor.getFullscreenWindowTitle();
                if (!fsTitle.equals(s.lastPushedFullscreenTitle)) self.pushDeviceState(s);
            }
        }
    }

    static void pushDeviceState(OpalCastCompositorBridge self, ActiveRemoteSession s) {
        boolean mirror = s.isMirror();
        String fsTitle = (s.standalone || s.companion || mirror) ? "" : self.compositor.getFullscreenWindowTitle();
        s.lastPushedFullscreenTitle = fsTitle;
        CompanionDeviceStatus status = s.companion ? CompanionDeviceStatus.cached(self.services.context) : null;
        self.server.sendDeviceState(s.sessionId, deviceState(self, s, fsTitle, status), status,
                self.workspaceQuick.readyGeneration(self, s) > 0L, null);
    }

    static void pushWorkspaceQuickReply(OpalCastCompositorBridge self, ActiveRemoteSession s, String reply) {
        if (s.closed || self.workspaceQuick.readyGeneration(self, s) <= 0L) return;
        self.server.sendDeviceState(s.sessionId, deviceState(self, s, self.compositor.getFullscreenWindowTitle(), null),
                null, true, reply);
    }

    static OpalCastProtocol.DeviceState deviceState(
            OpalCastCompositorBridge self, ActiveRemoteSession s, String fsTitle, CompanionDeviceStatus status) {
        boolean mirror = s.isMirror();
        boolean sessionAudioActive = !s.companion && s.audioRequested
                && self.mediaDevices.isAudioActiveForSession(s.sessionId);
        return new OpalCastProtocol.DeviceState(
                self.server.getDeviceName(), s.sinkType, s.displayMode, s.width, s.height, s.dpi, s.fps,
                mirror ? s.mirrorRotation : 0, s.bitrateKbps, status == null ? -1 : status.batteryPct, self.services.isHostScreenOff(),
                sessionAudioActive, self.inputRouter.getLastInjectStatus(), false, 0,
                s.companion ? "COMPANION" : (mirror ? "MIRROR" : "DEX"),
                "", "", Collections.emptyList(), Collections.emptyList(), fsTitle,
                self.appCatalog.getHostTopAppPackage(), self.appCatalog.getHostTopAppLabel());
    }

}
