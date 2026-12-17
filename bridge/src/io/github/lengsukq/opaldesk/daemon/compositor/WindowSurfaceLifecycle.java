package io.github.lengsukq.opaldesk.daemon.compositor;

import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;
import io.github.lengsukq.opaldesk.daemon.util.AppIdentity;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.geometry.WindowSnapGeometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine.LAUNCH_REJECTED;
import static io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine.WIDGET_ACTION_WAIT_MS;

final class WindowSurfaceLifecycle {
    private WindowSurfaceLifecycle() {}

    static int openOrFocusWindow(CompositorEngine self,
            String pkg, String activityClass, int userId,
            int reqLeft, int reqTop, int reqRight, int reqBottom, boolean independent, boolean widgetAction, int requestedSlot) {
        if (PackagePolicy.isBlockedWindowPkg(pkg)) return -1;
        int safeUserId = Math.max(0, userId);
        String safeCls = PackagePolicy.isValidClassName(activityClass) ? activityClass : "";
        long now = System.currentTimeMillis();

        int existingWinId = -1;
        int liveSwitchDisplayId = -1;
        synchronized (self.lock) {
            WindowSession existing = requestedSlot >= 0 ? self.findGeometrySlotLocked(pkg, safeUserId, requestedSlot)
                    : independent ? null : self.findByPackageAndUserLocked(pkg, safeUserId);
            if (existing != null) {
                if (widgetAction) {
                    existing.widgetActionUntilMs = now + WIDGET_ACTION_WAIT_MS;
                    existing.lastLaunchAtMs = now;
                    existing.emptyDisplayTicks = 0;
                    existing.emptySinceMs = 0L;
                }
                boolean wasHidden = existing.isMinimized() || existing.isHibernated();
                boolean clsChanged = !safeCls.isEmpty() && !safeCls.equals(existing.activityClass);
                if (clsChanged) {
                    existing.activityClass = safeCls;
                    existing.pendingActivitySwitch = true;
                }
                if (wasHidden) {
                    existing.setStageParked(false);
                    existing.state = WindowContract.STATE_LIVE;
                    existing.minimizedAtMs = 0L;
                } else if (clsChanged && existing.isLive() && existing.displayId > 0) {
                    liveSwitchDisplayId = existing.displayId;
                    existing.pendingActivitySwitch = false;
                    existing.lastLaunchAtMs = now;
                }
                self.layoutManager.focusWindowLocked(self.sessionsById.values(), existing, now);
                self.stateSeq.incrementAndGet();
                existingWinId = existing.windowId;
            }
        }
        if (existingWinId > 0) {
            self.notifySceneDirty();
            if (liveSwitchDisplayId > 0) {
                int tid = self.runtimeBridge.launchExplicitActivityOnDisplay(pkg, safeCls, safeUserId, liveSwitchDisplayId);
                synchronized (self.lock) {
                    WindowSession cur = self.sessionsById.get(existingWinId);
                    if (cur != null && tid > 0) cur.taskId = tid;
                }
            }
            return existingWinId;
        }

        if ((independent || requestedSlot >= 0 && self.hasExistingApp(pkg, safeUserId))
                && !self.runtimeBridge.supportsIndependentLaunch(pkg, safeCls, safeUserId)) return LAUNCH_REJECTED;
        synchronized (self.lock) {
            // A concurrent restore may have allocated this exact slot after the first lookup.
            WindowSession concurrent = requestedSlot >= 0 ? self.findGeometrySlotLocked(pkg, safeUserId, requestedSlot)
                    : independent ? null : self.findByPackageAndUserLocked(pkg, safeUserId);
            if (concurrent != null) return concurrent.windowId;
            return allocateLocked(self, pkg, safeCls, safeUserId, reqLeft, reqTop, reqRight, reqBottom,
                    independent, widgetAction, requestedSlot, now, null, null);
        }
    }

