package io.github.lengsukq.opaldesk.daemon.config;

import io.github.lengsukq.opaldesk.input.FrameRatePolicy;
import io.github.lengsukq.opaldesk.daemon.contract.CastAudioBitrate;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.WindowSnapGeometry;
import io.github.lengsukq.opaldesk.daemon.contract.InputBindingRule;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import io.github.lengsukq.opaldesk.daemon.util.AtomicFiles;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.HARD_MAX_VD;
import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.MIN_MAX_VD;
import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;

final class DaemonSettingsStore {
    private DaemonSettingsStore() {}

    static void loadAll(DaemonConfig self) {
        self.loadMainConf();
        self.profileStore.loadAppLaunchCounts(self.appLaunchCounts);
        self.profileStore.loadAppCustomDpis(self.appCustomDpis);
        self.profileStore.loadAppRenderResolutions(self.appRenderResolutions);
        self.profileStore.loadAppWindowBounds(self.appWindowBounds);
        WindowProfileStore.ImeConfSnapshot imeSnap = self.profileStore.loadImeConf();
        if (imeSnap != null) {
            synchronized (self.lock) {
                self.dexImeDisplayMode = imeSnap.displayMode;
                self.dexLockedImeId = imeSnap.lockedImeId;
                self.muteHostImeOnCast = imeSnap.muteHostOnCast;
                self.showImeWithHardKeyboard = imeSnap.showWithHardKbd;
                self.autoBridgeImeOnCast = imeSnap.autoBridgeImeOnCast;
            }
        }
        String loadedBindings = self.profileStore.loadInputBindingsJson();
        if (loadedBindings != null && !loadedBindings.isEmpty()) {
            try {
                List<InputBindingRule> parsed = InputBindingRule.fromJsonList(loadedBindings);
                synchronized (self.lock) {
                    self.inputBindingsJson = InputBindingRule.toJsonList(parsed);
                }
            } catch (RuntimeException e) {
                System.err.println("OPALDESK_INPUT_BINDINGS_PARSE_WARN: " + e.getMessage());
            }
        }
    }

    static void updateDisplayPrefs(DaemonConfig self, int reqTargetFps, int reqDpiScalePct, int reqSupersampleMode, int reqWindowPreset, int reqFollowOrientation, int reqMouseTouchCompatibility) {
        synchronized (self.lock) {
            if (FrameRatePolicy.isValidTarget(reqTargetFps)) {
                self.targetFps = reqTargetFps;
            }
            if (reqDpiScalePct >= io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MIN_DPI_SCALE_PERCENT && reqDpiScalePct <= io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MAX_DPI_SCALE_PERCENT) {
                self.windowDpiScalePct = reqDpiScalePct;
            }
            if (reqSupersampleMode >= 0) {
                self.windowSupersampleMode = DisplayGeometryUtil.clampWindowSupersampleMode(reqSupersampleMode);
            }
            if (reqWindowPreset >= WindowSnapGeometry.PRESET_PORTRAIT
                    && reqWindowPreset <= WindowSnapGeometry.PRESET_DESKTOP) {
                self.defaultWindowPreset = reqWindowPreset;
            }
            if (reqFollowOrientation == 0 || reqFollowOrientation == 1) {
                self.followAppOrientation = reqFollowOrientation == 1;
            }
            if (reqMouseTouchCompatibility == 0 || reqMouseTouchCompatibility == 1) {
                self.mouseTouchCompatibility = reqMouseTouchCompatibility == 1;
            }
        }
        self.saveMainConf();
    }

