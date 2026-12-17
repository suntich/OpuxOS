package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.input.DexImeManager;
import io.github.lengsukq.opaldesk.daemon.input.BetaPeripheralRouter;
import io.github.lengsukq.opaldesk.daemon.stream.RemoteStatusSnapshot;
import io.github.lengsukq.opaldesk.daemon.stream.RemoteStreamServer;
import io.github.lengsukq.opaldesk.daemon.util.DaemonLogBuffer;

final class DeviceTransactions {
    private DeviceTransactions() {}

    static boolean dispatch(BridgeBinderService self, int code, Parcel data, Parcel reply) throws RemoteException {
        switch (code) {
            case BridgeProtocol.TX_UPDATE_COMPOSITOR_CONFIG: {
                int inputMode = data.readInt();
                int maxVd = data.readInt();
                int canvasW = data.readInt();
                int canvasH = data.readInt();
                int canvasDpi = data.readInt();
                int dockInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int topBarInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int leftDockInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int rightDockInsetDp = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int resourceMode = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int appBaseDpi = -1;
                boolean nativeLocalAppDensity = false;
                boolean geometryOwned = false;
                long rendererGeneration = 0L;
                int compactHeaderPx = -1;
                if (data.dataAvail() > 0) {
                    appBaseDpi = data.readInt();
                    nativeLocalAppDensity = data.readInt() != 0;
                    var owner = data.readStrongBinder();
                    rendererGeneration = data.readLong();
                    if (data.dataAvail() == Integer.BYTES) compactHeaderPx = data.readInt();
                    geometryOwned = DesktopOwnership.INSTANCE.beginSurface(owner, rendererGeneration, compactHeaderPx >= 0);
                    if (!geometryOwned) {
                        if (reply != null) reply.writeInt(0);
                        return true;
                    }
                }
                try {
                if (resourceMode >= 0 && resourceMode <= 2) {
                    self.config.setResourceMode(resourceMode);
                    self.compositor.setResourceMode(resourceMode);
                }
                int prevInputMode = self.config.getInputBackendMode();
                int prevMaxVd = self.config.getMaxActiveDisplays();
                int prevCanvasW = self.config.getCanvasWidth(), prevCanvasH = self.config.getCanvasHeight();
                int prevCanvasDpi = self.config.getCanvasDpi();
                int prevAppBaseDpi = self.config.getCanvasAppBaseDpi();
                boolean prevNativeLocal = self.config.usesNativeLocalAppDensity();
                self.config.updateRuntimeConfig(inputMode, maxVd, canvasW, canvasH, canvasDpi, dockInsetDp, topBarInsetDp,
                        leftDockInsetDp, rightDockInsetDp, appBaseDpi, nativeLocalAppDensity);
                boolean canvasChanged = prevCanvasW != self.config.getCanvasWidth() || prevCanvasH != self.config.getCanvasHeight();
                boolean densityChanged = prevCanvasDpi != self.config.getCanvasDpi()
                        || prevAppBaseDpi != self.config.getCanvasAppBaseDpi()
                        || prevNativeLocal != self.config.usesNativeLocalAppDensity();
                self.compositor.applyWorkspaceGeometry(canvasChanged, densityChanged, rendererGeneration, compactHeaderPx);
                if (densityChanged) {
                    System.out.println("OPALDESK_DENSITY canvas=" + self.config.getCanvasDpi()
                            + " appBase=" + self.config.getCanvasAppBaseDpi()
                            + " nativeLocal=" + self.config.usesNativeLocalAppDensity());
                }
                if (maxVd >= DaemonConfig.MIN_MAX_VD && maxVd <= DaemonConfig.HARD_MAX_VD) {
                    self.compositor.setConfiguredMaxDisplays(self.config.getMaxActiveDisplays());
                }
                int nextInputMode = self.config.getInputBackendMode();
                int nextMaxVd = self.config.getMaxActiveDisplays();
                int status = (inputMode >= BridgeProtocol.INPUT_BACKEND_AUTO
                        && inputMode <= BridgeProtocol.INPUT_BACKEND_UHID
                        && (nextInputMode != prevInputMode || nextInputMode == BridgeProtocol.INPUT_BACKEND_UHID))
                        ? self.inputRouter.onInputBackendConfigChanged(nextInputMode)
                        : self.inputRouter.getLastInjectStatus();
                if (nextInputMode != prevInputMode || nextMaxVd != prevMaxVd) {
                    System.out.println("OPALDESK_CFG_UPDATE inputMode=" + prevInputMode + "->" + nextInputMode
                            + " injectStatus=" + status + " maxVd=" + prevMaxVd + "->" + nextMaxVd);
                }
                if (reply != null) reply.writeInt(status);
                return true;
                } finally {
                    if (geometryOwned) DesktopOwnership.INSTANCE.endSurface();
                }
            }
            case BridgeProtocol.TX_HOLD_RESOURCE_RECLAIM: {
                int durationMs = data.readInt();
                self.compositor.holdResourceReclaim(durationMs);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_CLOSE_ALL_WINDOWS: {
                boolean removeTasks = data.readInt() != 0;
                System.out.println("OPALDESK_CLOSE_ALL_WINDOWS removeTasks=" + removeTasks);
                self.compositor.closeAllWindows(removeTasks);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_REMOTE_STREAM_STATUS: {
                RemoteStatusSnapshot st = (self.remoteBridge != null)
                        ? self.remoteBridge.getStatusSnapshot()
                        : new RemoteStatusSnapshot(false, 0, "", 0, 0, 0, 0, false, 0, "", false, 0, "", -1);
                if (reply != null) {
                    reply.writeInt(st.connected ? 1 : 0);
                    reply.writeInt(st.sinkType);
                    reply.writeString(st.peerName);
                    reply.writeInt(st.width);
                    reply.writeInt(st.height);
                    reply.writeInt(st.fpsX100);
                    reply.writeInt(st.bitrateKbps);
                    reply.writeInt(st.wifiEnabled ? 1 : 0);
                    reply.writeInt(st.wifiPort);
                    reply.writeString(st.certFingerprint);
                    reply.writeInt(st.activeSessionPermanent ? 1 : 0);
                    reply.writeInt(st.trustedCount);
                    reply.writeString(st.lanIp);
                    reply.writeInt(st.desktopDisplayId);
                    reply.writeString(st.usbTetherIp);
                    reply.writeString(st.usbTetherInterface);
                    reply.writeInt(st.tlsBindScope);
                    reply.writeString(st.standalonePackagesCsv);
                    reply.writeString(st.wifiEnabled && st.tlsBindScope == BridgeProtocol.TLS_BIND_SCOPE_PUBLIC_IPV6
                            ? io.github.lengsukq.opaldesk.daemon.stream.PublicIpv6Policy.detectAddress() : "");
                    reply.writeString(self.remoteBridge != null ? self.remoteBridge.getPublicIpv6Invite() : "");
                    reply.writeInt(self.remoteBridge != null && self.remoteBridge.isGameStreamEnabled() ? 1 : 0);
                    reply.writeInt(self.remoteBridge != null && self.remoteBridge.isGameStreamActive() ? 1 : 0);
                    reply.writeInt(io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.ipv6Available() ? 1 : 0);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_WIFI_STREAM_ENABLED: {
                boolean enable = data.readInt() != 0;
                int port = data.readInt();
                int bindScope = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : BridgeProtocol.TLS_BIND_SCOPE_ALL;
                RemoteStreamServer.WifiConfigStatus st = (self.remoteBridge != null)
                        ? self.remoteBridge.configureWifi(enable, port, bindScope)
                        : new RemoteStreamServer.WifiConfigStatus(false, 0, "", BridgeProtocol.TLS_BIND_SCOPE_ALL, "engine_unavailable");
                System.out.println("OPALDESK_WIFI_STREAM_CFG reqEnable=" + enable
                        + " scope=" + bindScope + " effective=" + st.enabled
                        + " effScope=" + st.bindScope + " port=" + st.port);
                if (reply != null) {
                    reply.writeInt(st.enabled ? 1 : 0);
                    reply.writeInt(st.port);
                    reply.writeString(st.certFingerprint);
                    reply.writeInt(st.bindScope);
                    reply.writeString(st.errorCode);
                }
                return true;
            }
            case BridgeProtocol.TX_REGENERATE_WIFI_PIN: {
                // Legacy no-op: static 6-digit PIN pairing has been replaced by interactive consent.
                if (reply != null) {
                    reply.writeString("");
                }
                return true;
            }
            case BridgeProtocol.TX_DISCONNECT_REMOTE_STREAM: {
                if (self.remoteBridge != null) self.remoteBridge.disconnectActiveClient();
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_ENABLE_CONNECTED_EXTERNAL_DISPLAYS: {
                int count = self.services != null ? self.services.enableConnectedExternalDisplays() : 0;
                if (reply != null) reply.writeInt(count);
                return true;
            }
            case BridgeProtocol.TX_SET_WIRED_DISPLAY_ROTATION: {
                int displayId = data.readInt();
                int rotation = data.readInt();
                boolean remoteDisplay = self.remoteBridge != null && self.remoteBridge.hasActiveDesktopSession()
                        && displayId == self.remoteBridge.getActiveDesktopDisplayId();
                boolean ok = !remoteDisplay && self.services != null
                        && self.services.setWiredDisplayRotation(displayId, rotation);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_EXTERNAL_DISPLAY_MODE: {
                int displayId = data.readInt();
                int reqW = data.readInt();
                int reqH = data.readInt();
                int fpsX100 = data.readInt();
                int scalingMode = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : BridgeProtocol.EXTERNAL_SCALING_SMART_AUTO;
                float reqFps = fpsX100 / 100f;
                boolean ok;
                if (self.remoteBridge != null && self.remoteBridge.hasActiveDesktopSession()
                        && (displayId <= 0 || displayId == self.remoteBridge.getActiveDesktopDisplayId())) {
                    ok = self.remoteBridge.reconfigureActiveDesktop(reqW, reqH, reqFps);
                } else {
                    ok = self.services != null
                            && self.services.setExternalDisplayMode(displayId, reqW, reqH, reqFps, scalingMode);
                }
                System.out.println("OPALDESK_EXT_DISPLAY_MODE displayId=" + displayId
                        + " req=" + reqW + "x" + reqH + "@" + reqFps
                        + " scaling=" + scalingMode + " ok=" + ok);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_UPDATE_DISPLAY_PREFS: {
                int targetFps = data.readInt();
                int dpiScalePct = data.readInt();
                int reqSupersample = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int reqWindowPreset = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int reqFollowOrientation = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int reqMouseTouchCompatibility = (data.dataAvail() >= 4) ? data.readInt() : -1;
                int prevFps = self.config.getTargetFps();
                int prevDpi = self.config.getWindowDpiScalePct();
                int prevSupersample = self.config.getWindowSupersampleMode();
                self.config.updateDisplayPrefs(targetFps, dpiScalePct, reqSupersample, reqWindowPreset, reqFollowOrientation, reqMouseTouchCompatibility);
                if (reqFollowOrientation == 0) self.compositor.restoreAutomaticOrientationWindows();
                int nextFps = self.config.getTargetFps();
                int nextDpi = self.config.getWindowDpiScalePct();
                int nextSupersample = self.config.getWindowSupersampleMode();
                if (nextDpi != prevDpi || nextSupersample != prevSupersample) {
                    self.compositor.reapplyWindowDpiScale();
                }
                if (nextFps != prevFps) {
                    boolean remoteActive = self.remoteBridge != null && self.remoteBridge.hasActiveDesktopSession();
                    int boundExtId = (self.mouseRouter != null) ? self.mouseRouter.getBoundDisplayId() : -1;
                    float autoFallback;
                    if (remoteActive) {
                        autoFallback = self.remoteBridge.getActiveNativeFps();
                    } else if (self.services != null && boundExtId > 0) {
                        autoFallback = self.services.getDisplayRefreshRate(boundExtId);
                    } else if (self.services != null) {
                        autoFallback = self.services.getDisplayRefreshRate(android.view.Display.DEFAULT_DISPLAY);
                    } else {
                        autoFallback = 60f;
                    }
                    self.compositor.reapplyTargetFps(autoFallback);
                    if (remoteActive) {
                        self.remoteBridge.applyTargetFpsIfActive(nextFps);
                    } else if (self.services != null && boundExtId > 0 && nextFps > 0) {
                        self.services.setExternalDisplayRefreshRate(boundExtId, (float) nextFps);
                    }
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SET_BETA_PERIPHERAL_LOCK: {
                boolean enabled = data.readInt() != 0;
                boolean active = data.readInt() != 0;
                long generation = data.readLong();
                int configBytes = data.dataAvail();
                if (configBytes != 8 && configBytes != 16) return false;
                boolean supportsGlobal = configBytes == 16;
                boolean penExternal = data.readInt() != 0;
                boolean touchExternal = data.readInt() != 0;
                boolean global = supportsGlobal && data.readInt() != 0;
                int globalDisplay = supportsGlobal ? data.readInt() : -1;
                BetaPeripheralRouter beta = self.betaPeripheralRouter;
                long identity = Binder.clearCallingIdentity();
                boolean ok = false;
                try {
                    if (beta != null) {
                        synchronized (beta) {
                            boolean wasNative = beta.isNativeCompatibilityActive();
                            boolean oldPen = beta.isPenExternal(), oldTouch = beta.isTouchExternal();
                            ok = beta.applySnapshot(generation, enabled, active, penExternal, touchExternal, global, globalDisplay);
                            if (wasNative != beta.isNativeCompatibilityActive()
                                    || (beta.isNativeCompatibilityActive() && (oldPen != beta.isPenExternal() || oldTouch != beta.isTouchExternal()))) {
                                self.inputRouter.releaseLocalInputSequences();
                                self.inputRouter.releaseAllHeldKeys();
                            }
                            if (self.mouseRouter != null) {
                                self.mouseRouter.setAbsolutePeripheralRouting(beta.isNativeCompatibilityActive(),
                                        beta.isPenExternal(), beta.isTouchExternal());
                                self.mouseRouter.refreshPeripheralOwnership();
                            }
                        }
                    }
                } finally {
                    Binder.restoreCallingIdentity(identity);
                }
                if (reply != null) {
                    reply.writeInt(ok ? 1 : 0);
                    reply.writeString(beta != null ? beta.status() : "");
                    reply.writeInt(beta != null && beta.isPenExternal() ? 1 : 0);
                    reply.writeInt(beta != null && beta.isTouchExternal() ? 1 : 0);
                    if (supportsGlobal) writeGlobalPeripheralConfiguration(reply, beta);
                }
                return true;
            }
            case BridgeProtocol.TX_GET_BETA_PERIPHERAL_STATE: {
                BetaPeripheralRouter beta = self.betaPeripheralRouter;
                boolean includeDiagnostics = data.dataAvail() >= 4 && data.readInt() != 0;
                boolean supportsGlobal = data.dataAvail() == 4 && data.readInt() != 0;
                if (reply != null) {
                    reply.writeString(beta != null ? beta.status() : "");
                    long identity = Binder.clearCallingIdentity();
                    try {
                        String diagnostics = includeDiagnostics && beta != null ? beta.diagnostics(self.mouseRouter) : "";
                        // A visible foreign task is a diagnostic hint, not proof of a surface replacement.
                        // Never seize another application's render layer or move its task.
                        if (includeDiagnostics && self.mouseRouter != null && self.mouseRouter.hasPhysicalExternalDisplay()
                                && self.taskApi != null) {
                            int displayId = self.mouseRouter.getObservedExternalDisplayId();
                            String top = self.taskApi.findTopVisiblePackageOnDisplay(displayId);
                            if (top != null && !top.isEmpty() && !top.equals(io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig.HELPER_PACKAGE)) {
                                diagnostics += "\nDisplay #" + displayId + " · other visible task: " + top + "\n";
                            }
                        }
                        reply.writeString(diagnostics);
                    } finally {
                        Binder.restoreCallingIdentity(identity);
                    }
                    reply.writeInt(beta != null && beta.isPenExternal() ? 1 : 0);
                    reply.writeInt(beta != null && beta.isTouchExternal() ? 1 : 0);
                    if (supportsGlobal) writeGlobalPeripheralConfiguration(reply, beta);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_MOUSE_TARGET: {
                int targetMode = data.readInt();
                int externalDisplayId = data.readInt();
                boolean persist = data.dataAvail() < 4 || data.readInt() != 0;
                if (self.mouseRouter != null &&
                        (targetMode == BridgeProtocol.MOUSE_TARGET_LOCAL || targetMode == BridgeProtocol.MOUSE_TARGET_EXTERNAL)
                        && self.mouseRouter.getEffectiveMouseTargetMode() != targetMode) {
                    self.inputRouter.releaseLocalInputSequences();
                    self.inputRouter.releaseAllHeldKeys();
                }
                int boundCount = (self.mouseRouter != null)
                        ? self.mouseRouter.setMouseTarget(targetMode, externalDisplayId, persist)
                        : 0;
                BetaPeripheralRouter beta = self.betaPeripheralRouter;
                if (beta != null) beta.requestRefresh();
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeInt(boundCount);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_POINTER_SPEED: {
                float sensitivity = data.readFloat();
                boolean ok = self.mouseRouter != null && self.mouseRouter.applyHardwarePointerSpeed(sensitivity);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_HOST_SCREEN_POWER: {
                boolean screenOn = data.readInt() != 0;
                boolean ok = self.services != null && self.services.setPrimaryPhysicalDisplayPower(screenOn);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_LOCAL_IME_FOCUS: {
                boolean focused = data.readInt() != 0;
                int hostDisplayId = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : android.view.Display.DEFAULT_DISPLAY;
                int remoteDispId = (self.remoteBridge != null) ? self.remoteBridge.getActiveDesktopDisplayId() : -1;
                boolean isRemoteHostDisplay = (remoteDispId > 0 && hostDisplayId == remoteDispId);
                if (self.inputRouter != null) {
                    if (remoteDispId <= 0 || !isRemoteHostDisplay) {
                        self.inputRouter.setLocalImeActive(focused);
                    }
                }
                if (self.remoteBridge != null) {
                    if (isRemoteHostDisplay) {
                        self.remoteBridge.setLocalHostTextFieldFocused(focused);
                    } else if (!focused && remoteDispId <= 0) {
                        self.remoteBridge.setLocalHostTextFieldFocused(false);
                    }
                }
                if (focused && self.services != null) {
                    int targetDisplay = (hostDisplayId >= 0)
                            ? hostDisplayId
                            : android.view.Display.DEFAULT_DISPLAY;
                    self.services.focusDisplay(targetDisplay);
                } else if (!focused && self.services != null && self.mouseRouter != null && self.mouseRouter.isHostMouseDisplayAnchored()) {
                    WindowSession focusedWin = self.compositor.getFocusedLiveWindow();
                    if (focusedWin != null && focusedWin.displayId > 0) {
                        self.services.focusDisplay(focusedWin.displayId);
                    }
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_INJECT_REMOTE_TRACKPAD: {
                int action = data.readInt();
                float x = data.readFloat();
                float y = data.readFloat();
                float hScroll = data.readFloat();
                float vScroll = data.readFloat();
                int buttonState = data.readInt();
                boolean ok = self.remoteBridge != null
                        && (data.dataAvail() >= 12
                        ? self.remoteBridge.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState, data.readInt(), data.readLong())
                        : self.remoteBridge.injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState));
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_GET_DAEMON_LOGS: {
                int maxLines = data.readInt();
                String logs = DaemonLogBuffer.snapshotTail(maxLines);
                if (reply != null) reply.writeString(logs);
                return true;
            }
            case BridgeProtocol.TX_SET_REMOTE_MEDIA_CONFIG: {
                boolean micEnabled = data.readInt() != 0;
                boolean cameraEnabled = data.readInt() != 0;
                boolean prevMic = self.config.isRemoteMicEnabled();
                boolean prevCamera = self.config.isRemoteCameraEnabled();
                boolean accepted = self.config.setRemoteMediaConfig(micEnabled, cameraEnabled);
                boolean effectiveCamera = self.config.isRemoteCameraEnabled();
                if (self.remoteBridge != null) {
                    self.remoteBridge.applyRemoteMediaPolicy(
                            micEnabled,
                            effectiveCamera,
                            micEnabled && !prevMic,
                            effectiveCamera && !prevCamera);
                }
                if (reply != null) reply.writeInt(accepted ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_AUDIO_ROUTE_MODE: {
                int mode = data.readInt();
                self.config.setAudioRouteMode(mode);
                if (self.remoteBridge != null) {
                    self.remoteBridge.applyAudioRouteMode(self.config.getAudioRouteMode());
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_LAUNCH_EXTERNAL_DESKTOP: {
                int displayId = data.readInt();
                boolean isWireless = data.readInt() != 0;
                long reservation = data.readLong();
                long launchToken = data.readLong();
                boolean ok = DesktopOwnership.INSTANCE.canLaunchPhysical(reservation, displayId) && self.services != null
                        && self.services.launchExternalDesktopOnDisplay(displayId, isWireless, reservation, launchToken);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_DEX_IME_CONFIG: {
                int displayMode = data.readInt();
                String lockedImeId = data.readString();
                boolean muteHostOnCast = data.readInt() != 0;
                int showWithHardKbd = (data.dataAvail() >= 4)
                        ? data.readInt()
                        : BridgeProtocol.HARD_KBD_SOFT_IME_SYSTEM;
                boolean autoBridgeOnCast = (data.dataAvail() >= 4)
                        ? (data.readInt() != 0)
                        : self.config.isAutoBridgeImeOnCast();
                self.config.updateDexImeConfig(displayMode, lockedImeId, muteHostOnCast, showWithHardKbd, autoBridgeOnCast);
                DexImeManager mgr = self.imeManager;
                if (mgr != null) {
                    mgr.onConfigUpdated();
                }
                Runnable sync = self.imePolicySyncTrigger;
                if (sync != null) {
                    sync.run();
                }
                String activeIme = (mgr != null) ? mgr.getCurrentDefaultImeIdSafe() : "";
                System.out.println("OPALDESK_DEX_IME_CFG mode=" + self.config.getDexImeDisplayMode()
                        + " locked=" + self.config.getDexLockedImeId()
                        + " muteCast=" + self.config.isMuteHostImeOnCast()
                        + " hardKbd=" + self.config.getShowImeWithHardKeyboard()
                        + " autoBridgeCast=" + self.config.isAutoBridgeImeOnCast()
                        + " activeIme=" + activeIme);
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeString(activeIme);
                }
                return true;
            }
            case BridgeProtocol.TX_SET_DEX_IME_SESSION_ACTIVE: {
                boolean active = data.readInt() != 0;
                DexImeManager mgr = self.imeManager;
                if (mgr != null) {
                    mgr.setClientDexSessionActive(active);
                }
                Runnable sync = self.imePolicySyncTrigger;
                if (sync != null) {
                    sync.run();
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_SYSTEM_IME_STATE: {
                DexImeManager mgr = self.imeManager;
                boolean physKbd = self.mouseRouter != null && self.mouseRouter.hasPhysicalKeyboard();
                boolean physExt = self.mouseRouter != null && self.mouseRouter.hasPhysicalExternalDisplay();
                boolean remoteDesktop = self.remoteBridge != null && self.remoteBridge.hasActiveDesktopSession();
                boolean bridgeImeActive = mgr != null && mgr.isBridgeImeConfiguredOrActive();
                boolean lockedSystemIme = io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver.hasLockedSystemIme(self.config);
                int effPolicy = io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver.resolveWindowDisplayImePolicy(
                        physKbd,
                        remoteDesktop,
                        true,
                        self.config.getDexImeDisplayMode(),
                        self.config.isMuteHostImeOnCast(),
                        physExt,
                        bridgeImeActive,
                        self.config.getShowImeWithHardKeyboard(),
                        lockedSystemIme);
                String json = (mgr != null) ? mgr.toStateJson(effPolicy, physKbd) : "{}";
                if (reply != null) reply.writeString(json);
                return true;
            }
            case BridgeProtocol.TX_NOTIFY_BRIDGE_IME_EVENT: {
                int evtType = data.readInt();
                int imeDisplayId = data.readInt();
                int inputType = data.readInt();
                String pkg = data.readString();
                DexImeManager mgr = self.imeManager;
                String yieldedImeId = "";
                if (evtType == BridgeProtocol.BRIDGE_IME_EVT_YIELD_TO_DISPLAY0) {
                    boolean localDesktopPinned = self.mouseRouter != null && self.mouseRouter.isLocalDesktopPinned();
                    boolean hostScreenOff = self.services != null && self.services.isHostScreenOff();
                    if (!localDesktopPinned && !hostScreenOff && mgr != null) {
                        yieldedImeId = mgr.yieldToDisplay0OriginalIme();
                        Runnable sync = self.imePolicySyncTrigger;
                        if (sync != null && !yieldedImeId.isEmpty()) {
                            sync.run();
                        }
                    }
                } else if (evtType == BridgeProtocol.BRIDGE_IME_EVT_SHOW_REQUESTED) {
                    boolean handledRemote = self.remoteBridge != null
                            && self.remoteBridge.onBridgeImeShowRequested(imeDisplayId, pkg != null ? pkg : "", inputType);
                    if (!handledRemote) {
                        WindowSession focused = self.compositor.getFocusedLiveWindow();
                        if (focused != null && focused.isLive()
                                && (imeDisplayId <= 0 || focused.displayId == imeDisplayId)) {
                            int hostType = io.github.lengsukq.opaldesk.daemon.platform.ImmsDumpInspector
                                    .sanitizeHostInputType(inputType);
                            self.helperBridge.pushImeRequest(focused.windowId, true, hostType);
                        }
                    }
                } else if (evtType == BridgeProtocol.BRIDGE_IME_EVT_HIDE_OR_FINISH) {
                    boolean handledRemote = self.remoteBridge != null
                            && self.remoteBridge.onBridgeImeHideRequested(imeDisplayId, pkg != null ? pkg : "");
                    if (!handledRemote) {
                        WindowSession focused = self.compositor.getFocusedLiveWindow();
                        if (focused != null && (imeDisplayId <= 0 || focused.displayId == imeDisplayId)) {
                            self.helperBridge.pushImeRequest(focused.windowId, false, 0);
                        }
                    }
                }
                if (reply != null) {
                    reply.writeInt(1);
                    reply.writeString(yieldedImeId != null ? yieldedImeId : "");
                }
                return true;
            }
            case BridgeProtocol.TX_GET_SECONDARY_USER_APPS: {
                String json = (self.services != null)
                        ? self.services.querySecondaryUserLaunchableAppsJson()
                        : "[]";
                if (reply != null) reply.writeString(json);
                return true;
            }
            case BridgeProtocol.TX_GET_INPUT_BINDINGS:
            case BridgeProtocol.TX_SET_INPUT_BINDINGS:
            case BridgeProtocol.TX_INPUT_BINDING_CAPTURE:
                return InputBindingTransactions.dispatch(code, data, reply, self.config, self.remoteBridge);
            case BridgeProtocol.TX_SET_FORCE_PHONE_SPEAKER: {
                boolean enable = data.readInt() != 0;
                boolean persist = (data.dataAvail() >= 4) ? (data.readInt() != 0) : true;
                boolean preferLocal = (data.dataAvail() >= 4) ? (data.readInt() != 0) : self.config.isPreferLocalAudio();
                if (persist) self.config.setHostAudioPreference(enable, preferLocal);
                // Persist the preference independently of the current display lifetime.
                // A daemon reconnect without an external monitor must not force global speaker audio.
                boolean hasPhysicalDisplay = self.mouseRouter != null && self.mouseRouter.hasPhysicalExternalDisplay();
                boolean ok = false;
                if (self.services != null) {
                    if (enable && preferLocal && !hasPhysicalDisplay) {
                        ok = self.services.setForcePhoneSpeaker(false, true);
                    } else {
                        ok = self.services.setForcePhoneSpeaker(enable, preferLocal);
                    }
                }
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_PREPARE_UNINSTALL: {
                if (data.dataAvail() < 4) return false;
                boolean keepConfig = data.readInt() != 0;
                self.shutdownTrigger.run();
                boolean cleaned = io.github.lengsukq.opaldesk.daemon.util.DaemonStorage.cleanForUninstall(keepConfig);
                if (reply != null) reply.writeInt(cleaned ? 1 : 0);
                new Thread(() -> {
                    SystemClock.sleep(150L);
                    System.exit(0);
                }, "OpalUninstallExit").start();
                return true;
            }
            case BridgeProtocol.TX_SHUTDOWN: {
                System.out.println("OPALDESK_SHUTDOWN_REQUESTED");
                self.shutdownTrigger.run();
                if (reply != null) reply.writeInt(1);
                new Thread(() -> {
                    SystemClock.sleep(150L);
                    System.exit(0);
                }, "OpalBinderExit").start();
                return true;
            }
            default:
                throw new IllegalArgumentException("Unhandled transaction " + code);
        }
    }

    private static void writeGlobalPeripheralConfiguration(Parcel reply, BetaPeripheralRouter beta) {
        reply.writeInt(beta != null && beta.isGlobalRequested() ? 1 : 0);
        reply.writeInt(beta != null ? beta.getGlobalTargetState() : 0);
    }
}