    static int openStageWindow(CompositorEngine self, String pkg, String cls, int userId,
            int left, int top, int right, int bottom, boolean independent) {
        if (userId < 0 || PackagePolicy.isBlockedWindowPkg(pkg)
                || left < 0 || top < 0 || right <= left || bottom <= top
                || right - left < DisplayGeometryUtil.MIN_WINDOW_EDGE_PX
                || bottom - top < DisplayGeometryUtil.MIN_WINDOW_EDGE_PX) return -1;
        String safeCls = PackagePolicy.isValidClassName(cls) ? cls : "";
        if (independent && !self.runtimeBridge.supportsIndependentLaunch(pkg, safeCls, userId)) return LAUNCH_REJECTED;
        synchronized (self.lock) {
            if (right > self.config.getCanvasWidth() || bottom > self.config.getCanvasHeight()) return -1;
            if (!independent && self.findByPackageAndUserLocked(pkg, userId) != null) return -1;
            // Never feed the Stage target into the ordinary user-adjusted DeX bounds path.
            return allocateLocked(self, pkg, safeCls, userId, 0, 0, 0, 0, independent, false, -1,
                    System.currentTimeMillis(), null, new IntRect(left, top, right, bottom));
        }
    }

    /** Caller holds the scene lock and has checked this slot is unoccupied. */
    static int allocateLocked(CompositorEngine self, String pkg, String safeCls, int safeUserId,
            int reqLeft, int reqTop, int reqRight, int reqBottom, boolean independent, boolean widgetAction,
            int requestedSlot, long now, WorkspaceReplayController.Reservation replay, IntRect stageFrame) {
        int canvasW = self.config.getCanvasWidth();
        int canvasH = self.config.getCanvasHeight();
        int canvasDpi = self.config.getCanvasDpi();

        // Stable lowest free ordinal; closing another instance never changes this window's key.
        Set<Integer> usedGeometrySlots = new java.util.HashSet<>();
        for (WindowSession sibling : self.sessionsById.values()) {
            if (sibling.matchesApp(pkg, safeUserId)) usedGeometrySlots.add(sibling.geometryInstanceSlot);
        }
        int geometrySlot = requestedSlot >= 0 ? requestedSlot : 0;
        while (usedGeometrySlots.contains(geometrySlot)) geometrySlot++;
        if (geometrySlot > 9999) return -1;
        String geometryKey = AppIdentity.formatAppKey(pkg, safeUserId)
                + (geometrySlot == 0 ? "" : "#w" + geometrySlot);
        IntRect initialFrame;
        boolean userAdjustedGeometry = false;
        String initialPres = WindowContract.PRES_FLOATING;
        int dockInsetDp = self.config.getDockReservedBottomDp();
        int topBarInsetDp = self.config.getTopBarReservedDp();
        if ((replay == null || !replay.transientFrame())
                && reqRight - reqLeft >= DisplayGeometryUtil.MIN_WINDOW_EDGE_PX
                && reqBottom - reqTop >= DisplayGeometryUtil.MIN_WINDOW_EDGE_PX) {
            userAdjustedGeometry = true;
            initialFrame = WindowSnapGeometry.clampWindowFrame(
                    new IntRect(reqLeft, reqTop, reqRight, reqBottom), canvasW, canvasH, canvasDpi, topBarInsetDp);
        } else {
            DaemonConfig.SavedWindowBounds remembered = self.config.getSavedWindowBounds(geometryKey);
            if (remembered != null) {
                userAdjustedGeometry = remembered.userAdjusted;
                initialPres = remembered.presentation;
                if (!WindowContract.PRES_FLOATING.equals(initialPres)
                        && !WindowContract.PRES_FULLSCREEN.equals(initialPres)) {
                    initialFrame = WindowSnapGeometry.computeSnapFrame(
                            initialPres, canvasW, canvasH, canvasDpi, dockInsetDp, topBarInsetDp,
                            self.config.getDockReservedLeftDp(), self.config.getDockReservedRightDp());
                } else {
                    initialPres = WindowContract.PRES_FLOATING;
                    initialFrame = remembered.toCanvasRect(canvasW, canvasH, canvasDpi, topBarInsetDp);
                }
            } else {
                initialFrame = self.layoutManager.initialWindowFrameLocked(
                        self.sessionsById.size(), self.config.getDefaultWindowPreset());
            }
        }

        int[] spec = self.layoutManager.computeWindowSpecLocked(initialFrame, false, pkg);
        int winId = self.nextWindowId.getAndIncrement();
        String label = self.runtimeBridge.resolveAppLabel(pkg, safeUserId);
        String profileType = (safeUserId > 0)
                ? self.runtimeBridge.resolveProfileType(safeUserId)
                : AppIdentity.PROFILE_PRIMARY;

        WindowSession created = new WindowSession(
                winId, pkg, safeUserId, profileType, safeCls, label, initialFrame,
                spec[0], spec[1], spec[2], now);
        created.presentation = initialPres;
        created.userAdjustedGeometry = userAdjustedGeometry;
        created.independentTask = independent || !usedGeometrySlots.isEmpty();
        created.geometryInstanceSlot = geometrySlot;
        created.renderResolutionPinned = self.config.hasAppRenderResolution(pkg);
        if (widgetAction) {
            created.widgetActionUntilMs = now + WIDGET_ACTION_WAIT_MS;
            created.widgetActionOnly = true;
        }
        if (created.independentTask && replay == null) {
            for (WindowSession sibling : self.sessionsById.values()) {
                if (sibling.matchesApp(pkg, safeUserId)) sibling.independentTask = true;
            }
        }
        if (!WindowContract.PRES_FLOATING.equals(initialPres)) {
            DaemonConfig.SavedWindowBounds remembered = self.config.getSavedWindowBounds(geometryKey);
            if (remembered != null) created.restoreFrame = remembered.toCanvasRect(canvasW, canvasH, canvasDpi, topBarInsetDp);
        }
        if (replay != null) {
            // Pre-stage/pre-multitask geometry is the ordinary remembered frame, not the preview.
            created.replay = replay;
            replay.applyFrameLocked(self, created, reqLeft, reqTop, reqRight, reqBottom);
            self.layoutManager.placeReplayLocked(created);
        } else if (stageFrame != null) {
            // Capture the regular restore geometry and size the very first display atomically.
            // No surface can have been attached before the session enters the scene.
            self.layoutManager.applyFrameUpdateLocked(self.sessionsById.values(), created,
                    stageFrame.left, stageFrame.top, stageFrame.right, stageFrame.bottom,
                    WindowContract.PRES_STAGE_AREA, new ArrayList<>());
        }
        self.sessionsById.put(winId, created);
        if (replay == null) {
            self.layoutManager.focusWindowLocked(self.sessionsById.values(), created, now);
            self.config.recordAppLaunch(pkg);
        }
        self.markDirtyAndNotifyLocked();
        return winId;
    }

