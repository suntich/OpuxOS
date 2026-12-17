package io.github.lengsukq.opaldesk.daemon.stream;

import android.os.ParcelFileDescriptor;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import android.os.Build;
import android.view.Display;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseRouter;
import io.github.lengsukq.opaldesk.daemon.input.InputBindingEngine;
import io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidDisplayDriver;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;
import io.github.lengsukq.opaldesk.daemon.platform.HotspotController;
import io.github.lengsukq.opaldesk.daemon.security.PairingApprovalCoordinator;
import io.github.lengsukq.opaldesk.daemon.security.TrustStoreManager;
import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;

import io.github.lengsukq.opaldesk.daemon.util.Cleanup;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Clean OpalCast v1.1 MacOS Streaming Bridge wired directly onto the v1.0.0 Universal Compositor.
 *
 * <p>Coordinates {@link OpalCastInputAdapter}, {@link OpalCastAppCatalogBuilder},
 * {@link OpalCastWifiUpgradeCoordinator}, {@link OpalCastStandaloneSessionHandler}, and
 * {@link OpalCastDisplayModeCoordinator} behind the public bridge facade.
 */
public final class OpalCastCompositorBridge implements RemoteStreamServer.SessionListener {
    public static final int WIRELESS_MAX_BITRATE_KBPS = DisplayGeometryUtil.WIRELESS_MAX_BITRATE_KBPS;
    public static final int WIRED_MAX_BITRATE_KBPS = DisplayGeometryUtil.WIRED_MAX_BITRATE_KBPS;
    private static final File TRUST_FILE = new File(io.github.lengsukq.opaldesk.daemon.util.DaemonStorage.CONFIG + "/opaldesk_trusted_clients.conf");
    private static final File CERT_FILE = new File(io.github.lengsukq.opaldesk.daemon.util.DaemonStorage.CONFIG + "/opaldesk_tls_cert.p12");

    public static int resolveMaxBitrateKbpsForSink(int sinkType) {
        return DisplayGeometryUtil.resolveMaxBitrateKbpsForSink(sinkType);
    }

    public boolean isGameStreamEnabled() { return gameStreamHost.isEnabled(); }
    public boolean isGameStreamActive() { return gameStreamHost.active(); }
    final ProjectionSessions projectionSessions = new ProjectionSessions();

    public interface DirectImeTextCommitter {
        boolean tryCommitText(String text, int expectedDisplayId, String expectedPkg, boolean rejectSelfPackage);
    }
    public interface NotificationActionConsumer { void accept(String op, String key, String replyText, int actionIndex); }
    public interface MediaActionConsumer { void accept(String op, long positionMs); }
    public interface CallActionConsumer { boolean dispatch(String op, String number, String smsText); }
    public interface InputActionConsumer { boolean dispatch(String actionId); }

