package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine.LAUNCH_REJECTED;

final class WindowActions {
    private WindowActions() {}

    static boolean detachWindowMovedToHostInternal(CompositorEngine self, int windowId, java.util.function.Predicate<WindowSession> guard) {
        int displayToRelease = -1;
        int taskId, userId;
        String pkg;
        boolean allSurfacesNowDetached;
        synchronized (self.lock) {
            WindowSession ws = self.sessionsById.get(windowId);
            if (ws == null || !guard.test(ws)) return false;
            taskId = ws.taskId;
            userId = ws.userId;
            pkg = ws.pkg;
            long now = System.currentTimeMillis();
            self.layoutManager.rememberWindowBoundsLocked(ws);
            self.sessionsById.remove(windowId);
            Object closeSurf = self.attachedSurfaces.remove(windowId);
            if (closeSurf != null) self.runtimeBridge.releaseSurfaceHandle(closeSurf);
            if (ws.displayId > 0) {
                self.vdPool.detachSurfaceOnly(windowId);
                displayToRelease = ws.displayId;
            }
            self.layoutManager.promoteTopVisibleFocusLocked(self.sessionsById.values(), now);
            allSurfacesNowDetached = self.attachedSurfaces.isEmpty();
            self.markDirtyAndNotifyLocked();
        }
        if (displayToRelease > 0) {
            self.runtimeBridge.prepareDisplayRelease(displayToRelease);
            self.vdPool.releaseLease(windowId);
            self.runtimeBridge.onDisplayReleased(displayToRelease);
        }
        self.runtimeBridge.onTaskReturnedToHost(taskId, pkg, userId);
        if (allSurfacesNowDetached) self.runtimeBridge.onAllClientSurfacesDetached();
        return true;
    }

    static boolean performWindowActionInternal(CompositorEngine self,
            int windowId, int action, byte[] optionalPreMinimizeSnapshot, boolean forceStopOnClose) {
        return self.performWindowActionInternal(windowId, action, optionalPreMinimizeSnapshot, forceStopOnClose, null);
    }

    static boolean performWindowActionInternal(CompositorEngine self,
            int windowId, int action, byte[] optionalPreMinimizeSnapshot, boolean forceStopOnClose, Object rejectedSurface) {
        return self.performWindowActionInternal(windowId, action, optionalPreMinimizeSnapshot, forceStopOnClose, rejectedSurface, null);
    }