    static int attachWindowSurface(CompositorEngine self,
            int windowId, Object surface, int reqContentW, int reqContentH, int reqDpi, float fps) {
        if (surface == null) return -1;
        String pkgToLaunch, clsToLaunch;
        int userIdToLaunch, prevTaskId, assignedDisplayId;
        boolean reusedExistingLease, forceExplicitLaunch, independentTask, waitForWidgetAction, reattachingHelper, restoreFocus;
        long attachmentGeneration;
        WorkspaceReplayController.Reservation replay;

        synchronized (self.lock) {
            WindowSession ws = self.sessionsById.get(windowId);
            if (ws == null) {
                self.runtimeBridge.releaseSurfaceHandle(surface);
                return -1;
            }
            replay = ws.replay;
            if (replay != null && !self.workspaceReplay.canAttachLocked(ws)) {
                self.runtimeBridge.releaseSurfaceHandle(surface);
                return -1;
            }
            int cw = DisplayGeometryUtil.alignEven(
                    reqContentW > 0 ? reqContentW : ws.contentWidth, 240, DisplayGeometryUtil.MAX_WINDOW_EDGE_PX);
            int ch = DisplayGeometryUtil.alignEven(
                    reqContentH > 0 ? reqContentH : ws.contentHeight, 200, DisplayGeometryUtil.MAX_WINDOW_EDGE_PX);
            int customDpi = self.config.resolveEffectiveCustomDpi(ws.pkg);
            boolean useCommittedGeometry = reqContentW <= 0 && reqContentH <= 0 && reqDpi <= 0;
            int dpi = (reqDpi > 0) ? DisplayGeometryUtil.clampDpi(reqDpi)
                    : (useCommittedGeometry && ws.contentDpi > 0 ? DisplayGeometryUtil.clampDpi(ws.contentDpi)
                    : (customDpi > 0 ? customDpi : io.github.lengsukq.opaldesk.input.DisplayTuningBounds.resolveResponsiveDpi(
                            self.layoutManager.responsiveWorkspaceDpiLocked(), self.config.resolveEffectiveWindowScalePct(ws.pkg))));
            ws.renderResolutionPinned = self.config.hasAppRenderResolution(ws.pkg);
            if (ws.renderResolutionPinned) {
                int[] pinned = self.layoutManager.computeWindowSpecLocked(ws.frame, ws.multitaskFrame || WindowContract.PRES_FULLSCREEN.equals(ws.presentation), ws.pkg);
                cw = pinned[0]; ch = pinned[1]; dpi = pinned[2];
            }
            int cfgFps = self.config.getTargetFps();
            float effFps = DisplayGeometryUtil.clampFps(cfgFps > 0 ? cfgFps : fps, 60f);

            reusedExistingLease = self.vdPool.getLease(windowId) != null;
            VirtualDisplayPool.Lease lease = self.vdPool.acquireOrBind(
                    ws, surface, cw, ch, dpi, effFps, self.sessionsById.values(), self::handleWindowEvictedLocked);
            if (lease == null) {
                System.err.println("OPALDESK_ATTACH_VD_FAIL wid=" + windowId + " pkg=" + ws.pkg
                        + " user=" + ws.userId + " size=" + cw + "x" + ch + "@" + dpi + "dpi");
                self.runtimeBridge.releaseSurfaceHandle(surface);
                return -1;
            }
            Object prevSurf = self.attachedSurfaces.put(windowId, surface);
            if (prevSurf != null && prevSurf != surface) self.runtimeBridge.releaseSurfaceHandle(prevSurf);

            ws.contentWidth = cw;
            ws.contentHeight = ch;
            ws.contentDpi = dpi;
            if (ws.displayId != lease.displayId) {
                String densitySource = ws.renderResolutionPinned ? "pinned_spec"
                        : reqDpi > 0 ? "caller" : useCommittedGeometry ? "committed_window"
                        : customDpi > 0 ? "absolute_dpi" : "workspace_scaled";
                System.out.println("OPALDESK_DISPLAY_DIAG stage=attach_spec wid=" + ws.windowId
                        + " display=" + lease.displayId + " content=" + cw + "x" + ch + "@" + dpi
                        + " densitySource=" + densitySource + " configuredAbsoluteDpi=" + customDpi
                        + " appBaseDpi=" + self.config.getCanvasAppBaseDpi()
                        + " scalePct=" + self.config.resolveEffectiveWindowScalePct(ws.pkg)
                        + " supersampleMode=" + self.config.getWindowSupersampleMode());
                ws.taskConfirmedDisplayId = -1;
                ws.orientationActivityKey = "";
                ws.orientationRequest = Integer.MIN_VALUE;
            }
            ws.displayId = lease.displayId;
            ws.vdUniqueId = lease.uniqueId;
            ws.state = WindowContract.STATE_LIVE;
            long nowMs = System.currentTimeMillis();
            ws.lastActiveAtMs = nowMs;
            ws.lastLaunchAtMs = nowMs;
            ws.minimizedAtMs = 0L;
            ws.emptyDisplayTicks = 0;
            ws.emptySinceMs = 0L;

            pkgToLaunch = ws.pkg;
            clsToLaunch = ws.activityClass;
            userIdToLaunch = ws.userId;
            prevTaskId = ws.taskId;
            assignedDisplayId = lease.displayId;
            independentTask = ws.independentTask;
            forceExplicitLaunch = ws.pendingActivitySwitch;
            ws.pendingActivitySwitch = false;
            reattachingHelper = ws.isHelperRecoveryProtected(nowMs);
            restoreFocus = ws.focused;
            attachmentGeneration = ++ws.surfaceGeneration;
            ws.helperReattachDeadlineMs = 0L;
            waitForWidgetAction = ws.widgetActionOnly || ws.widgetActionUntilMs > nowMs;
            self.markDirtyAndNotifyLocked();
        }

        // Never pre-launch an app homepage or force-stop a package for a widget click:
        // either operation could invalidate the original PendingIntent.
        if (waitForWidgetAction) return assignedDisplayId;
        if (replay != null) {
            return self.workspaceReplay.attach(replay, windowId, assignedDisplayId, attachmentGeneration);
        }

        int existingTopTid = (reusedExistingLease && !forceExplicitLaunch)
                ? self.runtimeBridge.findTopVisibleTaskIdOnDisplay(assignedDisplayId, pkgToLaunch, userIdToLaunch) : -1;
        int launchedTid;
        if (reattachingHelper && reusedExistingLease && !forceExplicitLaunch && prevTaskId > 0
                && self.runtimeBridge.taskIdentityMatches(prevTaskId, pkgToLaunch, userIdToLaunch)
                && self.runtimeBridge.inspectTaskDisplayId(prevTaskId) == assignedDisplayId) {
            // A retained task can still exist while its input window is not visible.
            // Recover the surface without promoting an empty display to global focus.
            if (restoreFocus && existingTopTid == prevTaskId) self.runtimeBridge.focusDisplay(assignedDisplayId);
            launchedTid = prevTaskId;
            System.out.println("OPALDESK_HELPER_REATTACH wid=" + windowId + " task=" + prevTaskId);
        } else if (independentTask) {
            launchedTid = self.runtimeBridge.launchIndependentFullscreenApp(pkgToLaunch, clsToLaunch, userIdToLaunch, assignedDisplayId, prevTaskId);
            synchronized (self.lock) {
                if (launchedTid > 0) {
                    for (WindowSession sibling : self.sessionsById.values()) {
                        if (sibling.windowId != windowId && sibling.taskId == launchedTid) {
                            launchedTid = LAUNCH_REJECTED;
                            break;
                        }
                    }
                }
            }
        } else if (forceExplicitLaunch && !clsToLaunch.isEmpty()) {
            launchedTid = self.runtimeBridge.launchExplicitActivityOnDisplay(pkgToLaunch, clsToLaunch, userIdToLaunch, assignedDisplayId);
        } else if (existingTopTid > 0) {
            // Surface recreation alone is not an explicit request to change focus.
            if (restoreFocus) self.runtimeBridge.focusDisplay(assignedDisplayId);
            launchedTid = existingTopTid;
        } else {
            launchedTid = self.runtimeBridge.launchOrMoveFullscreenApp(pkgToLaunch, clsToLaunch, userIdToLaunch, assignedDisplayId, prevTaskId);
        }
        if (launchedTid > 0) {
            if (reattachingHelper || existingTopTid == launchedTid) {
                System.out.println("OPALDESK_DISPLAY_DIAG stage=surface_reuse wid=" + windowId
                        + " display=" + assignedDisplayId + " currentTid=" + launchedTid + " previousTid=" + prevTaskId
                        + " helperReattach=" + reattachingHelper + " liveTaskObserved=" + (existingTopTid == launchedTid));
            }
            synchronized (self.lock) {
                WindowSession ws = self.sessionsById.get(windowId);
                if (ws != null && ws.displayId == assignedDisplayId && ws.surfaceGeneration == attachmentGeneration
                        && self.attachedSurfaces.get(windowId) == surface) {
                    boolean changed = ws.taskId != launchedTid;
                    ws.taskId = launchedTid;
                    if (existingTopTid == launchedTid && ws.taskConfirmedDisplayId != assignedDisplayId) {
                        ws.taskConfirmedDisplayId = assignedDisplayId;
                        changed = true;
                    }
                    if (changed) self.markDirtyAndNotifyLocked();
                }
            }
        } else if (launchedTid == LAUNCH_REJECTED && prevTaskId <= 0 && !reusedExistingLease) {
            // Never close a replaced surface or a window that acquired a task in the meantime.
            if (self.performWindowActionInternal(windowId, WindowContract.WIN_ACTION_CLOSE, null, false, surface)) {
                System.err.println("OPALDESK_ATTACH_LAUNCH_REJECTED wid=" + windowId + " pkg=" + pkgToLaunch
                        + " displayId=" + assignedDisplayId);
                return -1;
            }
        } else {
            System.out.println("OPALDESK_ATTACH_TASK_PENDING wid=" + windowId + " displayId=" + assignedDisplayId);
        }
        return assignedDisplayId;
    }

