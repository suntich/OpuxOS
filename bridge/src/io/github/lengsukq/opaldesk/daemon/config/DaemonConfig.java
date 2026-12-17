package io.github.lengsukq.opaldesk.daemon.config;

import io.github.lengsukq.opaldesk.daemon.contract.CastAudioBitrate;
import io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.WindowSnapGeometry;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.contract.InputBindingRule;
import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import io.github.lengsukq.opaldesk.daemon.util.DaemonStorage;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * OEM-agnostic persistent daemon configuration ({@code /data/local/tmp/opaldesk/config/opaldesk_v2.conf},
 * {@code /data/local/tmp/opaldesk/config/opaldesk_app_dpis.conf},
 * and {@code /data/local/tmp/opaldesk/config/opaldesk_app_bounds.conf}) and package safety policy.
 *
 * <p>Contains zero vendor-specific (MIUI/HyperOS/ColorOS/OneUI) package hardcodes.
 */
public final class DaemonConfig {
    public static final String DEFAULT_CONF_PATH = DaemonStorage.CONFIG + "/opaldesk_v2.conf";
    public static final String DEFAULT_LAUNCH_COUNTS_PATH = DaemonStorage.CONFIG + "/opaldesk_app_counts.conf";
    public static final String DEFAULT_APP_DPIS_PATH = DaemonStorage.CONFIG + "/opaldesk_app_dpis.conf";
    public static final String DEFAULT_APP_BOUNDS_PATH = DaemonStorage.CONFIG + "/opaldesk_app_bounds.conf";
    public static final String DEFAULT_IME_CONF_PATH = DaemonStorage.CONFIG + "/opaldesk_ime.conf";
    public static final String DEFAULT_IME_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_ime_backup.conf";
    public static final String DEFAULT_COMPAT_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_compat_backup.conf";
    public static final String DEFAULT_AUDIO_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_audio_backup.conf";
    public static final String DEFAULT_EXT_DISPLAY_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_ext_display_backup.conf";
    public static final String DEFAULT_EXT_IME_POLICY_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_ext_ime_policy_backup.conf";
    public static final String DEFAULT_BLACKOUT_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_blackout_backup.conf";
    public static final String DEFAULT_ROOT_ENHANCE_BACKUP_PATH = DaemonStorage.BACKUP + "/opaldesk_root_enhance_backup.conf";
    public static final String DEFAULT_INPUT_BINDINGS_PATH = DaemonStorage.CONFIG + "/opaldesk_input_bindings.json";
    // Persisted downlink routing mode; only an explicit ALL selects device-wide audio.
    public static final int AUDIO_ROUTE_ALL_TO_DEX = 0;
    public static final int AUDIO_ROUTE_SPLIT_BY_APP = 1;

    static int normalizeAudioRouteMode(int mode) {
        return mode == AUDIO_ROUTE_ALL_TO_DEX ? AUDIO_ROUTE_ALL_TO_DEX : AUDIO_ROUTE_SPLIT_BY_APP;
    }

    public static final int DEFAULT_ROOTLESS_MAX_VD = 6;
    public static final int DEFAULT_ROOT_ENHANCED_MAX_VD = 10;
    public static final int MIN_MAX_VD = 2;
    public static final int HARD_MAX_VD = 12;

    /** Normalized last-closed window geometry for a package (adapts across display resolutions). */
    public static final class SavedWindowBounds {
        public final float leftRatio;
        public final float topRatio;
        public final float rightRatio;
        public final float bottomRatio;
        public final String presentation;
        public final boolean userAdjusted;

        public SavedWindowBounds(
                float leftRatio,
                float topRatio,
                float rightRatio,
                float bottomRatio,
                String presentation) {
            this(leftRatio, topRatio, rightRatio, bottomRatio, presentation, true);
        }

        public SavedWindowBounds(float leftRatio, float topRatio, float rightRatio,
                float bottomRatio, String presentation, boolean userAdjusted) {
            this.leftRatio = clampRatio(leftRatio, -0.5f, 0.95f);
            this.topRatio = clampRatio(topRatio, 0.0f, 0.95f);
            this.rightRatio = clampRatio(rightRatio, this.leftRatio + 0.10f, 1.5f);
            this.bottomRatio = clampRatio(bottomRatio, this.topRatio + 0.10f, 1.2f);
            this.presentation = (presentation != null && !presentation.isEmpty())
                    ? presentation : WindowContract.PRES_FLOATING;
            this.userAdjusted = userAdjusted;
        }

