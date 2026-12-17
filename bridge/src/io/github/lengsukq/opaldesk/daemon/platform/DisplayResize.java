package io.github.lengsukq.opaldesk.daemon.platform;

import android.content.Intent;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;

import static io.github.lengsukq.opaldesk.daemon.platform.AndroidDisplayDriver.displayMatchesSpec;

final class DisplayResize {
    private DisplayResize() {}

    static boolean resizeAndVerify(AndroidDisplayDriver self, Object handle, int width, int height, int dpi) {
        if (!(handle instanceof VirtualDisplay)) return false;
        VirtualDisplay vd = (VirtualDisplay) handle;
        Display disp = vd.getDisplay();
        Surface savedSurface = vd.getSurface();
        int displayId = (disp != null) ? disp.getDisplayId() : -1;
        try {
            String before = describeDisplay(disp);
            DisplayInputLifecycle router = self.inputLifecycle;
            if (router != null && !displayMatchesSpec(disp, width, height, dpi)) {
                router.cancelMotionsForDisplay(displayId);
            }
            VirtualDisplayResizeCoordinator.ResizeOutcome outcome =
                    VirtualDisplayResizeCoordinator.performResize(
                            Build.VERSION.SDK_INT,
                            width,
                            height,
                            dpi,
                            new VirtualDisplayResizeCoordinator.ResizeAdapter() {
                                @Override
                                public boolean hasValidAttachedSurface() {
                                    return savedSurface != null && savedSurface.isValid();
                                }

                                @Override
                                public boolean matchesTargetSpec(int targetW, int targetH, int targetDpi) {
                                    return displayMatchesSpec(disp, targetW, targetH, targetDpi);
                                }

                                @Override
                                public void detachSurface() {
                                    vd.setSurface(null);
                                }

                                @Override
                                public boolean isDisplayStateOff() {
                                    return disp != null && disp.getState() == Display.STATE_OFF;
                                }

                                @Override
                                public void applyResize(int targetW, int targetH, int targetDpi) {
                                    vd.resize(targetW, targetH, targetDpi);
                                }

                                @Override
                                public void reattachSurface() {
                                    if (savedSurface != null && savedSurface.isValid()) {
                                        vd.setSurface(savedSurface);
                                    }
                                }

                                @Override
                                public void sleepMs(long ms) {
                                    if (ms > 0L) {
                                        SystemClock.sleep(ms);
                                    }
                                }

                                @Override
                                public long uptimeMs() {
                                    return SystemClock.uptimeMillis();
                                }
                            });
            if (outcome.usedOffSurfacePath) {
                System.out.println("OPALDESK_VD_RESIZE_OFF_SURFACE displayId=" + displayId
                        + " size=" + width + "x" + height + "@" + dpi + "dpi"
                        + " off=" + outcome.observedStateOff + "(" + outcome.stateOffElapsedMs + "ms)"
                        + " spec=" + outcome.observedTargetSpec + "(" + outcome.resizeAppliedElapsedMs + "ms)");
            }
            long deadline = SystemClock.uptimeMillis() + 64L;
            while (!displayMatchesSpec(disp, width, height, dpi) && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(4L);
            }
            boolean verified = displayMatchesSpec(disp, width, height, dpi);
            if (verified && self.trustedByDisplayId.containsKey(displayId)) {
                self.services.verifyVirtualDisplayDecorPolicy(displayId);
                self.ownedDisplayWidths.computeIfPresent(displayId, (id, previous) -> width);
                self.taskLocalStatusInset.resize(displayId, width);
            }
            System.out.println("OPALDESK_DISPLAY_DIAG stage=resize display=" + displayId
                    + " before=" + before + " requested=" + width + "x" + height + "@" + dpi
                    + " after=" + describeDisplay(disp) + " verified=" + verified
                    + " surfaceAttached=" + (vd.getSurface() != null));
            self.taskApi.scheduleDisplayConfigSample(displayId, "after_resize");
            return verified;
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_VD_RESIZE_WARN: " + e.getMessage());
            return false;
        }
    }