    static int migrateLiveWindowsToCurrentDisplayDriver(CompositorEngine self) {
        return self.taskReconciler.migrateLiveWindowsToCurrentDisplayDriver();
    }

    static boolean detachWindowSurface(CompositorEngine self, int windowId, boolean releaseDisplay) {
        int releasedDisplayId = -1;
        boolean becameZeroAttachedSurfaces;
        synchronized (self.lock) {
            WindowSession ws = self.sessionsById.get(windowId);
            if (ws == null) return true;
            if (!releaseDisplay && !self.vdPool.detachSurfaceOnly(windowId)) return false;
            boolean hadSurfaces = !self.attachedSurfaces.isEmpty();
            Object surf = self.attachedSurfaces.remove(windowId);
            ++ws.surfaceGeneration;
            if (releaseDisplay && ws.displayId > 0) {
                ws.helperReattachDeadlineMs = 0L;
                releasedDisplayId = ws.displayId;
                self.vdPool.releaseLease(windowId);
                ws.displayId = -1;
                ws.taskConfirmedDisplayId = -1;
                ws.vdUniqueId = "";
                if (!ws.isMinimized()) ws.state = WindowContract.STATE_HIBERNATED;
            }
            if (surf != null) self.runtimeBridge.releaseSurfaceHandle(surf);
            becameZeroAttachedSurfaces = hadSurfaces && self.attachedSurfaces.isEmpty();
            self.markDirtyAndNotifyLocked();
        }
        if (releasedDisplayId > 0) self.runtimeBridge.onDisplayReleased(releasedDisplayId);
        if (becameZeroAttachedSurfaces) self.runtimeBridge.onAllClientSurfacesDetached();
        return true;
    }

