package io.github.lengsukq.opaldesk.daemon.stream;

import android.os.ParcelFileDescriptor;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;

import io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;

import io.github.lengsukq.opaldesk.daemon.util.Cleanup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class CastSessionControl {
    private CastSessionControl() {}

    static String gameStreamStateJson(OpalCastCompositorBridge self) {
        try {
            var result = new org.json.JSONObject();
            result.put("available", OfficialPluginRuntime.moonlightPackaged());
            result.put("enabled", self.gameStreamHost.isEnabled());
            result.put("active", self.gameStreamHost.active());
            result.put("playing", self.gameStreamHost.isPlaying());
            result.put("stats", self.gameStreamHost.stats());
            result.put("address", self.gameStreamHost.bindAddress());
            result.put("discovered", self.gameStreamHost.discovered());
            result.put("hevc", self.gameStreamHost.hevcPixels() > 0);
            var caps = self.gameStreamHost.capabilities();
            boolean available = caps != null && caps.available();
            result.put("maxWidth", available ? caps.maxWidth() : 0);
            result.put("maxHeight", available ? caps.maxHeight() : 0);
            result.put("maxFps", available ? caps.fpsAtMaxSize() : 0);
            var request = self.gameStreamHost.pending();
            if (request != null) {
                var pending = new org.json.JSONObject();
                pending.put("id", request.requestId);
                pending.put("peer", request.peer);
                pending.put("fingerprint", request.clientFingerprint);
                result.put("pending", pending);
            }
            var pins = new org.json.JSONArray();
            for (String pin : self.gameStreamHost.pins()) pins.put(pin);
            result.put("pins", pins);
            return result.toString();
        } catch (Exception ignored) { return "{}"; }
    }

    static String gameStreamCommand(OpalCastCompositorBridge self, int op, String id, String pin) {
        try {
            switch (op) {
                case 1: {
                    if (!OfficialPluginRuntime.moonlightPackaged()) {
                        System.err.println("OPALDESK_GAMESTREAM_ENABLE_FAILED plugin_unavailable");
                        return "plugin_unavailable";
                    }
                    if (self.gameStreamHost.active()) return self.gameStreamHost.isEnabled() ? "" : "session_busy";
                    GameStreamLanDiscovery.Endpoint endpoint = null;
                    for (int attempt = 0; attempt < 4 && endpoint == null; attempt++) {
                        endpoint = GameStreamLanDiscovery.selectEndpoint(self.services.context);
                        if (endpoint == null) android.os.SystemClock.sleep(150);
                    }
                    if (endpoint == null) {
                        System.err.println("OPALDESK_GAMESTREAM_ENABLE_FAILED lan_unavailable");
                        return "lan_unavailable";
                    }
                    boolean enabled = self.gameStreamHost.enable(endpoint.address, endpoint.prefix);
                    System.out.println("OPALDESK_GAMESTREAM_ENABLE_RESULT enabled=" + enabled
                            + " discovered=" + self.gameStreamHost.discovered());
                    return enabled ? "" : "unavailable";
                }
                case 2: self.gameStreamHost.disable(); return "";
                case 3: return self.gameStreamHost.approve(id, pin) ? "" : "expired";
                case 4: return self.gameStreamHost.reject(id) ? "" : "expired";
                case 5: return self.gameStreamHost.disconnect() ? "" : "unavailable";
                case 6: return self.gameStreamHost.revoke(id) ? "" : "unavailable";
                default: return "invalid";
            }
        } catch (Exception | LinkageError error) {
            System.err.println("OPALDESK_GAMESTREAM_COMMAND_FAILED op=" + op + " " + error.getClass().getSimpleName());
            return "unavailable";
        }
    }

    static boolean startProjection(OpalCastCompositorBridge self, Id id, long version, int width, int height, int fps,
                                   ParcelFileDescriptor media, ParcelFileDescriptor control) throws Exception {
        var provider = OfficialPluginRuntime.acquireProvider(id, version);
        var handedOff = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            var settings = OfficialPluginRuntime.settingValues(id.value);
            var profile = new ProjectionResources.VideoProfile(width, height, fps, 8000, ProjectionResources.VideoProfile.H264);
            String owner = "plugin/" + id.value;
            return Boolean.TRUE.equals(self.projectionSessions.launch(owner,
                    () -> self.reserveProjectionDesktop(false),
                    resources -> {
                        var session = provider.create(resources, profile, media, control, settings, ended -> {
                            self.projectionSessions.ended(owner, ended);
                            OfficialPluginRuntime.releaseProvider(id);
                        });
                        handedOff.set(session != null);
                        return session;
                    }, session -> { session.start(); return Boolean.TRUE; }));
        } finally {
            if (!handedOff.get()) OfficialPluginRuntime.releaseProvider(id);
        }
    }

    static ProjectionDesktopResources reserveProjectionDesktop(OpalCastCompositorBridge self, boolean allowDeviceAudio) {
        final var ownership = io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE;
        long desktopToken = ownership.reserveProjection();
        if (desktopToken == 0) return null;
        long lease = self.server.acquireProjectionLease();
        if (lease == 0) {
            ownership.releaseProjection(desktopToken);
            return null;
        }
        try {
            self.mediaDevices.stopAudio();
            ProjectionDesktopResources desktop = new ProjectionDesktopResources(self.server,self.services,self.config,self.sessionHandler,self.inputRouter,self.bridgeImeActiveSupplier,lease,desktopToken,self.compositor,self.inputBindingEngine);
            desktop.setTextCommitter(() -> self.directImeCommitter);
            desktop.bindAudioScope(allowDeviceAudio && self.config.getAudioRouteMode() == DaemonConfig.AUDIO_ROUTE_ALL_TO_DEX,
                    self.mediaDevices::collectDexAppUids);
            return desktop;
        } catch (RuntimeException failure) {
            self.server.releaseProjectionLease(lease);
            ownership.releaseProjection(desktopToken);
            throw failure;
        }
    }

    static void shutdown(OpalCastCompositorBridge self) {
        List<ActiveRemoteSession> openSessions;
        Set<Integer> closing;
        synchronized (self.sessionLifecycleLock) {
            if (self.shuttingDown) return;
            self.shuttingDown = true;
            closing = new HashSet<>(self.activeTransportSessionIds);
            self.activeTransportSessionIds.clear();
            openSessions = new ArrayList<>(self.sessions.values());
            self.sessions.clear();
            self.clipboardRoute.revokeLocked();
            self.desktopSessionId = -1;
            self.localHostTextFieldFocused = false;
        }
        Cleanup.run("fileManager", () -> self.fileManager.cancelAllPulls());
        Cleanup.run("hostShareOffers", () -> self.hostShareOffers.close());
        self.clipboardPollWorker.shutdownNow();
        self.catalogSubscribers.clear();
        self.catalogWorker.shutdownNow();
        synchronized (self.catalogRefreshLock) {
            self.pendingCatalogRequests.clear();
            self.catalogBroadcastPending = false;
            self.catalogRefreshQueued = false;
        }
        Cleanup.run("gameStreamHost", () -> self.gameStreamHost.close());
        Cleanup.run("projectionSessions", () -> self.projectionSessions.disconnect(3000));
        Cleanup.run("displayModeCoordinator", () -> self.displayModeCoordinator.unregisterMirrorDisplayListener());
        Cleanup.run("inputAdapter", () -> self.inputAdapter.shutdown());
        Cleanup.run("wifiCoordinator", () -> self.wifiCoordinator.shutdown());
        self.imeWorker.shutdownNow();
        self.textAndClipboardWorker.shutdownNow();
        // Queued file tasks must run their finally blocks to release admitted leases.
        self.fileIoWorker.shutdown();
        self.apkInstallWorker.shutdown();
        Cleanup.run("mediaDevices", () -> self.mediaDevices.shutdown());
        if (self.mouseRouter != null) Cleanup.run("mouseRouter", () -> self.mouseRouter.releaseToLocal());
        for (ActiveRemoteSession s : openSessions) {
            if (s != null) {
                synchronized (s.inputStateLock) { s.closed = true; }
                s.mediaQueue.close();
                Cleanup.run("inputAdapter", () -> self.inputAdapter.releaseSessionHeldInput(s, true));
                Cleanup.run("sessionHandler", () -> self.sessionHandler.closeSessionResources(s));
            }
        }
        Cleanup.run("inputBindingEngine", () -> self.inputBindingEngine.clearActiveHeldState());
        Cleanup.run("server", () -> self.server.shutdown());
        for (int id : closing) {
            io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE.finishRemoteDisconnect(id);
        }
    }

    static RemoteStatusSnapshot getStatusSnapshot(OpalCastCompositorBridge self) {
        RemoteStatusSnapshot base=self.wifiCoordinator.getStatusSnapshot();
        var g=self.projectionSessions.geometry();
        if(g==null)return base;
        // Keep OpalCast connected/sink semantics separate; publish the actual
        // negotiated Moonlight canvas via the existing status fields.
        return new RemoteStatusSnapshot(base.connected,base.sinkType,base.peerName,
                g.width,g.height,g.fps*100,base.bitrateKbps,base.wifiEnabled,base.wifiPort,
                base.certFingerprint,base.activeSessionPermanent,base.trustedCount,base.lanIp,
                g.displayId,base.usbTetherIp,base.usbTetherInterface,base.tlsBindScope,base.standalonePackagesCsv);
    }

    static void endDesktopCastByUser(OpalCastCompositorBridge self, int sessionId, int displayId) {
        ActiveRemoteSession target = self.sessions.get(sessionId);
        if (target == null || !target.isDesktopOn(displayId)) return;
        var display = target.vd;
        if (display == null) return;

        // Execute after any in-flight display transition. A replaced renderer/VirtualDisplay
        // cannot end the new stream, even if Android has reused its display ID.
        target.mediaQueue.submit(self.worker, () -> {
            if (self.desktopSessionId != sessionId || target.vd != display || !target.isDesktopOn(displayId)
                    || !DesktopOwnership.INSTANCE.isExpected(sessionId, 0, displayId)) return;
            var state = CastCompanionEvents.deviceState(self, target, "", null);
            if (self.server.endDesktopCastByUser(sessionId, state)) {
                synchronized (target.inputStateLock) { target.closed = true; }
                target.mediaQueue.close();
            }
        });
    }

    static void disconnectDesktopSession(OpalCastCompositorBridge self, String reason) {
        if ("helper_process_died".equals(reason)) {
            if (self.gameStreamHost.isEnabled()) System.out.println("OPALDESK_GAMESTREAM_DISABLED reason=helper_process_died");
            self.gameStreamHost.disable();
        }
        self.projectionSessions.disconnect(3000);
        int sid = self.desktopSessionId;
        if (sid > 0) {
            self.server.disconnectSession(sid, (reason != null && !reason.isEmpty()) ? reason : "desktop_teardown");
        }
    }

    static boolean hasAnyActiveSession(OpalCastCompositorBridge self) {
        if (self.projectionSessions.active()) return true;
        for (ActiveRemoteSession s : self.sessions.values()) {
            if (s != null && !s.closed && !s.companion) return true;
        }
        return false;
    }

    static boolean hasAnyRemoteImeRoutedSession(OpalCastCompositorBridge self) {
        boolean hostScreenOff = (self.services != null && self.services.isHostScreenOff());
        for (ActiveRemoteSession s : self.sessions.values()) {
            if (s == null || s.closed || s.companion) continue;
            if (s.standalone || !s.isMirror() || hostScreenOff) {
                return true;
            }
        }
        return false;
    }

    static Set<String> getActiveStandalonePackages(OpalCastCompositorBridge self) {
        Set<String> pkgs = new LinkedHashSet<>();
        for (ActiveRemoteSession s : self.sessions.values()) {
            if (s != null && !s.closed && s.standalone && s.appPackage != null && !s.appPackage.isEmpty()) {
                pkgs.add(s.appPackage);
            }
        }
        return pkgs;
    }

    static String getActiveStandalonePackagesCsv(OpalCastCompositorBridge self) {
        Set<String> pkgs = self.getActiveStandalonePackages();
        if (pkgs.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String pkg : pkgs) {
            if (sb.length() > 0) sb.append(',');
            sb.append(pkg);
        }
        return sb.toString();
    }

    static void syncRemoteDisplayImePolicies(OpalCastCompositorBridge self) {
        if (self.services == null || self.config == null) return;
        int mode = self.config.getDexImeDisplayMode();
        boolean muteHost = self.config.isMuteHostImeOnCast();
        boolean bridgeImeActive = self.isBridgeImeActive();
        boolean lockedSystemIme = ImeDisplayPolicyResolver.hasLockedSystemIme(self.config);
        for (ActiveRemoteSession s : new ArrayList<>(self.sessions.values())) {
            if (s == null || s.closed || s.companion || s.isMirror() || s.displayId <= 0) continue;
            int policy = ImeDisplayPolicyResolver.resolveRemoteOuterDisplayImePolicy(
                    mode, muteHost, s.vdTrusted, bridgeImeActive, lockedSystemIme);
            boolean ok = self.services.setDisplayImePolicy(s.displayId, policy);
            System.out.println("OPALDESK_REMOTE_VD_IME_POLICY sid=" + s.sessionId
                    + " displayId=" + s.displayId + " policy=" + policy
                    + " trusted=" + s.vdTrusted + " bridgeIme=" + bridgeImeActive + " ok=" + ok);
        }
    }

    static int getActiveDesktopDisplayId(OpalCastCompositorBridge self) {
        int projectionDisplay = self.projectionSessions.displayId();
        if (projectionDisplay > 0) return projectionDisplay;
        int sid = self.desktopSessionId;
        ActiveRemoteSession s = (sid > 0) ? self.sessions.get(sid) : null;
        return (s != null && !s.closed && !s.isMirror()) ? s.displayId : -1;
    }

    static float getActiveNativeFps(OpalCastCompositorBridge self) {
        var g=self.projectionSessions.geometry();
        if(g!=null)return g.fps;
        int sid = self.desktopSessionId;
        ActiveRemoteSession s = (sid > 0) ? self.sessions.get(sid) : null;
        return (s != null && !s.closed && s.requestedNativeFps > 0f) ? s.requestedNativeFps : 60f;
    }

    static void applyTargetFpsIfActive(OpalCastCompositorBridge self, int targetFps) {
        int sid = self.desktopSessionId;
        ActiveRemoteSession s = (sid > 0) ? self.sessions.get(sid) : null;
        if (s == null || s.closed) return;
        float nextFps = (targetFps > 0) ? (float) targetFps : s.requestedNativeFps;
        if (Math.abs(nextFps - s.fps) < 0.5f) return;
        self.reconfigureActiveDesktop(0, 0, nextFps);
    }

}