    static void updateRuntimeConfig(DaemonConfig self,
            int inputMode, int maxVd, int workW, int workH, int workDpi, int dockInsetDp, int topBarInsetDp,
            int leftDockInsetDp, int rightDockInsetDp, int appBaseDpi, boolean nativeLocalAppDensity) {
        synchronized (self.lock) {
            if (inputMode >= InputContract.INPUT_BACKEND_AUTO && inputMode <= InputContract.INPUT_BACKEND_UHID) {
                self.inputBackendMode = inputMode;
            }
            if (maxVd >= MIN_MAX_VD && maxVd <= HARD_MAX_VD) {
                self.maxActiveDisplays = maxVd;
            }
            if (self.projectionCanvasLease == 0 && workW >= 360 && workH >= 360) {
                self.canvasWidth = DisplayGeometryUtil.alignEven(workW, 360, 4096);
                self.canvasHeight = DisplayGeometryUtil.alignEven(workH, 360, 4096);
            }
            if (self.projectionCanvasLease == 0 && workDpi >= DisplayGeometryUtil.MIN_DPI && workDpi <= DisplayGeometryUtil.MAX_DPI) {
                self.canvasDpi = workDpi;
                self.canvasAppBaseDpi = appBaseDpi > 0 ? DisplayGeometryUtil.clampDpi(appBaseDpi) : workDpi;
                self.canvasNativeLocalAppDensity = appBaseDpi > 0 && nativeLocalAppDensity;
            }
            // Ignore competing phone-view layout/inset updates during a negotiated desktop.
            // Resource limits and input backend updates above still apply.
            boolean matchingCanvas = self.projectionCanvasLease == 0
                    || (!nativeLocalAppDensity && workW == self.projectionCanvasWidth && workH == self.projectionCanvasHeight);
            if (self.projectionCanvasLease != 0 && matchingCanvas
                    && workDpi >= DisplayGeometryUtil.MIN_DPI && workDpi <= DisplayGeometryUtil.MAX_DPI) {
                self.projectionCanvasDpi = workDpi;
                if (appBaseDpi > 0) self.projectionCanvasAppBaseDpi = DisplayGeometryUtil.clampDpi(appBaseDpi);
            }
            if (matchingCanvas && dockInsetDp >= 0) {
                self.dockReservedBottomDp = Math.min(200, dockInsetDp);
            }
            if (matchingCanvas && topBarInsetDp >= 0) {
                self.topBarReservedDp = Math.min(160, topBarInsetDp);
            }
            if (matchingCanvas && leftDockInsetDp >= 0) self.dockReservedLeftDp = Math.min(200, leftDockInsetDp);
            if (matchingCanvas && rightDockInsetDp >= 0) self.dockReservedRightDp = Math.min(200, rightDockInsetDp);
        }
        self.saveMainConf();
    }

    static int recordAppLaunch(DaemonConfig self, String pkg) {
        if (!PackagePolicy.isValidPackageName(pkg)) return 0;
        int next;
        synchronized (self.lock) {
            if (self.appLaunchCounts.size() >= 1024 && !self.appLaunchCounts.containsKey(pkg)) {
                return 0;
            }
            Integer prev = self.appLaunchCounts.get(pkg);
            next = (prev != null ? prev : 0) + 1;
            self.appLaunchCounts.put(pkg, next);
        }
        self.profileStore.saveAppLaunchCounts(self.appLaunchCounts);
        return next;
    }