    static String describeDisplay(Display display) {
        if (display == null) return "unavailable";
        try {
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            display.getRealMetrics(metrics);
            Display.Mode mode = display.getMode();
            return "logical=" + metrics.widthPixels + "x" + metrics.heightPixels + "@" + metrics.densityDpi
                    + ",mode=" + mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight()
                    + ",rotation=" + display.getRotation();
        } catch (RuntimeException ignored) { return "unavailable"; }
    }

    static boolean supportsIndependentLaunch(AndroidDisplayDriver self, String pkg, String cls, int userId) {
        // If metadata cannot be verified for the target user, fail closed.
        try {
            Intent intent = self.resolveSafeLaunchIntent(pkg, cls, userId);
            if (intent == null || intent.getComponent() == null || userId != 0) return false;
            android.content.pm.ActivityInfo info = self.services.context.getPackageManager().getActivityInfo(intent.getComponent(), 0);
            return canCreateSeparateTask(info);
        } catch (Exception e) { return false; }
    }

    static boolean canCreateSeparateTask(android.content.pm.ActivityInfo info) {
        return (info.launchMode == android.content.pm.ActivityInfo.LAUNCH_MULTIPLE ||
                info.launchMode == android.content.pm.ActivityInfo.LAUNCH_SINGLE_TOP)
                && info.documentLaunchMode != android.content.pm.ActivityInfo.DOCUMENT_LAUNCH_NEVER
                && info.documentLaunchMode != android.content.pm.ActivityInfo.DOCUMENT_LAUNCH_INTO_EXISTING;
    }

    static int launchIndependentFullscreenApp(AndroidDisplayDriver self, String pkg, String cls, int userId, int displayId, int ownedTaskId) {
        if (displayId <= 0 || PackagePolicy.isBlockedWindowPkg(pkg)) return CompositorEngine.LAUNCH_REJECTED;
        int existing = self.taskApi.findExactTaskOnDisplay(displayId, pkg, userId);
        if (existing > 0 && (ownedTaskId <= 0 || existing == ownedTaskId)) {
            self.focusConfirmedLaunchTarget(displayId, pkg, userId, existing);
            return existing;
        }
        if (ownedTaskId > 0) {
            TaskApiAdapter.TaskCandidate owned = self.taskApi.inspectTaskById(ownedTaskId);
            if (owned != null && owned.displayId != displayId) {
                if (!self.taskApi.matchesTaskIdentity(ownedTaskId, pkg, userId)) return CompositorEngine.LAUNCH_REJECTED;
                self.taskApi.moveRootTaskToDisplay(ownedTaskId, displayId);
                if (self.taskApi.findExactTaskOnDisplay(displayId, pkg, userId) == ownedTaskId) return ownedTaskId;
                return CompositorEngine.LAUNCH_REJECTED;
            }
        }
        if (!self.supportsIndependentLaunch(pkg, cls, userId)) return CompositorEngine.LAUNCH_REJECTED;
        Intent intent = self.resolveSafeLaunchIntent(pkg, cls, userId);
        if (intent == null) return CompositorEngine.LAUNCH_REJECTED;
        // Never recycle another package task, use CLEAR_TASK, or fall back to global task lookup.
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        Bundle opts = TaskApiAdapter.makeFullscreenLaunchOptions(displayId).toBundle();
        if (!self.startActivityWithAmFallback(intent, opts, displayId, false, userId)) return CompositorEngine.LAUNCH_REJECTED;
        for (int i = 0; i < 10; i++) {
            int task = self.taskApi.findExactTaskOnDisplay(displayId, pkg, userId);
            if (task > 0) { self.focusConfirmedLaunchTarget(displayId, pkg, userId, task); return task; }
            SystemClock.sleep(50L);
        }
        return CompositorEngine.LAUNCH_REJECTED;
    }

}