    static boolean performWindowActionInternal(CompositorEngine self,
            int windowId, int action, byte[] optionalPreMinimizeSnapshot, boolean forceStopOnClose,
            Object rejectedSurface, java.util.function.Predicate<WindowSession> guard) {
        int taskToRemove = -1, displayToRelease = -1, closeUserId = 0;
        String pkgToClose = null, pkgToReload = null, reloadCls = "";
        int reloadUserId = 0, reloadOldTaskId = -1, reloadDisplayId = -1;
        boolean shouldForceStopPkg = false, allSurfacesNowDetached = false, independentReload = false;
        boolean notifyDirtyAfterResize = false;
        List<CompositorLayoutManager.PendingDisplayResize> pendingResizes = new ArrayList<>(1);

        synchronized (self.lock) {
            WindowSession ws = self.sessionsById.get(windowId);
            if (ws == null) return false;
            if (guard != null && !guard.test(ws)) return false;
            if (rejectedSurface != null && (self.attachedSurfaces.get(windowId) != rejectedSurface
                    || ws.taskId > 0 || !ws.isLive())) return false;
            long now = System.currentTimeMillis();
            switch (action) {
                case WindowContract.WIN_ACTION_FOCUS:
                case WindowContract.WIN_ACTION_WAKE:
                    if (ws.isMinimized() || ws.isHibernated()) {
                        ws.setStageParked(false);
                        ws.state = WindowContract.STATE_LIVE;
                        ws.minimizedAtMs = 0L;
                    }
                    self.layoutManager.focusWindowLocked(self.sessionsById.values(), ws, now);
                    self.markDirtyAndNotifyLocked();
                    return true;
                case WindowContract.WIN_ACTION_STAGE_PARK:
                    // Presentation-only: retain the same Surface, VD and running task.
                    if (ws.stageParked) return true;
                    if (ws.isMinimized()) return true;
                    self.layoutManager.restoreFullscreenBeforeMinimizeLocked(ws);
                    ws.setStageParked(true);
                    ws.minimizedAtMs = 0L;
                    ws.focused = false;
                    self.layoutManager.promoteTopVisibleFocusLocked(self.sessionsById.values(), now);
                    System.out.println("OPALDESK_STAGE_PARK wid=" + windowId + " display=" + ws.displayId + " task=" + ws.taskId);
                    self.markDirtyAndNotifyLocked();
                    return true;
                case WindowContract.WIN_ACTION_MINIMIZE:
                    ws.setStageParked(false);
                    if (optionalPreMinimizeSnapshot != null && optionalPreMinimizeSnapshot.length > 0) {
                        ws.hibernatedSnapshotBytes = optionalPreMinimizeSnapshot;
                        ws.snapshotVersion++;
                    }
                    if (ws.displayId > 0) self.vdPool.detachSurfaceOnly(windowId);
                    Object minSurf = self.attachedSurfaces.remove(windowId);
                    if (minSurf != null) self.runtimeBridge.releaseSurfaceHandle(minSurf);
                    self.layoutManager.restoreFullscreenBeforeMinimizeLocked(ws);
                    ws.state = WindowContract.STATE_MINIMIZED;
                    ws.minimizedAtMs = now;
                    ws.focused = false;
                    self.layoutManager.promoteTopVisibleFocusLocked(self.sessionsById.values(), now);
                    allSurfacesNowDetached = self.attachedSurfaces.isEmpty();
                    self.markDirtyAndNotifyLocked();
                    break;
                case WindowContract.WIN_ACTION_TOGGLE_MAXIMIZE:
                    self.layoutManager.applyAppOrientationLocked(ws, AppOrientationPolicy.FREE, now, pendingResizes);
                    self.layoutManager.applyToggleMaximizeLocked(self.sessionsById.values(), ws, now, pendingResizes);
                    if (self.config.isFollowAppOrientation() && !ws.manualOrientationOverride && ws.orientationRequest != Integer.MIN_VALUE)
                        self.layoutManager.applyAppOrientationLocked(ws, AppOrientationPolicy.direction(ws.orientationRequest), now, pendingResizes);
                    self.stateSeq.incrementAndGet();
                    notifyDirtyAfterResize = true;
                    break;
                case WindowContract.WIN_ACTION_TOGGLE_FULLSCREEN:
                    self.layoutManager.applyAppOrientationLocked(ws, AppOrientationPolicy.FREE, now, pendingResizes);
                    self.layoutManager.applyToggleFullscreenLocked(self.sessionsById.values(), ws, now, pendingResizes);
                    if (self.config.isFollowAppOrientation() && !ws.manualOrientationOverride && ws.orientationRequest != Integer.MIN_VALUE)
                        self.layoutManager.applyAppOrientationLocked(ws, AppOrientationPolicy.direction(ws.orientationRequest), now, pendingResizes);
                    self.stateSeq.incrementAndGet();
                    notifyDirtyAfterResize = true;
                    break;
                case WindowContract.WIN_ACTION_CLOSE:
                    self.layoutManager.rememberWindowBoundsLocked(ws);
                    self.sessionsById.remove(windowId);
                    Object closeSurf = self.attachedSurfaces.remove(windowId);
                    if (closeSurf != null) self.runtimeBridge.releaseSurfaceHandle(closeSurf);
                    if (ws.displayId > 0) {
                        self.vdPool.detachSurfaceOnly(windowId);
                        displayToRelease = ws.displayId;
                        pkgToClose = ws.pkg;
                        closeUserId = ws.userId;
                    }
                    if (forceStopOnClose && ws.replay == null && !ws.widgetActionOnly && !ws.independentTask && ws.pkg != null && !ws.pkg.isEmpty()
                            && !PackagePolicy.shouldSkipForceStopOnClose(ws.pkg)) {
                        boolean hasOther = false;
                        for (WindowSession other : self.sessionsById.values()) {
                            if (ws.pkg.equals(other.pkg) && ws.userId == other.userId) { hasOther = true; break; }
                        }
                        if (!hasOther) { pkgToClose = ws.pkg; closeUserId = ws.userId; shouldForceStopPkg = true; }
                    }
                    taskToRemove = ws.taskId;
                    self.layoutManager.promoteTopVisibleFocusLocked(self.sessionsById.values(), now);
                    allSurfacesNowDetached = self.attachedSurfaces.isEmpty();
                    self.markDirtyAndNotifyLocked();
                    break;
                case WindowContract.WIN_ACTION_TOGGLE_ORIENTATION:
                    ws.manualOrientationOverride = true;
                    ws.userAdjustedGeometry = true;
                    ws.preAutoOrientationFrame = null;
                    self.layoutManager.applyToggleOrientationLocked(self.sessionsById.values(), ws, now, pendingResizes);
                    self.stateSeq.incrementAndGet();
                    notifyDirtyAfterResize = true;
                    break;
                case WindowContract.WIN_ACTION_RELOAD_APP:
                    independentReload = ws.independentTask || self.hasOtherWindowForSameAppLocked(ws);
                    if (independentReload && (ws.displayId <= 0 ||
                            !self.runtimeBridge.supportsIndependentLaunch(ws.pkg, ws.activityClass, ws.userId))) return false;
                    if (ws.taskId > 0) {
                        for (WindowSession sibling : self.sessionsById.values()) {
                            if (sibling.windowId != windowId && sibling.taskId == ws.taskId) return false;
                        }
                        if (independentReload && !self.runtimeBridge.taskIdentityMatches(ws.taskId, ws.pkg, ws.userId)) return false;
                    }
                    pkgToReload = ws.pkg; reloadUserId = ws.userId; reloadCls = ws.activityClass;
                    reloadDisplayId = ws.displayId; reloadOldTaskId = ws.taskId;
                    ws.taskId = -1; ws.taskConfirmedDisplayId = -1; ws.lastLaunchAtMs = now; ws.lastActiveAtMs = now;
                    ws.orientationActivityKey = "";
                    ws.orientationRequest = Integer.MIN_VALUE;
                    ws.emptyDisplayTicks = 0; ws.emptySinceMs = 0L;
                    self.layoutManager.focusWindowLocked(self.sessionsById.values(), ws, now);
                    self.markDirtyAndNotifyLocked();
                    break;
                default:
                    return false;
            }
        }

        if (!pendingResizes.isEmpty()) {
            self.flushPendingResizes(pendingResizes);
        }
        if (notifyDirtyAfterResize) {
            self.notifySceneDirty();
            return true;
        }

        Set<Integer> tasksToRemoveOnClose = new LinkedHashSet<>();
        if (displayToRelease > 0 && pkgToClose != null) {
            self.runtimeBridge.watchHostTaskAfterClose(pkgToClose, closeUserId);
        }
        if (taskToRemove > 0) tasksToRemoveOnClose.add(taskToRemove);
        if (displayToRelease > 0) {
            List<Integer> displayTasks = self.runtimeBridge.findAllTaskIdsOnDisplay(displayToRelease);
            if (displayTasks != null) {
                for (Integer tid : displayTasks) { if (tid != null && tid > 0) tasksToRemoveOnClose.add(tid); }
            }
            if (tasksToRemoveOnClose.isEmpty() && pkgToClose != null) {
                int fallbackTid = self.runtimeBridge.findTopTaskIdOnDisplay(displayToRelease, pkgToClose, closeUserId);
                if (fallbackTid > 0) tasksToRemoveOnClose.add(fallbackTid);
            }
        }
        synchronized (self.lock) {
            for (WindowSession sibling : self.sessionsById.values()) tasksToRemoveOnClose.remove(sibling.taskId);
        }
        if (displayToRelease > 0) self.runtimeBridge.prepareDisplayRelease(displayToRelease);
        for (int tid : tasksToRemoveOnClose) {
            if (!self.runtimeBridge.removeTaskOnOwnedDisplay(tid, displayToRelease)) {
                shouldForceStopPkg = false;
            }
        }
        if (displayToRelease > 0) {
            self.vdPool.releaseLease(windowId);
            self.runtimeBridge.onDisplayReleased(displayToRelease);
        }
        if (shouldForceStopPkg && pkgToClose != null && !pkgToClose.isEmpty()
                && !self.runtimeBridge.hasHostTask(pkgToClose, closeUserId)) {
            self.runtimeBridge.forceStopPackage(pkgToClose, closeUserId);
        }
        if (allSurfacesNowDetached) self.runtimeBridge.onAllClientSurfacesDetached();
        if (pkgToReload != null && !pkgToReload.isEmpty()) {
            if (reloadOldTaskId > 0) self.runtimeBridge.removeTask(reloadOldTaskId);
            if (!independentReload) self.runtimeBridge.forceStopPackage(pkgToReload, reloadUserId);
            if (reloadDisplayId > 0) {
                int newTid = independentReload
                        ? self.runtimeBridge.launchIndependentFullscreenApp(pkgToReload, reloadCls, reloadUserId, reloadDisplayId, -1)
                        : self.runtimeBridge.relaunchFreshFullscreenApp(pkgToReload, reloadCls, reloadUserId, reloadDisplayId);
                long relaunchedAt = System.currentTimeMillis();
                synchronized (self.lock) {
                    WindowSession ws = self.sessionsById.get(windowId);
                    if (ws != null) {
                        ws.lastLaunchAtMs = relaunchedAt; ws.lastActiveAtMs = relaunchedAt;
                        ws.emptyDisplayTicks = 0; ws.emptySinceMs = 0L;
                        if (newTid > 0) {
                            for (WindowSession sibling : self.sessionsById.values()) {
                                if (sibling.windowId != windowId && sibling.taskId == newTid) { newTid = LAUNCH_REJECTED; break; }
                            }
                        }
                        if (newTid > 0 && ws.displayId == reloadDisplayId) ws.taskId = newTid;
                        else newTid = LAUNCH_REJECTED;
                        self.markDirtyAndNotifyLocked();
                    } else newTid = LAUNCH_REJECTED;
                }
                System.out.println("OPALDESK_DISPLAY_DIAG stage=user_reload wid=" + windowId
                        + " display=" + reloadDisplayId + " previousTid=" + reloadOldTaskId + " resolvedTid=" + newTid
                        + " independent=" + independentReload + " forceStopRequested=" + !independentReload);
                if (independentReload && newTid <= 0) return false;
            }
        }
        return true;
    }

}