        private static float clampRatio(float v, float lo, float hi) {
            if (!Float.isFinite(v)) return lo;
            return Math.max(lo, Math.min(hi, v));
        }

        public IntRect toCanvasRect(int canvasW, int canvasH, int canvasDpi) {
            return toCanvasRect(canvasW, canvasH, canvasDpi, DisplayGeometryUtil.TOP_BAR_HEIGHT_DP);
        }

        public IntRect toCanvasRect(int canvasW, int canvasH, int canvasDpi, int topBarInsetDp) {
            int w = Math.max(360, canvasW);
            int h = Math.max(360, canvasH);
            int l = Math.round(leftRatio * w);
            int t = Math.round(topRatio * h);
            int r = Math.round(rightRatio * w);
            int b = Math.round(bottomRatio * h);
            return WindowSnapGeometry.clampWindowFrame(new IntRect(l, t, r, b), w, h, canvasDpi, topBarInsetDp);
        }

        public static SavedWindowBounds fromCanvasRect(
                IntRect frame, int canvasW, int canvasH, String presentation) {
            return fromCanvasRect(frame, canvasW, canvasH, presentation, true);
        }

        public static SavedWindowBounds fromCanvasRect(
                IntRect frame, int canvasW, int canvasH, String presentation, boolean userAdjusted) {
            if (frame == null || frame.isEmpty() || canvasW <= 0 || canvasH <= 0) return null;
            return new SavedWindowBounds(
                    frame.left / (float) canvasW,
                    frame.top / (float) canvasH,
                    frame.right / (float) canvasW,
                    frame.bottom / (float) canvasH,
                    presentation, userAdjusted);
        }

        @Override public boolean equals(Object obj) {
            if (!(obj instanceof SavedWindowBounds)) return false;
            SavedWindowBounds b = (SavedWindowBounds) obj;
            return Float.compare(leftRatio, b.leftRatio) == 0 && Float.compare(topRatio, b.topRatio) == 0
                    && Float.compare(rightRatio, b.rightRatio) == 0 && Float.compare(bottomRatio, b.bottomRatio) == 0
                    && presentation.equals(b.presentation) && userAdjusted == b.userAdjusted;
        }
        @Override public int hashCode() {
            return java.util.Objects.hash(leftRatio, topRatio, rightRatio, bottomRatio, presentation, userAdjusted);
        }
    }

    public boolean isPseudoBlackoutPreferred() {
        synchronized (lock) { return pseudoBlackoutPreferred; }
    }

    public void setPseudoBlackoutPreferred(boolean preferred) {
        synchronized (lock) { pseudoBlackoutPreferred = preferred; }
        saveMainConf();
    }

    public int getCastAudioBitrate() {
        synchronized (lock) { return castAudioBitrate; }
    }

    public void setCastAudioBitrate(int bitrate) {
        synchronized (lock) {
            castAudioBitrate = CastAudioBitrate.normalize(bitrate);
        }
        saveMainConf();
    }

    public int resolveEffectiveWindowScalePct(String pkg) {
        synchronized (lock) {
            Integer perApp = appCustomDpis.get(pkg);
            return perApp != null && io.github.lengsukq.opaldesk.input.DisplayTuningBounds.isAppScalePercent(perApp)
                    ? io.github.lengsukq.opaldesk.input.DisplayTuningBounds.decodeAppScalePercent(perApp)
                    : windowDpiScalePct;
        }
    }

    /** Universal AOSP package validation & system task protection rules. */
    public static final class PackagePolicy {
        private static final Pattern PKG_PATTERN = Pattern.compile("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$");
        private static final Pattern CLS_PATTERN = Pattern.compile("^[a-zA-Z0-9_$]+(\\.[a-zA-Z0-9_$]+)+$");
        private static final Pattern IME_ID_PATTERN = Pattern.compile(
                "^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+/(\\.?[a-zA-Z0-9_$]+(\\.[a-zA-Z0-9_$]+)*)$");

