package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.daemon.contract.DisplayContract;
import io.github.lengsukq.opaldesk.daemon.util.AppIdentity;
import io.github.lengsukq.opaldesk.daemon.compositor.ParkedTaskState;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Concrete Android implementation of {@link VirtualDisplayPool.DisplayDriver} and
 * {@link CompositorEngine.AppRuntimeBridge}.
 *
 * <p>Allocates isolated {@link VirtualDisplay}s per window and runs every app in pure
 * {@code WINDOWING_MODE_FULLSCREEN (1)} with zero OEM multi-window / freeform hooks.
 */
public final class AndroidDisplayDriver
        implements VirtualDisplayPool.DisplayDriver, CompositorEngine.AppRuntimeBridge {

    /** Optional provider (e.g. AOSP VirtualDeviceManager VirtualCamera host) for VirtualDisplay creation. */
    public interface VirtualDisplayProvider {
        VirtualDisplay createVirtualDisplay(
                String name, int width, int height, int dpi, int flags, float refreshRate, Surface surface);
    }

    public void reconcileTaskInsetLocations() {
        taskLocalStatusInset.reconcileTaskLocations();
        taskApi.logWatchedHostTasks();
    }

    @Override
    public void watchHostTaskAfterClose(String pkg, int userId) {
        taskApi.watchHostTaskAfterClose(pkg, userId);
    }

    @Override
    public boolean detachVirtualDisplaySurface(Object handle) {
        if (!(handle instanceof VirtualDisplay)) return false;
        VirtualDisplay vd = (VirtualDisplay) handle;
        try {
            if (vd.getDisplay() == null || !vd.getDisplay().isValid()) return true;
            vd.setSurface(null);
            return vd.getSurface() == null;
        } catch (RuntimeException failure) {
            System.err.println("OPALDESK_VD_DETACH_FAILED " + failure.getMessage());
            return false;
        }
    }

    final AndroidServices services;
    final TaskApiAdapter taskApi;
    private final VirtualDisplayStatusBarInset statusBarInset;
    final TaskLocalStatusInset taskLocalStatusInset;
    final Map<Integer, Integer> ownedDisplayWidths = new ConcurrentHashMap<>();
    private final AppOrientationCompatHelper orientationCompat;
    final Map<Integer, Boolean> trustedByDisplayId = new ConcurrentHashMap<>();
    private volatile int desiredWindowImePolicy = DisplayContract.DISPLAY_IME_POLICY_FALLBACK_DISPLAY;
    volatile DisplayInputLifecycle inputLifecycle;
    private volatile Runnable allSurfacesDetachedListener;
    private volatile VirtualDisplayProvider customVirtualDisplayProvider;

    public AndroidDisplayDriver(AndroidServices services, TaskApiAdapter taskApi) {
        this(services, taskApi, null);
    }

    public AndroidDisplayDriver(AndroidServices services, TaskApiAdapter taskApi, File compatBackupFile) {
        this.services = services;
        this.taskApi = taskApi;
        this.statusBarInset = new VirtualDisplayStatusBarInset(services.context, null);
        this.taskLocalStatusInset = new TaskLocalStatusInset(taskApi, this::canUseTaskLocalInset);
        this.orientationCompat = new AppOrientationCompatHelper(compatBackupFile);
    }

    public int recoverFromPreviousCrashIfNeeded() {
        return orientationCompat.recoverFromPreviousCrashIfNeeded(Build.VERSION.SDK_INT);
    }

    public int reconcileOrientationCompatForActivePackages(Set<String> activePackages) {
        return orientationCompat.reconcileActivePackages(Build.VERSION.SDK_INT, activePackages);
    }

    public void setInputLifecycle(DisplayInputLifecycle inputLifecycle) {
        this.inputLifecycle = inputLifecycle;
    }

    public void setAllSurfacesDetachedListener(Runnable listener) {
        this.allSurfacesDetachedListener = listener;
    }

    public void setCustomVirtualDisplayProvider(VirtualDisplayProvider provider) {
        this.customVirtualDisplayProvider = provider;
    }

    /**
     * Dynamically updates the {@code DisplayImePolicy} ({@code LOCAL}, {@code FALLBACK_DISPLAY},
     * or {@code HIDE}) across all live trusted {@code OpalWin-*} VirtualDisplays whenever a
     * physical keyboard connects/disconnects, remote casting toggles, or the user updates DeX IME prefs.
     */
    public void updateWindowImePolicy(int desiredPolicy) {
        int clamped = normalizeImePolicy(desiredPolicy);
        this.desiredWindowImePolicy = clamped;
        for (Map.Entry<Integer, Boolean> entry : trustedByDisplayId.entrySet()) {
            int dispId = entry.getKey();
            boolean trusted = Boolean.TRUE.equals(entry.getValue());
            int effective = trusted ? clamped : DisplayContract.DISPLAY_IME_POLICY_FALLBACK_DISPLAY;
            boolean ok = services.setDisplayImePolicy(dispId, effective);
            System.out.println("OPALDESK_VD_IME_POLICY displayId=" + dispId
                    + " policy=" + imePolicyName(effective)
                    + " trusted=" + trusted
                    + " ok=" + ok);
        }
    }

    public int getDesiredWindowImePolicy() {
        return desiredWindowImePolicy;
    }

    private static int normalizeImePolicy(int policy) {
        if (policy == DisplayContract.DISPLAY_IME_POLICY_LOCAL
                || policy == DisplayContract.DISPLAY_IME_POLICY_HIDE) {
            return policy;
        }
        return DisplayContract.DISPLAY_IME_POLICY_FALLBACK_DISPLAY;
    }

    private static String imePolicyName(int policy) {
        if (policy == DisplayContract.DISPLAY_IME_POLICY_LOCAL) return "LOCAL";
        if (policy == DisplayContract.DISPLAY_IME_POLICY_HIDE) return "HIDE";
        return "FALLBACK";
    }

    public void shutdown() {
        taskApi.shutdownDisplayDiagnostics();
        taskLocalStatusInset.detachAll();
        ownedDisplayWidths.clear();
        trustedByDisplayId.clear();
        statusBarInset.detachAll();
        orientationCompat.resetAllApplied(Build.VERSION.SDK_INT);
    }

    // ---- VirtualDisplayPool.DisplayDriver ----

    @Override
    public CreatedDisplay createVirtualDisplay(
            String name, int width, int height, int dpi, float fps, Object surfaceObj, boolean allowSecure) {
        if (!(surfaceObj instanceof Surface) || services.displayManager == null) return null;
        Surface surface = (Surface) surfaceObj;
        if (!surface.isValid()) return null;

        if (Build.VERSION.SDK_INT >= 30) {
            try {
                surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } catch (RuntimeException ignored) {
            }
        }

        int secBit = allowSecure ? DisplayContract.VD_FLAG_SECURE : 0;
        int dcor = DisplayContract.VD_FLAG_DESTROY_CONTENT_ON_REMOVAL;
        // Prefer VD_FLAGS_TRUSTED_FOCUS (0x04449: includes OWN_FOCUS, omits STEAL_TOP_FOCUS_DISABLED)
        // so both Display 0 (host IME bridge / Dock) and each OpalWin-* maintain independent
        // mCurrentFocus simultaneously — opening the host soft keyboard never strips cursor focus
        // from the managed app, while tapping inside the app still registers IMMS client requests.
        int[] candidates = allowSecure
                ? new int[]{
                        DisplayContract.VD_FLAGS_TRUSTED_FOCUS | dcor | secBit,
                        DisplayContract.VD_FLAGS_TRUSTED_FOCUS | dcor,
                        DisplayContract.VD_FLAGS_TRUSTED_FOCUS | secBit,
                        DisplayContract.VD_FLAGS_TRUSTED_FOCUS,
                        DisplayContract.VD_FLAGS_TRUSTED_IME | dcor | secBit,
                        DisplayContract.VD_FLAGS_TRUSTED_IME | dcor,
                        DisplayContract.VD_FLAGS_BASE_PUBLIC | dcor | secBit,
                        DisplayContract.VD_FLAGS_BASE_PUBLIC | secBit,
                        DisplayContract.VD_FLAGS_BASE_PUBLIC
                }
                : new int[]{
                        DisplayContract.VD_FLAGS_TRUSTED_FOCUS | dcor,
                        DisplayContract.VD_FLAGS_TRUSTED_FOCUS,
                        DisplayContract.VD_FLAGS_TRUSTED_IME | dcor,
                        DisplayContract.VD_FLAGS_TRUSTED_IME,
                        DisplayContract.VD_FLAGS_BASE_PUBLIC | dcor,
                        DisplayContract.VD_FLAGS_BASE_PUBLIC
                };

        float vdRefreshRate = (fps > 60.5f) ? fps : 0f;
        int[] chosenFlags = new int[1];
        VirtualDisplay vd = null;
        VirtualDisplayProvider customProvider = this.customVirtualDisplayProvider;
        if (customProvider != null) {
            for (int candFlags : candidates) {
                VirtualDisplay customVd = customProvider.createVirtualDisplay(
                        name, width, height, dpi, candFlags, vdRefreshRate, surface);
                if (customVd != null && customVd.getDisplay() != null) {
                    vd = customVd;
                    chosenFlags[0] = candFlags;
                    break;
                }
            }
        }
        if (vd == null) {
            vd = VirtualDisplayFactory.createWithFlagFallback(
                    services.displayManager, name, width, height, dpi, candidates, vdRefreshRate, surface, chosenFlags);
        }
        if (vd == null || vd.getDisplay() == null) {
            System.err.println("OPALDESK_VD_CREATE_FAIL name=" + name
                    + " size=" + width + "x" + height + "@" + dpi + "dpi allowSecure=" + allowSecure);
            return null;
        }

        Display disp = vd.getDisplay();
        int displayId = disp.getDisplayId();
        String uniqueId = VirtualDisplayFactory.getUniqueId(disp);
        boolean isTrusted = VirtualDisplayFactory.resolveTrusted(vd,
                (chosenFlags[0] & DisplayContract.VD_FLAG_TRUSTED) != 0);
        int effectiveImePolicy = isTrusted
                ? desiredWindowImePolicy
                : DisplayContract.DISPLAY_IME_POLICY_FALLBACK_DISPLAY;
        trustedByDisplayId.put(displayId, isTrusted);
        ownedDisplayWidths.put(displayId, width);
        System.out.println("OPALDESK_VD_CREATED name=" + name
                + " displayId=" + displayId
                + " size=" + width + "x" + height + "@" + dpi + "dpi"
                + " flags=0x" + Integer.toHexString(chosenFlags[0])
                + " trusted=" + isTrusted + " imePolicy=" + imePolicyName(effectiveImePolicy)
                + " uid=" + (uniqueId != null ? uniqueId : ""));
        // Use DISPLAY_IME_POLICY_LOCAL on physical external monitors, physical keyboards, ALWAYS_LOCAL,
        // or cast bridge IME so the system IME renders natively inside the trusted OpalWin-* display;
        // use DISPLAY_IME_POLICY_FALLBACK_DISPLAY for Display 0 touch-only local DeX or explicit FALLBACK_HOST.
        services.configureVirtualDisplayWindowing(displayId, effectiveImePolicy);
        statusBarInset.attach(disp, 1);
        System.out.println("OPALDESK_DISPLAY_DIAG stage=vd_created display=" + displayId
                + " requested=" + width + "x" + height + "@" + dpi
                + " actualDisplay=" + DisplayResize.describeDisplay(disp)
                + " primaryDpi=" + getHostDisplayDpi());
        return new CreatedDisplay(vd, displayId, uniqueId);
    }

    @Override
    public void resizeVirtualDisplay(Object handle, int width, int height, int dpi) {
        resizeAndVerify(handle, width, height, dpi);
    }

    @Override
    public boolean resizeAndVerify(Object handle, int width, int height, int dpi) {
        return DisplayResize.resizeAndVerify(this, handle, width, height, dpi);
    }

    static boolean displayMatchesSpec(Display disp, int width, int height, int dpi) {
        if (disp == null) return false;
        try {
            Display.Mode mode = disp.getMode();
            if (mode == null
                    || mode.getPhysicalWidth() != width
                    || mode.getPhysicalHeight() != height) {
                return false;
            }
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            disp.getRealMetrics(dm);
            return dm.densityDpi == dpi;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @Override
    public void setVirtualDisplaySurface(Object handle, Object surfaceObj) {
        if (!(handle instanceof VirtualDisplay)) return;
        Surface surf = (surfaceObj instanceof Surface) ? (Surface) surfaceObj : null;
        try {
            ((VirtualDisplay) handle).setSurface(surf);
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_VD_SET_SURF_WARN: " + e.getMessage());
        }
    }

    @Override
    public void setSurfaceFrameRate(Object surfaceObj, float fps) {
        if (Build.VERSION.SDK_INT < 30 || !(surfaceObj instanceof Surface)) return;
        Surface surf = (Surface) surfaceObj;
        if (!surf.isValid()) return;
        try {
            // Always use FRAME_RATE_COMPATIBILITY_DEFAULT so Android 12–17 LTPO / VRR displays can
            // scale down to 30–60Hz on static reading/note pages instead of pinning 120Hz hardware lock.
            surf.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void releaseVirtualDisplay(Object handle, int displayId) {
        ownedDisplayWidths.remove(displayId);
        taskLocalStatusInset.detach(displayId);
        trustedByDisplayId.remove(displayId);
        statusBarInset.detach(displayId);
        if (!(handle instanceof VirtualDisplay)) return;
        VirtualDisplay vd = (VirtualDisplay) handle;
        try {
            vd.setSurface(null);
        } catch (RuntimeException ignored) {
        }
        try {
            vd.release();
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_VD_RELEASE_WARN id=" + displayId + ": " + e.getMessage());
        }
    }

    @Override
    public byte[] captureTaskSnapshotBytes(int taskId) {
        return taskApi.captureTaskSnapshotJpeg(taskId);
    }

    // ---- CompositorEngine.AppRuntimeBridge ----

    @Override
    public String resolveAppLabel(String pkg) {
        return resolveAppLabel(pkg, AppIdentity.PRIMARY_USER_ID);
    }

    @Override
    public String resolveAppLabel(String pkg, int userId) {
        return services.resolveAppLabelForUser(pkg, userId);
    }

    @Override
    public String resolveProfileType(int userId) {
        return services.resolveProfileTypeForUser(userId);
    }

    /**
     * Launcher-only, one attempt. No arbitrary saved activity, reparent, task clearing,
     * focus promotion, package force-stop or second launch after an ambiguous response.
     */
    @Override
    public boolean launchReplayApp(String pkg, String cls, int userId, int displayId, boolean independent,
            Map<Integer, Integer> ownedTasks, java.util.function.BooleanSupplier current) {
        return DisplayAppLaunch.launchReplayApp(this, pkg, cls, userId, displayId, independent, ownedTasks, current);
    }

    @Override
    public boolean supportsIndependentLaunch(String pkg, String cls, int userId) {
        return DisplayResize.supportsIndependentLaunch(this, pkg, cls, userId);
    }

    @Override
    public int launchIndependentFullscreenApp(String pkg, String cls, int userId, int displayId, int ownedTaskId) {
        return DisplayResize.launchIndependentFullscreenApp(this, pkg, cls, userId, displayId, ownedTaskId);
    }

    @Override
    public int launchOrMoveFullscreenApp(String pkg, String cls, int displayId, int existingTaskId) {
        return launchOrMoveFullscreenApp(pkg, cls, AppIdentity.PRIMARY_USER_ID, displayId, existingTaskId);
    }

    @Override
    public int launchOrMoveFullscreenApp(String pkg, String cls, int userId, int displayId, int existingTaskId) {
        if (displayId <= 0 || PackagePolicy.isBlockedWindowPkg(pkg)) return -1;
        int safeUserId = Math.max(0, userId);
        orientationCompat.ensureApplied(Build.VERSION.SDK_INT, pkg);
        Bundle launchOpts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();

        // Fast path: task is already alive on this VirtualDisplay (e.g. waking from minimize).
        // NEVER call startActivityFromRecents() here: on ColorOS / OEM ROMs it invokes
        // moveTaskToFront on Display 0 and hijacks the host phone screen over DesktopActivity!
        int existingOnTarget = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        if (existingOnTarget > 0) {
            if (taskApi.findTopVisibleTaskIdOnDisplay(displayId, pkg, safeUserId) == existingOnTarget) {
                services.focusDisplay(displayId);
                System.out.println("OPALDESK_LAUNCH_FOCUS_OK pkg=" + pkg + " user=" + safeUserId
                        + " displayId=" + displayId + " tid=" + existingOnTarget);
                System.out.println("OPALDESK_DISPLAY_DIAG stage=launch_route route=focus_existing"
                        + " display=" + displayId + " currentTid=" + existingOnTarget);
                reconcileTaskLocalInset(displayId, existingOnTarget);
                return existingOnTarget;
            }
        }

        DisplayAppLaunch.ResolvedLaunchIntent resolvedLaunch = DisplayAppLaunch.resolveLaunchIntentInfo(services, pkg, cls, safeUserId);
        if (resolvedLaunch == null) {
            System.err.println("OPALDESK_LAUNCH_NO_INTENT pkg=" + pkg + " user=" + safeUserId
                    + " cls=" + cls + " displayId=" + displayId);
            return existingOnTarget > 0 ? existingOnTarget : CompositorEngine.LAUNCH_REJECTED;
        }
        Intent launchIntent = resolvedLaunch.intent;

        // When launching an explicit non-launcher sub-activity (e.g. Wi-Fi / Bluetooth settings),
        // avoid pulling an unrelated background task for the same package (which often has a
        // different taskAffinity, e.g. com.android.settings.root) onto this VirtualDisplay.
        TaskApiAdapter.TaskCandidate candidate = (existingTaskId > 0 || resolvedLaunch.isExplicitSubActivity)
                ? null
                : taskApi.findTaskCandidateForPackage(pkg, safeUserId);
        int candidateTid = (existingTaskId > 0)
                ? existingTaskId
                : (candidate != null ? candidate.taskId : -1);
        int candidateDisplayId = (candidate != null) ? candidate.displayId : -1;
        taskApi.logTaskBeforeLaunch(candidateTid, pkg, safeUserId);
        String preCleanReason = (candidate != null) ? candidate.cleanLaunchReason : null;
        boolean cleanedBeforeLaunch = false;
        String launchRoute = "start";
        boolean reparentSubmitted = false;
        if (TaskLaunchPolicy.shouldCleanLaunchBeforeReparent(
                existingTaskId,
                resolvedLaunch.isExplicitSubActivity,
                candidateTid,
                existingOnTarget,
                candidateDisplayId,
                preCleanReason)) {
            // Tasks running in ActivityEmbedding or letterbox/size-compat mode on Display 0 can
            // retain Display-0 input-region / letterbox detector state if reparented directly onto
            // a VirtualDisplay, causing single taps outside the stale Display-0 strip to be
            // rewritten to ACTION_CANCEL. Remove the stale Display-0 task and cold-launch cleanly.
            System.out.println("OPALDESK_LAUNCH_CLEAN_EMBEDDED_TASK pkg=" + pkg + " user=" + safeUserId
                    + " oldTid=" + candidateTid + " srcDisplay=" + candidateDisplayId
                    + " dstDisplay=" + displayId + " reason=" + preCleanReason);
            taskApi.removeTask(candidateTid);
            SystemClock.sleep(80L);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
            cleanedBeforeLaunch = true;
            launchRoute = "clean_before_reparent";
        } else if (candidateTid > 0 && candidateTid != existingOnTarget) {
            launchRoute = "reparent_attempt";
            reparentSubmitted = taskApi.moveRootTaskToDisplay(candidateTid, displayId);
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (!startActivityWithAmFallback(launchIntent, launchOpts, displayId, cleanedBeforeLaunch, safeUserId)) {
            System.err.println("OPALDESK_LAUNCH_START_FAIL pkg=" + pkg + " user=" + safeUserId
                    + " displayId=" + displayId);
            if (candidateTid <= 0 && existingOnTarget <= 0) {
                int landed = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
                return landed > 0 ? landed : CompositorEngine.LAUNCH_REJECTED;
            }
            return existingOnTarget;
        }
        services.focusDisplayTaskOnly(displayId);
        SystemClock.sleep(60L);
        int topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        // On ColorOS / OEM ROMs where a background Display-0 task refuses to reparent via moveRootTaskToDisplay,
        // remove the stale Display-0 task and cold-launch directly into the target VirtualDisplay.
        if (topTid <= 0 && candidateTid > 0 && candidateTid != existingOnTarget && !cleanedBeforeLaunch) {
            launchRoute = "clean_after_missed_move";
            taskApi.removeTask(candidateTid);
            SystemClock.sleep(80L);
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivityWithAmFallback(launchIntent, launchOpts, displayId, true, safeUserId);
            services.focusDisplayTaskOnly(displayId);
            SystemClock.sleep(80L);
            topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        } else if (topTid > 0 && !cleanedBeforeLaunch && existingTaskId <= 0 && candidateTid > 0 && candidateDisplayId <= 0) {
            TaskApiAdapter.TaskCandidate landed = taskApi.inspectTaskById(topTid);
            String landedReason = (landed != null) ? landed.cleanLaunchReason : null;
            if (TaskLaunchPolicy.shouldCleanLaunchAfterRecycle(
                    cleanedBeforeLaunch, existingTaskId, candidateTid, candidateDisplayId, topTid, landedReason)) {
                launchRoute = "clean_recycled_task";
                System.out.println("OPALDESK_LAUNCH_CLEAN_RECYCLED_TASK pkg=" + pkg + " user=" + safeUserId
                        + " oldTid=" + topTid + " dstDisplay=" + displayId + " reason=" + landedReason);
                taskApi.removeTask(topTid);
                SystemClock.sleep(80L);
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivityWithAmFallback(launchIntent, launchOpts, displayId, true, safeUserId);
                services.focusDisplayTaskOnly(displayId);
                SystemClock.sleep(80L);
                topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
            }
        }
        int resolvedTid = (topTid > 0) ? topTid
                : (existingOnTarget > 0 ? existingOnTarget : taskApi.findRunningOrRecentTaskForPackage(pkg, safeUserId));
        focusConfirmedLaunchTarget(displayId, pkg, safeUserId, topTid);
        System.out.println("OPALDESK_LAUNCH_START_OK pkg=" + pkg + " user=" + safeUserId
                + " displayId=" + displayId + " tid=" + resolvedTid);
        System.out.println("OPALDESK_DISPLAY_DIAG stage=launch_route route=" + launchRoute
                + " display=" + displayId + " candidateTid=" + candidateTid + " candidateDisplay=" + candidateDisplayId
                + " reparentSubmitted=" + reparentSubmitted + " currentTid=" + topTid + " resolvedTid=" + resolvedTid);
        reconcileTaskLocalInset(displayId, resolvedTid);
        return resolvedTid;
    }

    @Override
    public int relaunchFreshFullscreenApp(String pkg, String cls, int displayId) {
        return relaunchFreshFullscreenApp(pkg, cls, AppIdentity.PRIMARY_USER_ID, displayId);
    }

    @Override
    public int relaunchFreshFullscreenApp(String pkg, String cls, int userId, int displayId) {
        if (displayId <= 0 || PackagePolicy.isBlockedWindowPkg(pkg)) return -1;
        int safeUserId = Math.max(0, userId);
        orientationCompat.ensureApplied(Build.VERSION.SDK_INT, pkg);
        Bundle launchOpts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();
        Intent launchIntent = resolveSafeLaunchIntent(pkg, cls, safeUserId);
        if (launchIntent == null) {
            System.err.println("OPALDESK_RELOAD_NO_INTENT pkg=" + pkg + " user=" + safeUserId
                    + " cls=" + cls + " displayId=" + displayId);
            return -1;
        }
        launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (!startActivityWithAmFallback(launchIntent, launchOpts, displayId, true, safeUserId)) {
            System.err.println("OPALDESK_RELOAD_START_FAIL pkg=" + pkg + " user=" + safeUserId
                    + " displayId=" + displayId);
            return -1;
        }
        services.focusDisplayTaskOnly(displayId);
        SystemClock.sleep(100L);
        int topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        focusConfirmedLaunchTarget(displayId, pkg, safeUserId, topTid);
        int resolvedTid = (topTid > 0) ? topTid : taskApi.findRunningOrRecentTaskForPackage(pkg, safeUserId);
        System.out.println("OPALDESK_RELOAD_FRESH_OK pkg=" + pkg + " user=" + safeUserId
                + " displayId=" + displayId + " tid=" + resolvedTid);
        reconcileTaskLocalInset(displayId, resolvedTid);
        return resolvedTid;
    }

    @Override
    public int launchExplicitActivityOnDisplay(String pkg, String cls, int displayId) {
        return launchExplicitActivityOnDisplay(pkg, cls, AppIdentity.PRIMARY_USER_ID, displayId);
    }

    @Override
    public int launchExplicitActivityOnDisplay(String pkg, String cls, int userId, int displayId) {
        if (displayId <= 0 || PackagePolicy.isBlockedWindowPkg(pkg)) return -1;
        int safeUserId = Math.max(0, userId);
        orientationCompat.ensureApplied(Build.VERSION.SDK_INT, pkg);
        Bundle launchOpts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();
        Intent launchIntent = resolveSafeLaunchIntent(pkg, cls, safeUserId);
        if (launchIntent == null) {
            System.err.println("OPALDESK_LAUNCH_EXPLICIT_NO_INTENT pkg=" + pkg + " user=" + safeUserId
                    + " cls=" + cls + " displayId=" + displayId);
            return taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        }
        launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        if (!startActivityWithAmFallback(launchIntent, launchOpts, displayId, false, safeUserId)) {
            System.err.println("OPALDESK_LAUNCH_EXPLICIT_FAIL pkg=" + pkg + " user=" + safeUserId
                    + " cls=" + cls + " displayId=" + displayId);
            return taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        }
        services.focusDisplayTaskOnly(displayId);
        SystemClock.sleep(60L);
        int topTid = taskApi.findTopTaskIdOnDisplay(displayId, pkg, safeUserId);
        focusConfirmedLaunchTarget(displayId, pkg, safeUserId, topTid);
        int resolvedTid = (topTid > 0) ? topTid : taskApi.findRunningOrRecentTaskForPackage(pkg, safeUserId);
        System.out.println("OPALDESK_LAUNCH_EXPLICIT_OK pkg=" + pkg + " user=" + safeUserId
                + " cls=" + cls + " displayId=" + displayId + " tid=" + resolvedTid);
        reconcileTaskLocalInset(displayId, resolvedTid);
        return resolvedTid;
    }

    /**
     * Activity launch acknowledgement is not proof of a visible window. Do not move a newly
     * created empty virtual display to global top focus: Display 0 can otherwise lose its
     * focused window while the new app is still starting. Input routing can focus it later.
     */
    void focusConfirmedLaunchTarget(int displayId, String pkg, int userId, int taskId) {
        if (taskId <= 0) return;
        int visibleTaskId = taskApi.findTopVisibleTaskIdOnDisplay(displayId, pkg, userId);
        if (TaskLaunchPolicy.shouldPromoteLaunchedDisplay(taskId, visibleTaskId,
                visibleTaskId == taskId && taskApi.matchesTaskIdentity(taskId, pkg, userId))) {
            services.focusDisplay(displayId);
        } else {
            System.out.println("OPALDESK_LAUNCH_FOCUS_DEFERRED displayId=" + displayId
                    + " taskId=" + taskId + " visibleTaskId=" + visibleTaskId);
        }
    }

    private boolean canUseTaskLocalInset(int displayId) {
        return ownedDisplayWidths.containsKey(displayId) && Boolean.TRUE.equals(trustedByDisplayId.get(displayId))
                && statusBarInset.requiresTaskLocalFallback(displayId);
    }

    void reconcileTaskLocalInset(int displayId, int taskId) {
        Integer width = ownedDisplayWidths.get(displayId);
        if (width != null) taskLocalStatusInset.reconcile(displayId, taskId, width);
        taskApi.scheduleDisplayConfigSample(displayId, "after_launch");
    }

    /**
     * Launches an Activity via {@code IActivityTaskManager.startActivity[AsUser]} and falls back to
     * {@code am start [--user <userId>] --display <id> --windowingMode 1} if an OEM ROM rejects
     * direct hidden-API Binder calls.
     */
    boolean startActivityWithAmFallback(
            Intent launchIntent, Bundle launchOpts, int displayId, boolean clearTask, int userId) {
        return services.startActivityAsShellWithAmFallback(launchIntent, launchOpts, displayId, clearTask, userId);
    }

    @Override
    public int findTopTaskIdOnDisplay(int displayId, String expectedPkg) {
        return taskApi.findTopTaskIdOnDisplay(displayId, expectedPkg);
    }

    @Override
    public int findTopTaskIdOnDisplay(int displayId, String expectedPkg, int userId) {
        return taskApi.findTopTaskIdOnDisplay(displayId, expectedPkg, Math.max(0, userId));
    }

    @Override public ParkedTaskState inspectParkedTask(int taskId, int displayId) {
        return ParkedTaskInspector.inspect(taskApi.getTasks(), taskId, displayId);
    }

    /** Negative means the OEM task service did not expose a trustworthy current location. */
    public int inspectTaskDisplayId(int taskId) {
        if (taskId <= 0) return -1;
        TaskApiAdapter.TaskCandidate candidate = taskApi.inspectTaskById(taskId);
        return candidate == null ? -1 : candidate.displayId;
    }

    @Override
    public List<Integer> findAllTaskIdsOnDisplay(int displayId) {
        return taskApi.findAllTaskIdsOnDisplay(displayId);
    }

    @Override
    public int findTopVisibleTaskIdOnDisplay(int displayId, String expectedPkg) {
        return taskApi.findTopVisibleTaskIdOnDisplay(displayId, expectedPkg);
    }

    @Override
    public int findOwnedVisibleTask(int displayId, String pkg, int userId, int ownedTaskId) {
        return taskApi.findExactVisibleTaskOnDisplay(displayId, pkg, userId, ownedTaskId);
    }

    @Override
    public int findReplayVisibleTask(int displayId, String pkg, int userId, int ownedTaskId) {
        try {
            return taskApi.findExactVisibleTaskOnDisplay(displayId, pkg, userId, ownedTaskId, true);
        } catch (RuntimeException unreadable) {
            return -1; // A restricted task query cannot verify a replay.
        }
    }

    @Override
    public boolean taskIdentityMatches(int taskId, String pkg, int userId) {
        return taskApi.matchesTaskIdentity(taskId, pkg, userId);
    }

    @Override
    public int findTopVisibleTaskIdOnDisplay(int displayId, String expectedPkg, int userId) {
        return taskApi.findTopVisibleTaskIdOnDisplay(displayId, expectedPkg, Math.max(0, userId));
    }

    /**
     * Returns the foreground user app package on {@code displayId} (e.g. Display 0 for Handoff),
     * filtering out the current Home launcher and blocked system/self packages.
     */
    public String findTopVisibleUserAppPackageOnDisplay(int displayId) {
        String pkg = taskApi.findTopVisiblePackageOnDisplay(displayId);
        if (pkg == null || pkg.isEmpty() || PackagePolicy.isBlockedWindowPkg(pkg)) {
            return "";
        }
        String homePkg = resolveDefaultHomePackage();
        if (!homePkg.isEmpty() && homePkg.equals(pkg)) {
            return "";
        }
        return pkg;
    }

    private String resolveDefaultHomePackage() {
        if (services.context == null) return "";
        try {
            PackageManager pm = services.context.getPackageManager();
            Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            android.content.pm.ResolveInfo ri = pm.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                return ri.activityInfo.packageName;
            }
        } catch (RuntimeException ignored) {
        }
        return "";
    }

    @Override
    public boolean isTaskRunningWithActivities(int taskId, int displayId) {
        return taskApi.isTaskRunningWithActivities(taskId, displayId);
    }

    @Override
    public Set<Integer> collectAliveTaskIds() {
        return taskApi.collectAliveTaskIds();
    }

    @Override
    public void removeTask(int taskId) {
        taskApi.removeTask(taskId);
    }

    @Override
    public boolean removeTaskOnOwnedDisplay(int taskId, int expectedDisplayId) {
        if (expectedDisplayId <= 0 || inspectTaskDisplayId(taskId) != expectedDisplayId) {
            System.out.println("OPALDESK_TASK_CLOSE_SKIP_UNOWNED tid=" + taskId + " expected=" + expectedDisplayId);
            return false;
        }
        return taskApi.removeTask(taskId);
    }

    @Override
    public boolean hasHostTask(String pkg, int userId) {
        return taskApi.findExactTaskOnDisplay(0, pkg, userId) > 0;
    }

    public void sampleStandaloneResize(int displayId) {
        taskApi.scheduleDisplayConfigSample(displayId, "standalone_resize");
    }

    @Override
    public void prepareDisplayRelease(int displayId) {
        ownedDisplayWidths.remove(displayId);
        taskApi.logDisplayTaskConfigurations(displayId, "before_release");
        taskLocalStatusInset.detach(displayId);
    }

    @Override
    public void onTaskReturnedToHost(int taskId, String pkg, int userId) {
        taskApi.logHostTaskConfiguration(taskId, pkg, userId);
    }

    @Override
    public void forceStopPackage(String pkg) {
        forceStopPackage(pkg, AppIdentity.PRIMARY_USER_ID);
    }

    @Override
    public void forceStopPackage(String pkg, int userId) {
        if (PackagePolicy.isBlockedWindowPkg(pkg)) return;
        int safeUserId = Math.max(0, userId);
        if (safeUserId > 0) {
            ShellCommand.runOutput("am", "force-stop", "--user", String.valueOf(safeUserId), pkg);
        } else {
            ShellCommand.runOutput("am", "force-stop", pkg);
        }
        SystemClock.sleep(150L);
    }

    @Override
    public void focusDisplay(int displayId) {
        if (displayId > 0) {
            services.focusDisplay(displayId);
        }
    }

    @Override
    public void onAllClientSurfacesDetached() {
        Runnable listener = allSurfacesDetachedListener;
        if (listener != null) {
            listener.run();
        }
    }

    @Override
    public void onDisplayReleased(int displayId) {
        // Retry any task-scoped inset removal that failed before the virtual display was released.
        taskLocalStatusInset.retryFailedDetach(displayId);
        DisplayInputLifecycle router = inputLifecycle;
        if (router != null && displayId > 0) {
            router.releaseDisplayResources(displayId);
        }
    }

    @Override
    public void releaseSurfaceHandle(Object surface) {
        if (surface instanceof Surface) {
            try {
                ((Surface) surface).release();
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    public int getHostDisplayDpi() {
        int[] metrics = services.getPrimaryDisplayMetrics();
        return (metrics != null && metrics.length >= 3 && metrics[2] > 0) ? metrics[2] : 0;
    }

    Intent resolveSafeLaunchIntent(String pkg, String cls, int userId) {
        DisplayAppLaunch.ResolvedLaunchIntent info = DisplayAppLaunch.resolveLaunchIntentInfo(services, pkg, cls, userId);
        return (info != null) ? info.intent : null;
    }
}