    static void loadMainConf(DaemonConfig self) {
        if (!self.confFile.isFile()) return;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(self.confFile), StandardCharsets.UTF_8))) {
            String line = br.readLine();
            if (line == null) return;
            String[] parts = line.trim().split(",");
            if (parts.length < 5) return;
            int w = Integer.parseInt(parts[0].trim());
            int h = Integer.parseInt(parts[1].trim());
            int dpi = Integer.parseInt(parts[2].trim());
            int maxVd = Integer.parseInt(parts[3].trim());
            int inMode = Integer.parseInt(parts[4].trim());
            synchronized (self.lock) {
                if (w >= 360 && h >= 360) {
                    self.canvasWidth = DisplayGeometryUtil.alignEven(w, 360, 4096);
                    self.canvasHeight = DisplayGeometryUtil.alignEven(h, 360, 4096);
                }
                self.canvasDpi = DisplayGeometryUtil.clampDpi(dpi);
                self.maxActiveDisplays = Math.max(MIN_MAX_VD, Math.min(HARD_MAX_VD, maxVd));
                if (inMode >= InputContract.INPUT_BACKEND_AUTO && inMode <= InputContract.INPUT_BACKEND_UHID) {
                    self.inputBackendMode = inMode;
                }
                if (parts.length >= 6) {
                    int fps = Integer.parseInt(parts[5].trim());
                    if (FrameRatePolicy.isValidTarget(fps)) self.targetFps = fps;
                }
                if (parts.length >= 7) {
                    int dpiPct = Integer.parseInt(parts[6].trim());
                    if (dpiPct >= io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MIN_DPI_SCALE_PERCENT && dpiPct <= io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MAX_DPI_SCALE_PERCENT) self.windowDpiScalePct = dpiPct;
                }
                if (parts.length >= 8) {
                    int mt = Integer.parseInt(parts[7].trim());
                    self.mouseTargetMode = (mt == InputContract.MOUSE_TARGET_LOCAL)
                            ? InputContract.MOUSE_TARGET_LOCAL
                            : InputContract.MOUSE_TARGET_EXTERNAL;
                }
                if (parts.length >= 9) {
                    int gDpi = Integer.parseInt(parts[8].trim());
                    self.globalCustomDpi = (gDpi >= DisplayGeometryUtil.MIN_DPI && gDpi <= DisplayGeometryUtil.MAX_DPI)
                            ? gDpi : 0;
                }
                if (parts.length >= 10) {
                    self.remoteMicEnabled = Integer.parseInt(parts[9].trim()) != 0;
                }
                if (parts.length >= 11) {
                    self.remoteCameraEnabled = Integer.parseInt(parts[10].trim()) != 0;
                }
                if (parts.length >= 12) {
                    int arm = Integer.parseInt(parts[11].trim());
                    self.audioRouteMode = DaemonConfig.normalizeAudioRouteMode(arm);
                }
                if (parts.length >= 13) {
                    self.windowSupersampleMode = DisplayGeometryUtil.clampWindowSupersampleMode(
                            Integer.parseInt(parts[12].trim()));
                }
                if (parts.length >= 14) {
                    self.forcePhoneSpeaker = Integer.parseInt(parts[13].trim()) != 0;
                }
                if (parts.length >= 15) {
                    self.preferLocalAudio = Integer.parseInt(parts[14].trim()) != 0;
                }
                if (parts.length >= 16) {
                    int mode = Integer.parseInt(parts[15].trim());
                    if (mode >= 0 && mode <= 2) self.resourceMode = mode;
                }
                if (parts.length >= 17) {
                    self.castAudioBitrate = CastAudioBitrate.normalize(Integer.parseInt(parts[16].trim()));
                }
                if (parts.length >= 18) {
                    self.pseudoBlackoutPreferred = "1".equals(parts[17].trim());
                }
                if (parts.length >= 19) {
                    self.defaultWindowPreset = WindowSnapGeometry.normalizeInitialWindowPreset(Integer.parseInt(parts[18].trim()));
                }
                if (parts.length >= 20) {
                    self.followAppOrientation = "1".equals(parts[19].trim());
                }
                if (parts.length >= 21) {
                    self.mouseTouchCompatibility = "1".equals(parts[20].trim());
                }
            }
        } catch (IOException | NumberFormatException e) {
            System.err.println("OPALDESK_CONF_LOAD_WARN: " + e.getMessage());
        }
    }

    static void saveMainConf(DaemonConfig self) {
        synchronized (self.ioLock) {
            String content;
            synchronized (self.lock) {
                content = self.canvasWidth + "," + self.canvasHeight + "," + self.canvasDpi + ","
                        + self.maxActiveDisplays + "," + self.inputBackendMode + ","
                        + self.targetFps + "," + self.windowDpiScalePct + "," + self.mouseTargetMode + ","
                        + self.globalCustomDpi + ","
                        + (self.remoteMicEnabled ? 1 : 0) + ","
                        + (self.remoteCameraEnabled ? 1 : 0) + ","
                        + self.audioRouteMode + ","
                        + self.windowSupersampleMode + ","
                        + (self.forcePhoneSpeaker ? 1 : 0) + "," + (self.preferLocalAudio ? 1 : 0) + ","
                        + self.resourceMode + "," + self.castAudioBitrate + "," + (self.pseudoBlackoutPreferred ? 1 : 0)
                        + "," + self.defaultWindowPreset + "," + (self.followAppOrientation ? 1 : 0)
                        + "," + (self.mouseTouchCompatibility ? 1 : 0) + "\n";
            }
            try {
                AtomicFiles.writeAtomicUtf8(self.confFile, content, AtomicFiles.MODE_OWNER_RW);
            } catch (IOException e) {
                System.err.println("OPALDESK_CONF_SAVE_WARN: " + e.getMessage());
            }
        }
    }

}