        private static final Set<String> CORE_BLOCKED_PKGS = Set.of(
                "android",
                BridgeBuildConfig.HELPER_PACKAGE,
                "com.android.systemui",
                "com.android.phone",
                "com.android.server.telecom"
        );

        /**
         * Standard AOSP system utility packages that do not play background media and should not be
         * killed via {@code am force-stop} on window close (avoids disrupting system services or
         * unrelated host Display 0 tasks).
         */
        private static final Set<String> NO_FORCE_STOP_ON_CLOSE_PKGS = Set.of(
                "com.android.settings"
        );

        private PackagePolicy() {}

        public static boolean isValidPackageName(String pkg) {
            return pkg != null && pkg.length() >= 3 && pkg.length() <= 160 && PKG_PATTERN.matcher(pkg).matches();
        }

        public static boolean isValidClassName(String cls) {
            return cls != null && cls.length() >= 3 && cls.length() <= 220 && CLS_PATTERN.matcher(cls).matches();
        }

        public static boolean isValidImeId(String imeId) {
            return imeId != null && imeId.length() >= 5 && imeId.length() <= 240 && IME_ID_PATTERN.matcher(imeId).matches();
        }

        public static boolean isBlockedWindowPkg(String pkg) {
            if (!isValidPackageName(pkg) || CORE_BLOCKED_PKGS.contains(pkg)) return true;
            return pkg.contains("permissioncontroller")
                    || pkg.contains("packageinstaller")
                    || pkg.contains("keyguard");
        }

        public static boolean shouldSkipForceStopOnClose(String pkg) {
            return pkg != null && NO_FORCE_STOP_ON_CLOSE_PKGS.contains(pkg);
        }
    }

    final Object lock = new Object();
    final Object ioLock = new Object();
    final File confFile;
    private final File imeBackupFile;
    private final File compatBackupFile;
    private final File audioBackupFile;
    private final File extDisplayBackupFile;
    private final File extImePolicyBackupFile;
    private final File blackoutBackupFile;
    private final File rootEnhanceBackupFile;
    final WindowProfileStore profileStore;
    final Map<String, Integer> appLaunchCounts = new HashMap<>();
    final Map<String, Integer> appCustomDpis = new LinkedHashMap<>();
    final Map<String, int[]> appRenderResolutions = new LinkedHashMap<>();
    final Map<String, SavedWindowBounds> appWindowBounds = new LinkedHashMap<>();
    static final long BOUNDS_MIN_WRITE_NS = 3_000_000_000L;
    static final long BOUNDS_DEBOUNCE_MS = 800L;
    long lastBoundsWriteNs = Long.MIN_VALUE;
    java.util.concurrent.ScheduledExecutorService boundsWriter;
    java.util.concurrent.ScheduledFuture<?> pendingBoundsWrite;
    long boundsWriteGeneration;

    public volatile boolean shuttingDown = false;
    int canvasWidth = 1920;
    int canvasHeight = 1200;
    int canvasDpi = 240;
    // Runtime application density is independent of scaled desktop chrome.
    int canvasAppBaseDpi;
    boolean canvasNativeLocalAppDensity;
    // Ephemeral negotiated desktop geometry, owned by the exclusive Moonlight lease.
    long projectionCanvasLease;
    int projectionCanvasWidth, projectionCanvasHeight, projectionCanvasDpi;
    int projectionCanvasAppBaseDpi;
    int dockReservedBottomDp = DisplayGeometryUtil.DOCK_RESERVED_BOTTOM_DP;
    int dockReservedLeftDp;
    int dockReservedRightDp;
    int topBarReservedDp = DisplayGeometryUtil.TOP_BAR_HEIGHT_DP;
    int maxActiveDisplays = DEFAULT_ROOTLESS_MAX_VD;
    int resourceMode = 0;
    int inputBackendMode = InputContract.INPUT_BACKEND_AUTO;
    int targetFps = 0; // 0 = auto match display refresh rate
    int windowDpiScalePct = 100; // 85=compact, 100=standard/auto, 115=large
    int windowSupersampleMode = DisplayGeometryUtil.WINDOW_SUPERSAMPLE_COMPAT;
    int defaultWindowPreset = WindowSnapGeometry.PRESET_PORTRAIT;
    boolean followAppOrientation = true;
    boolean mouseTouchCompatibility = false;
    int globalCustomDpi = 0; // 0 = auto (use profile + scalePct), 120..560 = fixed global DPI
    int mouseTargetMode = InputContract.MOUSE_TARGET_EXTERNAL;
    private boolean rootEnhanced = false;
    private boolean secureCaptureEnabled = false;
    boolean remoteMicEnabled = false;
    boolean remoteCameraEnabled = false;
    int audioRouteMode = AUDIO_ROUTE_SPLIT_BY_APP;
    int castAudioBitrate = CastAudioBitrate.DEFAULT;
    boolean pseudoBlackoutPreferred;
    boolean forcePhoneSpeaker = false;
    boolean preferLocalAudio = false;
    int dexImeDisplayMode = InputContract.DEX_IME_DISPLAY_AUTO;
    String dexLockedImeId = "";
    boolean muteHostImeOnCast = false;
    int showImeWithHardKeyboard = InputContract.HARD_KBD_SOFT_IME_SYSTEM;
    boolean autoBridgeImeOnCast = true;
    String inputBindingsJson = InputBindingRule.toJsonList(InputBindingRule.defaultRules());