    static void detachAllClientSurfaces(CompositorEngine self, boolean recoveringHelper) {
        self.workspaceReplay.onRendererDetached();
        List<Object> surfacesToRelease = new ArrayList<>();
        boolean hadAny;
        boolean failed = false;
        synchronized (self.lock) {
            hadAny = !self.attachedSurfaces.isEmpty() || !self.sessionsById.isEmpty();
            long deadline = recoveringHelper ? System.currentTimeMillis() + 60_000L : 0L;
            for (WindowSession ws : self.sessionsById.values()) {
                ws.helperReattachDeadlineMs = ws.displayId > 0 ? deadline : 0L;
                ++ws.surfaceGeneration;
            }
            for (int windowId : new ArrayList<>(self.attachedSurfaces.keySet())) {
                if (!self.vdPool.detachSurfaceOnly(windowId)) {
                    failed = true;
                    continue;
                }
                Object surface = self.attachedSurfaces.remove(windowId);
                if (surface != null) surfacesToRelease.add(surface);
            }
        }
        for (Object s : surfacesToRelease) self.runtimeBridge.releaseSurfaceHandle(s);
        if (failed) throw new IllegalStateException("Client Surface detach unconfirmed");
        if (hadAny) self.runtimeBridge.onAllClientSurfacesDetached();
    }

}