    final AndroidServices services;
    final DaemonConfig config;
    final CompositorEngine compositor;
    final PerDisplayInputRouter inputRouter;
    final ExternalMouseRouter mouseRouter;
    final RemoteStreamServer server;
    final RemoteClipboard clipboardRoute;
    private final RemoteFileRequests fileRequests;
    final GameStreamHost gameStreamHost;
    final ExecutorService worker = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "OpalCastWorker");
        t.setDaemon(true);
        return t;
    });
    private final java.util.concurrent.atomic.AtomicBoolean uploadSweepPending = new java.util.concurrent.atomic.AtomicBoolean();
    private void scheduleUploadSweep() {
        if (!uploadSweepPending.compareAndSet(false, true)) return;
        try {
            fileIoWorker.execute(() -> {
                try {
                    for (ActiveRemoteSession session : sessions.values()) {
                        FileTransferReceiver receiver = session.fileReceiver;
                        if (receiver != null) receiver.expireIdleUploads();
                    }
                } finally { uploadSweepPending.set(false); }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) { uploadSweepPending.set(false); }
    }
    // One serial worker for catalog queries and event-driven pushes. No idle polling.
    final java.util.concurrent.ScheduledExecutorService catalogWorker =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "OpalCastCatalog"); t.setDaemon(true); return t;
            });
    final Set<Integer> catalogSubscribers = ConcurrentHashMap.newKeySet();
    final Object catalogRefreshLock = new Object();
    final Set<Integer> pendingCatalogRequests = new HashSet<>();
    boolean catalogRefreshQueued;
    boolean catalogBroadcastPending;
    final java.util.concurrent.ScheduledExecutorService clipboardPollWorker =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "OpalCastClipboardPoll"); t.setDaemon(true); return t;
            });
    final ExecutorService fileIoWorker = new java.util.concurrent.ThreadPoolExecutor(
            4, 4, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(32), r -> {
        Thread t = new Thread(r, "OpalCastFileIo");
        t.setDaemon(true);
        return t;
    });
    final ExecutorService apkInstallWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalCastApkInstall");
        t.setDaemon(true);
        return t;
    });
    final ExecutorService imeWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalCastIme"); t.setDaemon(true); return t;
    });
    final ExecutorService textAndClipboardWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalCastTextClip");
        t.setDaemon(true);
        return t;
    });

    final ClipboardSyncService clipboard = new ClipboardSyncService();
    final RemoteFileManager fileManager = new RemoteFileManager();
    final HostShareOffers hostShareOffers = new HostShareOffers();
    final RemoteApkInstaller apkInstaller = new RemoteApkInstaller();
    final CompanionNotificationRelay notificationRelay;
    final CompanionCallRelay callRelay;
    final Object sessionLifecycleLock = new Object();
    final Set<Integer> activeTransportSessionIds = new HashSet<>();
    final Map<Integer, ActiveRemoteSession> sessions = new ConcurrentHashMap<>();
    volatile byte[] lastMediaStatePayload = null;
    volatile int desktopSessionId = -1;
    volatile boolean localHostTextFieldFocused = false;
    final RemoteMediaDevicesCoordinator mediaDevices;
    final OpalCastAppCatalogBuilder appCatalog;
    final OpalCastWifiUpgradeCoordinator wifiCoordinator;
    final OpalCastStandaloneSessionHandler sessionHandler;
    final OpalCastDisplayModeCoordinator displayModeCoordinator;
    final InputBindingEngine inputBindingEngine;
    final OpalCastInputAdapter inputAdapter;

    private volatile Runnable remoteStateChangeListener;
    private volatile Runnable syncRemoteImeCallback;
    volatile DirectImeTextCommitter directImeCommitter;
    private volatile NotificationActionConsumer notificationActionConsumer;
    volatile MediaActionConsumer mediaActionConsumer;
    private volatile CallActionConsumer callActionConsumer;
    private volatile InputActionConsumer inputActionConsumer;
    volatile java.util.function.BooleanSupplier bridgeImeActiveSupplier = () -> false;

    public OpalCastCompositorBridge(
            AndroidServices services,
            DaemonConfig config,
            CompositorEngine compositor,
            AndroidDisplayDriver displayDriver,
            PerDisplayInputRouter inputRouter,
            ExternalMouseRouter mouseRouter) {
        this.services = services;
        this.config = config;
        this.compositor = compositor;
        this.inputRouter = inputRouter;
        this.mouseRouter = mouseRouter;
        TrustStoreManager trustStore = new TrustStoreManager(TRUST_FILE);
        String devName = (Build.MODEL != null && !Build.MODEL.trim().isEmpty())
                ? Build.MODEL.trim() : "Android Device";
        this.server = new RemoteStreamServer(this, trustStore, CERT_FILE, devName);
        clipboardRoute = new RemoteClipboard(sessionLifecycleLock, sessions, () -> desktopSessionId, server, clipboard);
        fileRequests = new RemoteFileRequests(server, fileManager, hostShareOffers, fileIoWorker);
        this.mediaDevices = new RemoteMediaDevicesCoordinator(
                services, config, compositor, displayDriver, server, sessions, () -> desktopSessionId, worker,
                this::pushAudioSessionStates);
        this.gameStreamHost = new GameStreamHost(services, config, () -> reserveProjectionDesktop(true),
                this::notifyRemoteStateChanged,projectionSessions);
        this.appCatalog = new OpalCastAppCatalogBuilder(services, config, displayDriver);
        this.fileManager.setAppStorageStatsProvider(
                RemoteFileManager.createDefaultAppStorageProvider(appCatalog::resolveCachedHostAppLabel));
        this.notificationRelay = new CompanionNotificationRelay(new CompanionNotificationRelay.OutboundSender() {
            @Override public void sendNotificationEventToSession(int sessionId, byte[] jsonUtf8) {
                server.sendNotificationEvent(sessionId, jsonUtf8);
            }
            @Override public void broadcastNotificationEvent(byte[] jsonUtf8, java.util.List<Integer> audience) {
                for (int sid : audience) server.sendNotificationEvent(sid, jsonUtf8);
            }
        });
        this.callRelay = new CompanionCallRelay(new CompanionCallRelay.OutboundSender() {
            @Override public void sendCallStateToSession(int sessionId, byte[] jsonUtf8) {
                server.sendCallState(sessionId, jsonUtf8);
            }
            @Override public void broadcastCallState(byte[] jsonUtf8) {
                server.broadcastCallState(jsonUtf8);
            }
        });
        this.wifiCoordinator = new OpalCastWifiUpgradeCoordinator(
                config, trustStore, server, new HotspotController(), sessions,
                () -> desktopSessionId, this::getActiveDesktopDisplayId,
                this::getActiveStandalonePackagesCsv, this::notifyRemoteStateChanged);
        this.sessionHandler = new OpalCastStandaloneSessionHandler(
                services, config, compositor, displayDriver, inputRouter, mouseRouter,
                server, mediaDevices, fileManager, sessions, () -> desktopSessionId,
                () -> localHostTextFieldFocused, this::isBridgeImeActive,
                new OpalCastStandaloneSessionHandler.SessionCallbacks() {
                    @Override public boolean isSessionStillAlive(int sid) {
                        synchronized (sessionLifecycleLock) {
                            return activeTransportSessionIds.contains(sid);
                        }
                    }
                    @Override public boolean commitSessionIfAlive(int sid, ActiveRemoteSession session) {
                        synchronized (sessionLifecycleLock) {
                            if (!activeTransportSessionIds.contains(sid)) {
                                if (session != null) session.closed = true;
                                return false;
                            }
                            sessions.put(sid, session);
                            if (!session.companion) clipboardRoute.revokeLocked();
                            if (!session.standalone && !session.companion) {
                                desktopSessionId = sid;
                            }
                            return true;
                        }
                    }
                    @Override public void onSyncRemoteImeImmediate() {
                        Runnable cb = syncRemoteImeCallback;
                        if (cb != null) {
                            try { cb.run(); } catch (RuntimeException ignored) {}
                        }
                    }
                    @Override public void onRegisterMirrorListener() { displayModeCoordinator.registerMirrorDisplayListener(); }
                    @Override public void onUnregisterMirrorListener() { displayModeCoordinator.unregisterMirrorDisplayListener(); }
                    @Override public void onRefreshHostTopApp() { refreshHostTopAppIfChanged(); }
                    @Override public void onPushDeviceState(ActiveRemoteSession s) { pushDeviceState(s); }
                    @Override public void onPushCompanionSnapshots(int sid, boolean reqSync) {
                        pushCachedCompanionSnapshotsToSession(sid, reqSync);
                    }
                    @Override public void onCompositorWindowsChanged() {
                        OpalCastCompositorBridge.this.onCompositorWindowsChanged();
                    }
                    @Override public void onRemoteStateChanged() { notifyRemoteStateChanged(); }
                    @Override public void onEncoderFailed(ActiveRemoteSession s) {
                        s.mediaQueue.submit(worker, () -> displayModeCoordinator.recoverFailedEncoder(s));
                    }
                });
        this.displayModeCoordinator = new OpalCastDisplayModeCoordinator(
                services, config, mouseRouter, server, mediaDevices, sessions,
                () -> desktopSessionId, this::isBridgeImeActive, worker,
                this::pushDeviceState, this::notifyRemoteStateChanged, sessionHandler);
        this.inputBindingEngine = new InputBindingEngine();
        if (config != null) {
            try {
                this.inputBindingEngine.setRulesFromJson(config.getInputBindingsJson());
            } catch (RuntimeException ignored) {}
        }
        this.inputAdapter = new OpalCastInputAdapter(
                services, compositor, displayDriver, inputRouter, inputBindingEngine, server, mediaDevices, sessions,
                () -> desktopSessionId, () -> localHostTextFieldFocused, this::isBridgeImeActive,
                worker, this::pushDeviceState, this::notifyRemoteStateChanged,
                displayModeCoordinator::switchDesktopDisplayMode,
                actionId -> {
                    InputActionConsumer consumer = this.inputActionConsumer;
                    return consumer != null && consumer.dispatch(actionId);
                });
        this.displayModeCoordinator.setReleaseHeldInputConsumer(
                s -> inputAdapter.releaseSessionHeldInput(s, false));
        if (this.inputRouter != null) {
            this.inputRouter.setInjectStatusListener(newStatus -> worker.execute(() -> {
                for (ActiveRemoteSession s : new ArrayList<>(sessions.values())) {
                    if (s != null && !s.closed) pushDeviceState(s);
                }
                notifyRemoteStateChanged();
            }));
        }
        clipboardPollWorker.scheduleWithFixedDelay(clipboardRoute::pollOwnedClipboard, 750L, 1000L,
                java.util.concurrent.TimeUnit.MILLISECONDS);
        clipboardPollWorker.scheduleWithFixedDelay(this::scheduleUploadSweep, 15L, 15L,
                java.util.concurrent.TimeUnit.SECONDS);
    }

    public void setLocalHostTextFieldFocused(boolean focused) { this.localHostTextFieldFocused = focused; }

    public void setSyncRemoteImeCallback(Runnable callback) { this.syncRemoteImeCallback = callback; }

    public void setPairingEventConsumer(Consumer<String> consumer) {
        if (consumer == null) {
            server.setPairingChangeListener(null);
            return;
        }
        server.setPairingChangeListener((PairingApprovalCoordinator.PendingRequest req) ->
                consumer.accept(req != null ? req.toJson() : ""));
    }

    public void setRemoteStateChangeListener(Runnable listener) { this.remoteStateChangeListener = listener; }
    public void setDirectImeTextCommitter(DirectImeTextCommitter committer) { this.directImeCommitter = committer; }

    public void setNotificationActionConsumer(NotificationActionConsumer consumer) {
        this.notificationActionConsumer = consumer;
        this.notificationRelay.setActionForwarder(consumer != null ? consumer::accept : null);
    }

    public void setMediaActionConsumer(MediaActionConsumer consumer) { this.mediaActionConsumer = consumer; }

    public void setCallActionConsumer(CallActionConsumer consumer) {
        this.callActionConsumer = consumer;
        this.callRelay.setActionDispatcher(consumer != null ? consumer::dispatch : null);
    }

    public void setInputActionConsumer(InputActionConsumer consumer) { this.inputActionConsumer = consumer; }

    public void setBridgeImeActiveSupplier(java.util.function.BooleanSupplier supplier) {
        this.bridgeImeActiveSupplier = supplier != null ? supplier : () -> false;
    }

    public void onNotificationsSyncedFromHelper(String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) return;
        // Freeze the authenticated subscriber set before queueing. Late joiners request a fresh sync.
        var audience = server.getCompanionEventSubscriberSessionIds();
        worker.execute(() -> notificationRelay.onNotificationsSyncedFromHelper(rawJson, audience));
    }

    public void onCallStateSyncedFromHelper(String rawJson) {
        if (rawJson == null || rawJson.trim().isEmpty()) return;
        worker.execute(() -> callRelay.onCallStateSyncedFromHelper(rawJson));
    }

    public String triggerHotspotForBleClient(String clientId, String nonceHex, String hmacHex) {
        return wifiCoordinator.triggerHotspotForBleClient(clientId, nonceHex, hmacHex);
    }

    public void onMediaStateSyncedFromHelper(String rawJson) {
        CastCompanionEvents.onMediaStateSyncedFromHelper(this, rawJson);
    }

    public boolean hasDesktopOrCompanionSession() {
        return hasActiveDesktopSession() || server.hasCompanionSession();
    }

    public void refreshHostTopAppIfChanged() {
        CastCompanionEvents.refreshHostTopAppIfChanged(this);
    }

    private void pushCachedCompanionSnapshotsToSession(int sessionId, boolean requestSyncIfEmpty) {
        CastCompanionEvents.pushCachedCompanionSnapshotsToSession(this, sessionId, requestSyncIfEmpty);
    }

    void pushCachedMediaStateOnly(int sessionId) {
        byte[] media = lastMediaStatePayload;
        if (media != null && media.length > 0) server.sendMediaState(sessionId, media);
    }

    boolean isBridgeImeActive() {
        java.util.function.BooleanSupplier sup = this.bridgeImeActiveSupplier;
        return sup != null && sup.getAsBoolean();
    }

    void notifyRemoteStateChanged() {
        Runnable r = remoteStateChangeListener;
        if (r != null) {
            try { r.run(); } catch (RuntimeException ignored) {}
        }
    }

    public String getTrustedPeersJson() { return server.getTrustedPeersJson(); }
    public boolean revokeTrustedClient(String clientId) { return server.revokeTrustedClient(clientId); }
    public String getPendingPairingJson() { return server.getPendingPairingJson(); }
    public boolean respondToPairing(String requestId, int decision) { return server.respondToPairing(requestId, decision); }
    public boolean respondToPairing(String requestId, int decision, String qrProof) {
        return server.respondToPairing(requestId, decision, qrProof);
    }
    public String findReversePairingJson(String proof) { return server.findReversePairingJson(proof); }
    public void start() { server.startUsbListener(); }

    /** This operation is reachable only via the existing authenticated local Binder. */
    public String gameStreamStateJson() {
        return CastSessionControl.gameStreamStateJson(this);
    }

    public String gameStreamCommand(int op, String id, String pin) {
        return CastSessionControl.gameStreamCommand(this, op, id, pin);
    }

    /** Transfer ownership only after construction. A failed start drains via ProjectionSessions. */
    public boolean startProjection(Id id, long version, int width, int height, int fps,
                                   ParcelFileDescriptor media, ParcelFileDescriptor control) throws Exception {
        return CastSessionControl.startProjection(this, id, version, width, height, fps, media, control);
    }

    /** Authenticated projection plugins use the same exclusive registry and DeX lifecycle. */
    ProjectionDesktopResources reserveProjectionDesktop(boolean allowDeviceAudio) {
        return CastSessionControl.reserveProjectionDesktop(this, allowDeviceAudio);
    }

    boolean shuttingDown; // sessionLifecycleLock

    public void shutdown() {
        workspaceQuick.close();
        CastSessionControl.shutdown(this);
    }

    public RemoteStatusSnapshot getStatusSnapshot() {
        return CastSessionControl.getStatusSnapshot(this);
    }
    public String getPublicIpv6Invite() { return server.getPublicIpv6Invite(); }

    public RemoteStreamServer.WifiConfigStatus configureWifi(boolean enable, int port) {
        return configureWifi(enable, port, TlsBindScope.ALL);
    }

    public RemoteStreamServer.WifiConfigStatus configureWifi(boolean enable, int port, int bindScope) {
        return wifiCoordinator.configureWifi(enable, port, bindScope);
    }

    public RemoteStreamServer.UsbReverseConfig openUsbReverse() {
        if (server.hasActiveSession() || projectionSessions.active() || isGameStreamEnabled()) return null;
        return server.openUsbReverse();
    }

    public boolean closeUsbReverse(String secret) {
        return server.closeUsbReverse(secret);
    }

    public int usbReverseState(String secret) { return server.usbReverseState(secret); }

    public void installPublicIpv6Plugin(java.io.InputStream source) throws java.io.IOException, java.security.GeneralSecurityException {
        server.installPublicIpv6Plugin(source);
        notifyRemoteStateChanged();
    }

    public void uninstallPublicIpv6Plugin() throws java.io.IOException, java.security.GeneralSecurityException {
        server.uninstallPublicIpv6Plugin();
        notifyRemoteStateChanged();
    }

    public void disconnectActiveClient() {
        projectionSessions.disconnect(3000);
        server.disconnectActiveClient("user_requested");
    }

    public void endDesktopCastByUser(int sessionId, int displayId) {
        CastSessionControl.endDesktopCastByUser(this, sessionId, displayId);
    }

    public void disconnectDesktopSession(String reason) {
        CastSessionControl.disconnectDesktopSession(this, reason);
    }

    public void onHostScreenPowerChanged() {
        for (ActiveRemoteSession s : new ArrayList<>(sessions.values())) {
            if (s != null && !s.closed && !s.companion) {
                pushDeviceState(s);
            }
        }
    }

    public boolean reconfigureActiveDesktop(int reqW, int reqH, float reqFps) {
        if (projectionSessions.active()) return false; // external projection owns geometry until reconnect
        return displayModeCoordinator.reconfigureActiveDesktop(reqW, reqH, reqFps);
    }

    public boolean hasActiveDesktopSession() {
        if (projectionSessions.active()) return true;
        int sid = desktopSessionId;
        ActiveRemoteSession s = (sid > 0) ? sessions.get(sid) : null;
        return s != null && !s.closed;
    }

    public boolean hasAnyActiveSession() {
        return CastSessionControl.hasAnyActiveSession(this);
    }

    public boolean hasActiveMirrorSession() {
        for (ActiveRemoteSession s : sessions.values()) {
            if (s != null && !s.closed && s.isMirror()) return true;
        }
        return false;
    }

    /**
     * Returns whether any active session should route text input through {@code OpalDeskImeService}.
     * Non-blackout Mirror sessions leave the phone's own IME intact on Display 0; enabling blackout
     * routes Mirror typing through the bridge IME cleanly.
     */
    public boolean hasAnyRemoteImeRoutedSession() {
        return CastSessionControl.hasAnyRemoteImeRoutedSession(this);
    }

    public Set<String> getActiveStandalonePackages() {
        return CastSessionControl.getActiveStandalonePackages(this);
    }

    String getActiveStandalonePackagesCsv() {
        return CastSessionControl.getActiveStandalonePackagesCsv(this);
    }

    public void syncRemoteDisplayImePolicies() {
        CastSessionControl.syncRemoteDisplayImePolicies(this);
    }

    public int getActiveDesktopDisplayId() {
        return CastSessionControl.getActiveDesktopDisplayId(this);
    }

    public void sendDesktopImeRequest(boolean show, int inputType) {
        int sid = desktopSessionId;
        ActiveRemoteSession s = (sid > 0) ? sessions.get(sid) : null;
        if (s != null && !s.closed) server.sendImeRequest(sid, show, inputType);
    }

    public boolean onBridgeImeShowRequested(int imeDisplayId, String pkg, int rawInputType) {
        return inputAdapter.onBridgeImeShowRequested(imeDisplayId, pkg, rawInputType);
    }

    public boolean onBridgeImeHideRequested(int imeDisplayId, String pkg) {
        return inputAdapter.onBridgeImeHideRequested(imeDisplayId, pkg);
    }

    public float getActiveNativeFps() {
        return CastSessionControl.getActiveNativeFps(this);
    }

    public void applyTargetFpsIfActive(int targetFps) {
        CastSessionControl.applyTargetFpsIfActive(this, targetFps);
    }

    public boolean injectHostTrackpadEvent(
            int action, float x, float y, float hScroll, float vScroll, int buttonState) {
        return inputAdapter.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState);
    }

    public boolean injectHostTrackpadEvent(
            int action, float x, float y, float hScroll, float vScroll, int buttonState, int expectedDisplayId, long airToken) {
        return inputAdapter.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState, expectedDisplayId, airToken);
    }

    public InputBindingEngine getInputBindingEngine() {
        return inputBindingEngine;
    }

    public void reloadInputBindings(String rulesJson) {
        inputBindingEngine.setRulesFromJson(rulesJson);
    }

    public void setInputBindingCaptureMode(boolean active) {
        inputBindingEngine.setCaptureMode(active);
    }

    public boolean isInputBindingCaptureMode() {
        return inputBindingEngine.isCaptureMode();
    }

    public String pollLastCapturedInputEventJson() {
        String captured = inputBindingEngine.pollLastCapturedEventJson();
        return captured != null ? captured : "";
    }

    public boolean executeInputBindingAction(String actionId) {
        int sid = desktopSessionId;
        return inputAdapter.executeInputBindingAction(actionId, sid > 0 ? sessions.get(sid) : null);
    }

    // ---- RemoteStreamServer.SessionListener ----

    @Override
    public void onSessionConnected(
            int sessionId, int sinkType, String clientId, String clientName, OpalCastProtocol.HelloMsg hello) {
        CastSessionEvents.onSessionConnected(this, sessionId, sinkType, clientId, clientName, hello);
    }

    void restoreHostPower() {
        Cleanup.run("host power", () -> {
            if (services != null && services.isHostScreenOff()) services.setPrimaryPhysicalDisplayPower(true);
        });
    }

    @Override
    public void onSessionDisconnected(int sessionId, int sinkType, String sessionRole, String reason) {
        CastSessionEvents.onSessionDisconnected(this, sessionId, sinkType, sessionRole, reason);
    }

    @Override
    public void onResizeConfig(int sessionId, OpalCastProtocol.ResizeConfig cfg) {
        CastSessionEvents.onResizeConfig(this, sessionId, cfg);
    }

    @Override
    public void onRequestIdr(int sessionId) {
        ActiveRemoteSession s = sessions.get(sessionId);
        if (s != null && !s.companion && s.sink != null) s.sink.requestKeyFrame();
    }

    @Override
    public void onAv1DecodeFailed(int sessionId) {
        ActiveRemoteSession s = sessions.get(sessionId);
        if (s == null || s.companion) return;
        s.mediaQueue.submit(worker, () -> displayModeCoordinator.downgradeAv1Session(s));
    }

    @Override
    public void onMouseEvent(int sessionId, OpalCastProtocol.MouseEventMsg msg) {
        inputAdapter.handleMouseEvent(sessions.get(sessionId), msg);
    }

    @Override
    public void onTouchEvent(int sessionId, OpalCastProtocol.TouchEventMsg msg) {
        inputAdapter.handleTouchEvent(sessions.get(sessionId), msg);
    }

    @Override
    public void onKeyEvent(int sessionId, OpalCastProtocol.KeyEventMsg msg) {
        inputAdapter.handleKeyEvent(sessions.get(sessionId), msg);
    }

    @Override
    public void onTextEvent(int sessionId, OpalCastProtocol.TextEventMsg msg) {
        CastSessionEvents.onTextEvent(this, sessionId, msg);
    }

    boolean tryDirectImeCommitForSession(ActiveRemoteSession s, String text) {
        return CastSessionEvents.tryDirectImeCommitForSession(this, s, text);
    }

    @Override
    public void onImageClipboardEvent(int sessionId, OpalCastProtocol.ImageClipboardEventMsg msg) {
        CastSessionEvents.onImageClipboardEvent(this, sessionId, msg);
    }

    @Override
    public void onSystemAction(int sessionId, OpalCastProtocol.SystemActionMsg msg) {
        inputAdapter.handleSystemAction(sessionId, sessions.get(sessionId), msg);
    }

    @Override
    public void onFileTransferChunk(int sessionId, OpalCastProtocol.FileTransferChunkMsg msg) {
        ActiveRemoteSession s = sessions.get(sessionId);
        if (s != null && s.fileReceiver != null) s.fileReceiver.handleFileTransferChunk(msg);
    }

    @Override
    public void onListApps(int sessionId) {
        CastCompanionEvents.onListApps(this, sessionId);
    }

    /** Reuse APP_LIST for authenticated clients that requested the catalog, without a protocol bump. */
    public void onAppCatalogChanged(String pkg) {
        CastCompanionEvents.onAppCatalogChanged(this, pkg);
    }

    void scheduleCatalogRefreshLocked(long delayMs) {
        CastCompanionEvents.scheduleCatalogRefreshLocked(this, delayMs);
    }

    void drainCatalogRefresh() {
        CastCompanionEvents.drainCatalogRefresh(this);
    }

    @Override
    public void onWindowAction(int sessionId, OpalCastProtocol.WindowActionMsg msg) {
        CastCompanionEvents.onWindowAction(this, sessionId, msg);
    }

    @Override public void onMicConfig(int sessionId, OpalCastProtocol.MicConfigMsg msg) {
        if (msg != null) worker.execute(() -> mediaDevices.handleMicConfig(sessionId, msg));
    }
    @Override public void onMicFrame(int sessionId, byte[] pcmData, long timestampUs) {
        mediaDevices.feedMicFrame(sessionId, pcmData);
    }
    @Override public void onCameraConfig(int sessionId, OpalCastProtocol.CameraConfigMsg msg) {
        if (msg != null) worker.execute(() -> mediaDevices.handleCameraConfig(sessionId, msg));
    }
    @Override public void onCameraFrame(int sessionId, byte[] jpegData, long timestampUs) {
        mediaDevices.feedCameraFrame(sessionId, jpegData);
    }

    @Override
    public void onNotificationAction(int sessionId, OpalCastProtocol.NotificationActionMsg msg) {
        CastCompanionEvents.onNotificationAction(this, sessionId, msg);
    }

    @Override
    public void onMediaAction(int sessionId, OpalCastProtocol.MediaActionMsg msg) {
        CastCompanionEvents.onMediaAction(this, sessionId, msg);
    }

    @Override
    public void onCallAction(int sessionId, OpalCastProtocol.CallActionMsg msg) {
        if (msg == null || msg.op.isEmpty()) return;
        server.markSessionCompanionEventsSubscribed(sessionId);
        worker.execute(() -> callRelay.handleRemoteAction(sessionId, msg));
    }

    @Override
    public void onFileOpRequest(int sessionId, OpalCastProtocol.FileOpRequestMsg msg) {
        fileRequests.dispatch(sessions.get(sessionId), msg);
    }

    public String hostShareTargetsJson() { return hostShareOffers.targetsJson(); }
    public boolean setHostRemoteLinksAllowed(String target, boolean allowed) { return hostShareOffers.setRemoteLinksAllowed(target, allowed); }
    void sendLinkResult(int sessionId, String key, boolean opened) {
        CastCompanionEvents.sendLinkResult(this, sessionId, key, opened);
    }

    public boolean offerHostLink(String target, String url) {
        return CastCompanionEvents.offerHostLink(this, target, url);
    }

    /** Only called by the authenticated helper Binder. Keep a read-only regular-file descriptor. */
    public int clipboardOwner() { return clipboardRoute.clipboardPollOwner(); }

    public boolean offerScreenshot(int owner, String uri, ParcelFileDescriptor fd) throws java.io.IOException {
        if (owner <= 0 || fd == null || owner != clipboardOwner()) return false;
        ActiveRemoteSession origin = sessions.get(owner);
        if (origin == null || origin.closed) return false;
        long size = fd.getStatSize(); // Unknown/pipe descriptors must never block a Binder worker.
        if (size <= 0 || size > OpalCastProtocol.MAX_CLIPBOARD_IMAGE_BYTES) return false;
        try (var input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            return clipboard.sendScreenshot(clipboardRoute.clipboardTarget(owner), uri, input, size,
                    () -> !origin.closed && sessions.get(owner) == origin && clipboardOwner() == owner, sessionLifecycleLock);
        }
    }

    public boolean offerHostFile(String target, String name, android.os.ParcelFileDescriptor descriptor) {
        return CastCompanionEvents.offerHostFile(this, target, name, descriptor);
    }

    @Override
    public void onApkInstallRequest(int sessionId, OpalCastProtocol.ApkInstallRequestMsg msg) {
        CastCompanionEvents.onApkInstallRequest(this, sessionId, msg);
    }

    @Override public void onWifiUpgradeEnabled() { wifiCoordinator.onWifiUpgradeEnabled(); }
    @Override public void onVideoSoftCongestion(int sessionId) {
        ActiveRemoteSession s = sessions.get(sessionId);
        if (s != null && s.sink != null) s.sink.onSoftNetworkCongestion();
    }
    @Override public void onVideoCongestion(int sessionId) {
        ActiveRemoteSession s = sessions.get(sessionId);
        if (s != null && s.sink != null) s.sink.onNetworkCongestion();
    }
    @Override public void onVideoQueueHealthy(int sessionId) {
        ActiveRemoteSession s = sessions.get(sessionId);
        if (s != null && s.sink != null) s.sink.maybeRecoverBitrate();
    }

    public static int resolveSessionBitrateKbps(int requestedBitrateKbps, int w, int h, float fps, int codecPref) {
        return resolveSessionBitrateKbps(requestedBitrateKbps, w, h, fps, codecPref, DisplaySink.SINK_REMOTE_WIFI);
    }

    public static int resolveSessionBitrateKbps(
            int requestedBitrateKbps, int w, int h, float fps, int codecPref, int sinkType) {
        return CastCompanionEvents.resolveSessionBitrateKbps(requestedBitrateKbps, w, h, fps, codecPref, sinkType);
    }

    public void onCompositorWindowsChanged() {
        CastCompanionEvents.onCompositorWindowsChanged(this);
    }

    public void applyAudioRouteMode(int mode) {
        projectionSessions.refreshAudioScope();
        mediaDevices.applyAudioRouteMode(mode);
    }

    public void applyRemoteMediaPolicy(boolean micEnabled, boolean cameraEnabled) {
        applyRemoteMediaPolicy(micEnabled, cameraEnabled, false, false);
    }

    public void applyRemoteMediaPolicy(
            boolean micEnabled, boolean cameraEnabled, boolean triggerMicStart, boolean triggerCameraStart) {
        mediaDevices.applyRemoteMediaPolicy(micEnabled, cameraEnabled, triggerMicStart, triggerCameraStart);
    }

    private void pushAudioSessionStates() {
        for (ActiveRemoteSession s : new ArrayList<>(sessions.values())) {
            if (s != null && !s.closed && !s.companion) pushDeviceState(s);
        }
    }

    final CastWorkspaceQuickActions workspaceQuick = new CastWorkspaceQuickActions();

    public void setWorkspaceQuickRenderer(WorkspaceQuickRenderer renderer) { workspaceQuick.bind(renderer); }

    @FunctionalInterface public interface WorkspaceQuickRenderer {
        String request(int sessionId, int displayId, long generation, WorkspaceQuickRequest request);
    }

    public void onWorkspaceRendererReady(int displayId) {
        ActiveRemoteSession s = sessions.get(desktopSessionId);
        if (s != null && s.displayId == displayId && workspaceQuick.readyGeneration(this, s) > 0L) pushDeviceState(s);
    }

    @Override public void onWorkspaceQuickRequest(int sessionId, WorkspaceQuickRequest request) {
        workspaceQuick.request(this, sessionId, request);
    }

    void pushDeviceState(ActiveRemoteSession s) {
        CastCompanionEvents.pushDeviceState(this, s);
    }
}