    public DaemonConfig() {
        this(new File(DEFAULT_CONF_PATH));
    }

    public DaemonConfig(File confFile) {
        this.confFile = (confFile != null) ? confFile : new File(DEFAULT_CONF_PATH);
        File resolvedCountsFile = deriveSiblingFile(this.confFile, "opaldesk_app_counts.conf", DEFAULT_LAUNCH_COUNTS_PATH);
        File appDpisFile = deriveSiblingFile(this.confFile, "opaldesk_app_dpis.conf", DEFAULT_APP_DPIS_PATH);
        File appBoundsFile = deriveSiblingFile(this.confFile, "opaldesk_app_bounds.conf", DEFAULT_APP_BOUNDS_PATH);
        File imeConfFile = deriveSiblingFile(this.confFile, "opaldesk_ime.conf", DEFAULT_IME_CONF_PATH);
        File inputBindingsFile = deriveSiblingFile(
                this.confFile, "opaldesk_input_bindings.json", DEFAULT_INPUT_BINDINGS_PATH);
        this.imeBackupFile = deriveSiblingFile(this.confFile, "opaldesk_ime_backup.conf", DEFAULT_IME_BACKUP_PATH);
        this.compatBackupFile = deriveSiblingFile(this.confFile, "opaldesk_compat_backup.conf", DEFAULT_COMPAT_BACKUP_PATH);
        this.audioBackupFile = deriveSiblingFile(this.confFile, "opaldesk_audio_backup.conf", DEFAULT_AUDIO_BACKUP_PATH);
        this.extDisplayBackupFile = deriveSiblingFile(
                this.confFile, "opaldesk_ext_display_backup.conf", DEFAULT_EXT_DISPLAY_BACKUP_PATH);
        this.extImePolicyBackupFile = deriveSiblingFile(
                this.confFile, "opaldesk_ext_ime_policy_backup.conf", DEFAULT_EXT_IME_POLICY_BACKUP_PATH);
        this.blackoutBackupFile = deriveSiblingFile(
                this.confFile, "opaldesk_blackout_backup.conf", DEFAULT_BLACKOUT_BACKUP_PATH);
        this.rootEnhanceBackupFile = deriveSiblingFile(
                this.confFile, "opaldesk_root_enhance_backup.conf", DEFAULT_ROOT_ENHANCE_BACKUP_PATH);
        this.profileStore = new WindowProfileStore(
                lock, ioLock, resolvedCountsFile,
                appDpisFile, appBoundsFile, imeConfFile, inputBindingsFile);
    }

    private static File deriveSiblingFile(File confFile, String fileName, String defaultPath) {
        if (confFile != null && confFile.getParentFile() != null) {
            if (DEFAULT_CONF_PATH.equals(confFile.getAbsolutePath())) return new File(defaultPath);
            return new File(confFile.getParentFile(), fileName);
        }
        return new File(defaultPath);
    }

    public void loadAll() {
        DaemonSettingsStore.loadAll(this);
    }

    public String getInputBindingsJson() {
        synchronized (lock) { return inputBindingsJson; }
    }

    public String setInputBindingsJson(String rawJson) {
        String normalized;
        if (rawJson == null || rawJson.trim().isEmpty()) {
            normalized = InputBindingRule.toJsonList(InputBindingRule.defaultRules());
        } else {
            List<InputBindingRule> parsed = InputBindingRule.fromJsonList(rawJson);
            normalized = InputBindingRule.toJsonList(parsed);
        }
        synchronized (lock) {
            this.inputBindingsJson = normalized;
        }
        profileStore.saveInputBindingsJson(normalized);
        return normalized;
    }

    public File getImeBackupFile() {
        return imeBackupFile;
    }

    public File getCompatBackupFile() {
        return compatBackupFile;
    }

    public File getAudioBackupFile() {
        return audioBackupFile;
    }

    public File getExtDisplayBackupFile() {
        return extDisplayBackupFile;
    }

    public File getExtImePolicyBackupFile() {
        return extImePolicyBackupFile;
    }

    public File getBlackoutBackupFile() {
        return blackoutBackupFile;
    }

    public File getRootEnhanceBackupFile() {
        return rootEnhanceBackupFile;
    }

    public int getDexImeDisplayMode() {
        synchronized (lock) { return dexImeDisplayMode; }
    }

    public String getDexLockedImeId() {
        synchronized (lock) { return dexLockedImeId; }
    }

    public boolean isMuteHostImeOnCast() {
        synchronized (lock) { return muteHostImeOnCast; }
    }

    public int getShowImeWithHardKeyboard() {
        synchronized (lock) { return showImeWithHardKeyboard; }
    }

    public boolean isAutoBridgeImeOnCast() {
        synchronized (lock) { return autoBridgeImeOnCast; }
    }

    public void updateDexImeConfig(
            int displayMode,
            String lockedImeId,
            boolean muteHostOnCast,
            int showWithHardKbd) {
        updateDexImeConfig(displayMode, lockedImeId, muteHostOnCast, showWithHardKbd, isAutoBridgeImeOnCast());
    }

    public void updateDexImeConfig(
            int displayMode,
            String lockedImeId,
            boolean muteHostOnCast,
            int showWithHardKbd,
            boolean autoBridgeOnCast) {
        int clampedMode = (displayMode >= InputContract.DEX_IME_DISPLAY_AUTO
                && displayMode <= InputContract.DEX_IME_DISPLAY_FALLBACK_HOST)
                ? displayMode
                : InputContract.DEX_IME_DISPLAY_AUTO;
        String cleanIme = (lockedImeId != null) ? lockedImeId.trim() : "";
        if (!cleanIme.isEmpty() && !PackagePolicy.isValidImeId(cleanIme)) {
            cleanIme = "";
        }
        int clampedHardKbd = (showWithHardKbd == InputContract.HARD_KBD_SOFT_IME_HIDE
                || showWithHardKbd == InputContract.HARD_KBD_SOFT_IME_SHOW)
                ? showWithHardKbd
                : InputContract.HARD_KBD_SOFT_IME_SYSTEM;
        WindowProfileStore.ImeConfSnapshot snap;
        synchronized (lock) {
            this.dexImeDisplayMode = clampedMode;
            this.dexLockedImeId = cleanIme;
            this.muteHostImeOnCast = muteHostOnCast;
            this.showImeWithHardKeyboard = clampedHardKbd;
            this.autoBridgeImeOnCast = autoBridgeOnCast;
            snap = new WindowProfileStore.ImeConfSnapshot(
                    dexImeDisplayMode, dexLockedImeId, muteHostImeOnCast, showImeWithHardKeyboard, autoBridgeImeOnCast);
        }
        profileStore.saveImeConf(snap);
    }

    public int getCanvasWidth() {
        synchronized (lock) { return projectionCanvasLease != 0 ? projectionCanvasWidth : canvasWidth; }
    }

    public int getCanvasHeight() {
        synchronized (lock) { return projectionCanvasLease != 0 ? projectionCanvasHeight : canvasHeight; }
    }

    public int getCanvasDpi() {
        synchronized (lock) { return projectionCanvasLease != 0 ? projectionCanvasDpi : canvasDpi; }
    }

    public int getCanvasAppBaseDpi() {
        synchronized (lock) {
            return projectionCanvasLease != 0 ? projectionCanvasAppBaseDpi
                    : (canvasAppBaseDpi > 0 ? canvasAppBaseDpi : canvasDpi);
        }
    }

    public boolean usesNativeLocalAppDensity() {
        synchronized (lock) { return projectionCanvasLease == 0 && canvasNativeLocalAppDensity; }
    }

    public boolean beginProjectionCanvas(long lease, int width, int height, int dpi) {
        synchronized (lock) {
            if (lease <= 0 || projectionCanvasLease != 0 || width < 320 || height < 240
                    || width > 4096 || height > 4096 || (width & 1) != 0 || (height & 1) != 0) return false;
            projectionCanvasWidth = width;
            projectionCanvasHeight = height;
            projectionCanvasDpi = DisplayGeometryUtil.clampDpi(dpi);
            projectionCanvasAppBaseDpi = projectionCanvasDpi;
            projectionCanvasLease = lease;
            return true;
        }
    }

    public void endProjectionCanvas(long lease) {
        synchronized (lock) {
            if (lease != 0 && projectionCanvasLease == lease) projectionCanvasLease = 0;
        }
    }

    public int getDockReservedBottomDp() {
        synchronized (lock) { return dockReservedBottomDp; }
    }
    public int getDockReservedLeftDp() {
        synchronized (lock) { return dockReservedLeftDp; }
    }
    public int getDockReservedRightDp() {
        synchronized (lock) { return dockReservedRightDp; }
    }

    public int getTopBarReservedDp() {
        synchronized (lock) { return topBarReservedDp; }
    }

    public int getMaxActiveDisplays() {
        synchronized (lock) { return maxActiveDisplays; }
    }

    public int getResourceMode() { synchronized (lock) { return resourceMode; } }

    public void setResourceMode(int mode) {
        if (mode < 0 || mode > 2) return;
        synchronized (lock) { resourceMode = mode; }
        saveMainConf();
    }

    public int getInputBackendMode() {
        synchronized (lock) { return inputBackendMode; }
    }

    public int getTargetFps() {
        synchronized (lock) { return targetFps; }
    }

    public int getWindowDpiScalePct() {
        synchronized (lock) { return windowDpiScalePct; }
    }

    public int getWindowSupersampleMode() {
        synchronized (lock) { return windowSupersampleMode; }
    }

    public int getDefaultWindowPreset() {
        synchronized (lock) { return defaultWindowPreset; }
    }

    public boolean isFollowAppOrientation() {
        synchronized (lock) { return followAppOrientation; }
    }

    public boolean isMouseTouchCompatibility() {
        synchronized (lock) { return mouseTouchCompatibility; }
    }

    public int getGlobalCustomDpi() {
        synchronized (lock) { return globalCustomDpi; }
    }

    public void setGlobalCustomDpi(int dpi) {
        WindowProfileSettings.setGlobalCustomDpi(this, dpi);
    }

    public int getAppCustomDpi(String pkg) {
        return WindowProfileSettings.getAppCustomDpi(this, pkg);
    }

    /**
     * Resolves the effective custom DPI override for {@code pkg}:
     * per-app custom DPI takes precedence over global custom DPI; returns {@code 0} for Auto mode.
     */
    public int resolveEffectiveCustomDpi(String pkg) {
        return WindowProfileSettings.resolveEffectiveCustomDpi(this, pkg);
    }

    public void setAppCustomDpi(String pkg, int dpi) {
        WindowProfileSettings.setAppCustomDpi(this, pkg, dpi);
    }

    public void replaceAllAppCustomDpis(Map<String, Integer> nextMap) {
        WindowProfileSettings.replaceAllAppCustomDpis(this, nextMap);
    }

    public Map<String, Integer> getAllAppCustomDpisSnapshot() {
        synchronized (lock) {
            return new LinkedHashMap<>(appCustomDpis);
        }
    }

    /** Window-memory keys isolate Android user profiles and independently opened windows. */
    public static boolean isValidWindowBoundsKey(String key) {
        return WindowProfileSettings.isValidWindowBoundsKey(key);
    }

    public static boolean isValidAppRenderResolution(int width, int height) {
        return WindowProfileSettings.isValidAppRenderResolution(width, height);
    }

    public int[] getAppRenderResolution(String pkg) {
        synchronized (lock) {
            int[] spec = appRenderResolutions.get(pkg);
            return spec == null ? null : spec.clone();
        }
    }

    public boolean hasAppRenderResolution(String pkg) {
        synchronized (lock) { return appRenderResolutions.containsKey(pkg); }
    }

    public boolean setAppRenderResolution(String pkg, int width, int height) {
        return WindowProfileSettings.setAppRenderResolution(this, pkg, width, height);
    }

    public SavedWindowBounds getSavedWindowBounds(String pkg) {
        if (!isValidWindowBoundsKey(pkg)) return null;
        synchronized (lock) {
            return appWindowBounds.get(pkg);
        }
    }

    public void rememberWindowBounds(String pkg, IntRect frame, int curCanvasW, int curCanvasH, String presentation) {
        rememberWindowBounds(pkg, frame, curCanvasW, curCanvasH, presentation, true);
    }

    public void rememberWindowBounds(String pkg, IntRect frame, int curCanvasW, int curCanvasH,
            String presentation, boolean userAdjusted) {
        WindowProfileSettings.rememberWindowBounds(this, pkg, frame, curCanvasW, curCanvasH, presentation, userAdjusted);
    }

    public void flushPendingWindowBounds() {
        WindowProfileSettings.flushPendingWindowBounds(this);
    }

    /** Slot synchronization overrides only apps that actually have saved bounds. */
    public void mergeWindowBounds(Map<String, SavedWindowBounds> nextMap) {
        WindowProfileSettings.mergeWindowBounds(this, nextMap);
    }

    public void replaceAllWindowBounds(Map<String, SavedWindowBounds> nextMap) {
        WindowProfileSettings.replaceAllWindowBounds(this, nextMap);
    }

    public Map<String, SavedWindowBounds> getAllSavedWindowBoundsSnapshot() {
        synchronized (lock) {
            return new LinkedHashMap<>(appWindowBounds);
        }
    }

    public String toAdvancedStateJson() {
        synchronized (lock) {
            return WindowProfileStore.toAdvancedStateJson(globalCustomDpi, appCustomDpis, appWindowBounds);
        }
    }

    public int getMouseTargetMode() {
        synchronized (lock) { return mouseTargetMode; }
    }

    public void setMouseTargetMode(int mode) {
        synchronized (lock) {
            this.mouseTargetMode = (mode == InputContract.MOUSE_TARGET_LOCAL)
                    ? InputContract.MOUSE_TARGET_LOCAL
                    : InputContract.MOUSE_TARGET_EXTERNAL;
        }
        saveMainConf();
    }

    public void updateDisplayPrefs(int reqTargetFps, int reqDpiScalePct) {
        updateDisplayPrefs(reqTargetFps, reqDpiScalePct, -1);
    }

    public void updateDisplayPrefs(int reqTargetFps, int reqDpiScalePct, int reqSupersampleMode) {
        updateDisplayPrefs(reqTargetFps, reqDpiScalePct, reqSupersampleMode, -1);
    }

    public void updateDisplayPrefs(int reqTargetFps, int reqDpiScalePct, int reqSupersampleMode, int reqWindowPreset) {
        updateDisplayPrefs(reqTargetFps, reqDpiScalePct, reqSupersampleMode, reqWindowPreset, -1);
    }

    public void updateDisplayPrefs(int reqTargetFps, int reqDpiScalePct, int reqSupersampleMode, int reqWindowPreset, int reqFollowOrientation) {
        updateDisplayPrefs(reqTargetFps, reqDpiScalePct, reqSupersampleMode, reqWindowPreset, reqFollowOrientation, -1);
    }

    public void updateDisplayPrefs(int reqTargetFps, int reqDpiScalePct, int reqSupersampleMode, int reqWindowPreset, int reqFollowOrientation, int reqMouseTouchCompatibility) {
        DaemonSettingsStore.updateDisplayPrefs(this, reqTargetFps, reqDpiScalePct, reqSupersampleMode, reqWindowPreset,
                reqFollowOrientation, reqMouseTouchCompatibility);
    }

    public boolean isRootEnhanced() {
        synchronized (lock) { return rootEnhanced; }
    }

    public boolean isSecureCaptureEnabled() {
        synchronized (lock) { return secureCaptureEnabled; }
    }

    public boolean isRemoteMicEnabled() {
        synchronized (lock) { return remoteMicEnabled; }
    }

    public boolean isRemoteCameraEnabled() {
        synchronized (lock) { return rootEnhanced && remoteCameraEnabled; }
    }

    public boolean setRemoteMediaConfig(boolean micEnabled, boolean cameraEnabled) {
        boolean accepted;
        synchronized (lock) {
            this.remoteMicEnabled = micEnabled;
            accepted = !cameraEnabled || this.rootEnhanced;
            this.remoteCameraEnabled = this.rootEnhanced && cameraEnabled;
        }
        saveMainConf();
        return accepted;
    }

    public int getAudioRouteMode() {
        synchronized (lock) { return audioRouteMode; }
    }

    public void setAudioRouteMode(int mode) {
        int clamped = normalizeAudioRouteMode(mode);
        synchronized (lock) {
            this.audioRouteMode = clamped;
        }
        saveMainConf();
    }

    public boolean isForcePhoneSpeaker() {
        synchronized (lock) { return forcePhoneSpeaker; }
    }

    public void setForcePhoneSpeaker(boolean enabled) {
        setHostAudioPreference(enabled, isPreferLocalAudio());
    }

    public boolean isPreferLocalAudio() {
        synchronized (lock) { return preferLocalAudio; }
    }

    public void setHostAudioPreference(boolean enabled, boolean preferLocal) {
        synchronized (lock) {
            this.forcePhoneSpeaker = enabled;
            this.preferLocalAudio = preferLocal;
        }
        saveMainConf();
    }

    public void markRootEnhanced(boolean enhanced, boolean secureCapture) {
        synchronized (lock) {
            this.rootEnhanced = enhanced;
            this.secureCaptureEnabled = secureCapture;
            if (!enhanced) {
                this.remoteCameraEnabled = false;
            }
            if (enhanced && this.maxActiveDisplays == DEFAULT_ROOTLESS_MAX_VD) {
                this.maxActiveDisplays = DEFAULT_ROOT_ENHANCED_MAX_VD;
            }
        }
    }

    public void updateRuntimeConfig(int inputMode, int maxVd, int workW, int workH, int workDpi) {
        updateRuntimeConfig(inputMode, maxVd, workW, workH, workDpi, -1, -1);
    }

    public void updateRuntimeConfig(int inputMode, int maxVd, int workW, int workH, int workDpi, int dockInsetDp) {
        updateRuntimeConfig(inputMode, maxVd, workW, workH, workDpi, dockInsetDp, -1);
    }

    public void updateRuntimeConfig(
            int inputMode, int maxVd, int workW, int workH, int workDpi, int dockInsetDp, int topBarInsetDp) {
        updateRuntimeConfig(inputMode, maxVd, workW, workH, workDpi, dockInsetDp, topBarInsetDp, -1, -1);
    }

    public void updateRuntimeConfig(
            int inputMode, int maxVd, int workW, int workH, int workDpi, int dockInsetDp, int topBarInsetDp,
            int leftDockInsetDp, int rightDockInsetDp) {
        updateRuntimeConfig(inputMode, maxVd, workW, workH, workDpi, dockInsetDp, topBarInsetDp,
                leftDockInsetDp, rightDockInsetDp, -1, false);
    }

    public void updateRuntimeConfig(
            int inputMode, int maxVd, int workW, int workH, int workDpi, int dockInsetDp, int topBarInsetDp,
            int leftDockInsetDp, int rightDockInsetDp, int appBaseDpi, boolean nativeLocalAppDensity) {
        DaemonSettingsStore.updateRuntimeConfig(this, inputMode, maxVd, workW, workH, workDpi, dockInsetDp,
                topBarInsetDp, leftDockInsetDp, rightDockInsetDp, appBaseDpi, nativeLocalAppDensity);
    }

    public int getAppLaunchCount(String pkg) {
        if (!PackagePolicy.isValidPackageName(pkg)) return 0;
        synchronized (lock) {
            Integer c = appLaunchCounts.get(pkg);
            return c != null ? c : 0;
        }
    }

    public int recordAppLaunch(String pkg) {
        return DaemonSettingsStore.recordAppLaunch(this, pkg);
    }

    void loadMainConf() {
        DaemonSettingsStore.loadMainConf(this);
    }

    public void saveMainConf() {
        DaemonSettingsStore.saveMainConf(this);
    }
}
