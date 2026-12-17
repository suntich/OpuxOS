package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import io.github.lengsukq.opaldesk.daemon.compositor.ParkedTaskState;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CompositorEngineTest {

    @Test public void directRemoteTargetRejectsStaleTaskAndFullscreenChanges() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "direct-input.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 220);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.direct", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(wid);
        // Test the renderer's exact, confirmed target validation independently of device layout.
        ws.focused = true;
        ws.presentation = BridgeProtocol.PRES_FULLSCREEN;
        ws.taskConfirmedDisplayId = ws.displayId;
        assertTrue(ws.taskId > 0);
        io.github.lengsukq.opaldesk.daemon.input.RemoteInputHitMap hit =
                new io.github.lengsukq.opaldesk.daemon.input.RemoteInputHitMap(1, 100, 10, 1920, 1080,
                        wid, ws.displayId, ws.taskId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight,
                        ws.presentation, ws.frame, ws.frame, new IntRect(0, 0, 1920, 1080));
        assertTrue(ws == engine.getDirectRemoteWindow(hit));
        ws.taskConfirmedDisplayId = -1;
        assertNull(engine.getDirectRemoteWindow(hit));
        ws.taskConfirmedDisplayId = ws.displayId;
        ws.contentWidth++;
        assertNull(engine.getDirectRemoteWindow(hit));
        ws.contentWidth--;
        ws.stageParked = true;
        assertNull(engine.getDirectRemoteWindow(hit));
        ws.stageParked = false;
        ws.presentation = BridgeProtocol.PRES_FLOATING;
        assertNull(engine.getDirectRemoteWindow(hit));
        int otherId = engine.openOrFocusWindow("com.example.blocker", "", 600, 100, 1200, 600);
        WindowSession other = engine.getWindowSnapshot(otherId);
        other.focused = false;
        ws.focused = true;
        var withBlocker = new io.github.lengsukq.opaldesk.daemon.input.RemoteInputHitMap(1, 100, 10, 1920, 1080,
                wid, ws.displayId, ws.taskId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight,
                ws.presentation, ws.frame, ws.frame, new IntRect(0, 0, 1920, 1080),
                java.util.Collections.singletonMap(otherId, other.frame));
        assertTrue(ws == engine.getDirectRemoteWindow(withBlocker));
        var layers = new java.util.HashMap<Integer, Integer>();
        layers.put(wid, ws.zOrder);
        layers.put(otherId, other.zOrder);
        var geometry = new io.github.lengsukq.opaldesk.daemon.input.RemoteInputHitMap(1, 100, 10, 1920, 1080,
                wid, ws.displayId, ws.taskId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight,
                ws.presentation, ws.frame, ws.frame, new IntRect(0, 0, 1920, 1080),
                withBlocker.blockers, layers, withBlocker.occludingIds);
        layers.clear(); // the renderer must not mutate the snapshot after publication
        assertTrue(ws == engine.getDirectRemoteWindow(geometry));
        other.zOrder++;
        assertNull(engine.getDirectRemoteWindow(geometry));
        other.zOrder--;
        other.frame = new IntRect(610, 100, 1210, 600);
        assertNull(engine.getDirectRemoteWindow(withBlocker));
    }

    @Test public void reattachingUnfocusedVisibleWindowDoesNotStealFocus() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "reattach-unfocused.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        int a = engine.openOrFocusWindow("com.example.a", "", 0, 0, 0, 0);
        int da = engine.attachWindowSurface(a, new Object(), 800, 600, 240, 60);
        int b = engine.openOrFocusWindow("com.example.b", "", 0, 0, 0, 0);
        engine.attachWindowSurface(b, new Object(), 800, 600, 240, 60);
        assertFalse(engine.getWindowSnapshot(a).focused);
        assertTrue(engine.getWindowSnapshot(b).focused);
        int focuses = runtime.focusDisplayCount;
        int launches = runtime.launchCount;
        assertEquals(da, engine.attachWindowSurface(a, new Object(), 800, 600, 240, 60));
        assertEquals(focuses, runtime.focusDisplayCount);
        assertEquals(launches, runtime.launchCount);
        assertTrue(engine.getWindowSnapshot(b).focused);
    }

    @Test public void migratedHostTaskIsDetachedWithoutRemovingOrForceStoppingIt() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "migrate-host.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 220);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.migrate", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        WindowSession ws = engine.getWindowSnapshot(wid);
        int tid = ws.taskId;
        runtime.topTaskByDisplay.remove(ws.displayId);
        runtime.visibleTaskByDisplay.remove(ws.displayId);
        // The task is still running after reparenting; do not erase the background flag.
        runtime.taskDisplayOverride.put(tid, 0);
        engine.reconcileWithSystemTasks(ws.lastLaunchAtMs + 5000L);
        assertNull(engine.getWindowSnapshot(wid));
        assertFalse(runtime.removedTasks.contains(tid));
        assertTrue(runtime.forceStoppedPackages.isEmpty());
        assertTrue(runtime.aliveTasks.contains(tid));
    }

    @Test public void minimizedTaskReturningToHostIsDetachedWithoutKillingIt() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "minimized-host.conf"));
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.migrate", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        WindowSession ws = engine.getWindowSnapshot(wid);
        int tid = ws.taskId;
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_MINIMIZE, null));
        runtime.taskDisplayOverride.put(tid, 0);
        runtime.topTaskByDisplay.remove(ws.displayId);
        runtime.visibleTaskByDisplay.remove(ws.displayId);
        engine.reconcileWithSystemTasks(ws.lastLaunchAtMs + 5000L);
        assertNull(engine.getWindowSnapshot(wid));
        assertFalse(runtime.removedTasks.contains(tid));
        assertTrue(runtime.aliveTasks.contains(tid));
    }

    @Test public void closeDoesNotRemoveTaskAlreadyReturnedToHost() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "close-host.conf"));
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.migrate", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        int tid = engine.getWindowSnapshot(wid).taskId;
        runtime.taskDisplayOverride.put(tid, 0);
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertTrue(runtime.aliveTasks.contains(tid));
        assertFalse(runtime.removedTasks.contains(tid));
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }


    @Test public void helperDeathReusesOriginalTaskAndDisplayWithoutResize() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "reattach.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.recover", "", 0, 0, 0, 0);
        int display = engine.attachWindowSurface(wid, new Object(), 800, 600, 240, 60);
        WindowSession ws = engine.getWindowSnapshot(wid);
        int task = ws.taskId;
        runtime.taskDisplayOverride.put(task, display);
        runtime.visibleTaskByDisplay.remove(display);
        int launches = runtime.launchCount, resizes = driver.resizeCount;
        int focuses = runtime.focusDisplayCount;
        engine.detachAfterHelperDeath();
        engine.reconcileWithSystemTasks(System.currentTimeMillis() + 10_000);
        assertEquals(display, engine.getWindowSnapshot(wid).displayId);
        assertEquals(display, engine.attachWindowSurface(wid, new Object(), 800, 600, 240, 60));
        assertEquals(task, engine.getWindowSnapshot(wid).taskId);
        assertEquals(launches, runtime.launchCount);
        assertEquals("A retained but invisible task must not steal global focus", focuses, runtime.focusDisplayCount);
        assertEquals(resizes, driver.resizeCount);
        assertEquals(0, driver.releaseDisplayCount);
        assertTrue(runtime.aliveTasks.contains(task));
    }

    @Test public void windowMemoryCoalescesBurstAndSeparatesInstanceKeys() throws Exception {
        File file = new File(tmpDir.getRoot(), "bounds.conf");
        DaemonConfig cfg = new DaemonConfig(file);
        String pkg = "com.example.geometry";
        File bounds = new File(tmpDir.getRoot(), "opaldesk_app_bounds.conf");
        cfg.rememberWindowBounds(pkg, new IntRect(100, 100, 800, 600), 1920, 1200, BridgeProtocol.PRES_FLOATING, true);
        String first = new String(java.nio.file.Files.readAllBytes(bounds.toPath()), StandardCharsets.UTF_8);
        cfg.rememberWindowBounds(pkg, new IntRect(200, 100, 1000, 600), 1920, 1200, BridgeProtocol.PRES_FLOATING, true);
        cfg.rememberWindowBounds(pkg + "#w1", new IntRect(500, 100, 1300, 700), 1920, 1200, BridgeProtocol.PRES_FLOATING, true);
        cfg.rememberWindowBounds(pkg + "#u999", new IntRect(800, 100, 1600, 900), 1920, 1200, BridgeProtocol.PRES_FLOATING, true);
        assertEquals(first, new String(java.nio.file.Files.readAllBytes(bounds.toPath()), StandardCharsets.UTF_8));
        cfg.flushPendingWindowBounds();
        DaemonConfig loaded = new DaemonConfig(file);
        loaded.loadAll();
        assertEquals(200f/1920, loaded.getSavedWindowBounds(pkg).leftRatio, 0.001f);
        assertEquals(500f/1920, loaded.getSavedWindowBounds(pkg + "#w1").leftRatio, 0.001f);
        assertEquals(800f/1920, loaded.getSavedWindowBounds(pkg + "#u999").leftRatio, 0.001f);
        assertFalse(DaemonConfig.isValidWindowBoundsKey(pkg + "#w0"));
        assertFalse(DaemonConfig.isValidWindowBoundsKey(pkg + "#../../"));
    }

    @Test public void pinnedResolutionSurvivesAttachAndWindowResizeAndCanReset() {
        File file = new File(tmpDir.getRoot(), "render.conf");
        DaemonConfig cfg = new DaemonConfig(file);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        String pkg = "com.example.render";
        assertFalse(cfg.setAppRenderResolution(pkg, 4096, 4096));
        assertFalse(cfg.setAppRenderResolution(pkg, 1279, 720));
        assertTrue(cfg.setAppRenderResolution(pkg, 1280, 720));
        DaemonConfig loaded = new DaemonConfig(file);
        loaded.loadAll();
        assertEquals(1280, loaded.getAppRenderResolution(pkg)[0]);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int wid = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 800, 600, 240, 60);
        WindowSession ws = engine.getWindowSnapshot(wid);
        assertTrue(ws.renderResolutionPinned);
        assertEquals(1280, ws.contentWidth);
        assertEquals(720, ws.contentHeight);
        engine.updateWindowFrame(wid, 100, 100, 900, 900, BridgeProtocol.PRES_FLOATING);
        engine.resizeWindowDisplay(wid, 640, 480, 240);
        assertEquals(1280, ws.contentWidth);
        assertEquals(720, ws.contentHeight);
        assertTrue(cfg.setAppRenderResolution(pkg, 0, 0));
        engine.reapplyAppDpi(pkg);
        assertFalse(ws.renderResolutionPinned);
        assertNull(cfg.getAppRenderResolution(pkg));
    }

    @Test public void independentWindowSlotsDoNotOverwriteEachOther() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "slots.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        FakeRuntime runtime = new FakeRuntime();
        runtime.independentSupported = true;
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        String pkg = "com.example.slots";
        int a = engine.openOrFocusWindow(pkg, "", 0, 100, 100, 800, 600);
        int c = engine.openOrFocusWindow(pkg, "", 0, 500, 100, 1300, 700, true);
        int u = engine.openOrFocusWindow(pkg, "", 999, 800, 100, 1600, 900);
        assertEquals(0, engine.getWindowSnapshot(a).geometryInstanceSlot);
        assertEquals(1, engine.getWindowSnapshot(c).geometryInstanceSlot);
        assertEquals(0, engine.getWindowSnapshot(u).geometryInstanceSlot);
        engine.closeAllWindows(false);
        cfg.flushPendingWindowBounds();
        assertTrue(cfg.getSavedWindowBounds(pkg).leftRatio < cfg.getSavedWindowBounds(pkg + "#w1").leftRatio);
        assertTrue(cfg.getSavedWindowBounds(pkg + "#w1").leftRatio < cfg.getSavedWindowBounds(pkg + "#u999").leftRatio);
        int reopened = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0, 0);
        int reopened2 = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0, 0, true);
        assertTrue(engine.getWindowSnapshot(reopened).frame.left < engine.getWindowSnapshot(reopened2).frame.left);
    }

    @Test public void restoringExactSlotsIsIdempotentAndPreservesSparseInstance() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "restore-instance.conf"));
        FakeRuntime runtime = new FakeRuntime();
        runtime.independentSupported = true;
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        String pkg = "com.example.restore";
        int second = engine.restoreWindowInstance(pkg, "", 0, 400, 100, 1200, 700, 3, true);
        int first = engine.restoreWindowInstance(pkg, "", 0, 100, 100, 800, 600, 0, false);
        assertTrue(second > 0 && first > 0 && first != second);
        assertEquals(3, engine.getWindowSnapshot(second).geometryInstanceSlot);
        assertEquals(0, engine.getWindowSnapshot(first).geometryInstanceSlot);
        assertEquals(second, engine.restoreWindowInstance(pkg, "", 0, 400, 100, 1200, 700, 3, true));
        assertEquals(first, engine.restoreWindowInstance(pkg, "", 0, 100, 100, 800, 600, 0, true));
        assertEquals(2, engine.getWindowCount());
    }

    @Test public void helperRecoveryProtectsLeasesAtAdmissionAndOnlyFocusesOriginalWindow() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "recover-capacity.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 2, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 2, false), runtime, null);
        int a = engine.openOrFocusWindow("com.example.a", "", 0, 0, 0, 0);
        int da = engine.attachWindowSurface(a, new Object(), 800, 600, 240, 60);
        int b = engine.openOrFocusWindow("com.example.b", "", 0, 0, 0, 0);
        int db = engine.attachWindowSurface(b, new Object(), 800, 600, 240, 60);
        WindowSession wa = engine.getWindowSnapshot(a), wb = engine.getWindowSnapshot(b);
        runtime.taskDisplayOverride.put(wa.taskId, da);
        runtime.taskDisplayOverride.put(wb.taskId, db);
        engine.detachAfterHelperDeath();
        int focuses = runtime.focusDisplayCount;
        assertEquals(da, engine.attachWindowSurface(a, new Object(), 800, 600, 240, 60));
        assertEquals(focuses, runtime.focusDisplayCount);
        assertEquals(db, engine.attachWindowSurface(b, new Object(), 800, 600, 240, 60));
        assertEquals(focuses + 1, runtime.focusDisplayCount);
        engine.detachAfterHelperDeath();
        int c = engine.openOrFocusWindow("com.example.c", "", 0, 0, 0, 0);
        assertEquals(-1, engine.attachWindowSurface(c, new Object(), 800, 600, 240, 60));
        assertEquals(da, wa.displayId);
        assertEquals(db, wb.displayId);
        assertEquals(0, driver.releaseDisplayCount);
    }

    @Test public void recoveryGenerationRejectsTaskObservationFromOldSurface() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "recover-generation.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        int id = engine.openOrFocusWindow("com.example.race", "", 0, 0, 0, 0);
        int d = engine.attachWindowSurface(id, new Object(), 800, 600, 240, 60);
        WindowSession ws = engine.getWindowSnapshot(id);
        int task = ws.taskId;
        runtime.taskDisplayOverride.put(task, d);
        runtime.visibleTaskByDisplay.remove(d);
        long now = System.currentTimeMillis();
        ws.lastLaunchAtMs = now - 10000;
        ws.lastActiveAtMs = now - 10000;
        ws.emptyDisplayTicks = 4;
        ws.emptySinceMs = now - 10000;
        runtime.onRunningTaskQuery = () -> {
            runtime.onRunningTaskQuery = null;
            engine.detachAfterHelperDeath();
            engine.attachWindowSurface(id, new Object(), 800, 600, 240, 60);
        };
        engine.reconcileWithSystemTasks(now);
        assertEquals(BridgeProtocol.STATE_LIVE, ws.state);
        assertEquals(task, ws.taskId);
        assertTrue(runtime.aliveTasks.contains(task));
    }

    @Test public void failedResolutionWriteDoesNotPublishNewValue() throws Exception {
        File file = new File(tmpDir.getRoot(), "render-failure.conf");
        DaemonConfig cfg = new DaemonConfig(file);
        String pkg = "com.example.render";
        assertTrue(cfg.setAppRenderResolution(pkg, 1280, 720));
        File stored = new File(tmpDir.getRoot(), "opaldesk_app_render_resolutions.conf");
        assertTrue(stored.delete());
        assertTrue(stored.mkdir());
        assertTrue(new File(stored, "prevent-replace").createNewFile());
        assertFalse(cfg.setAppRenderResolution(pkg, 1600, 900));
        assertEquals(1280, cfg.getAppRenderResolution(pkg)[0]);
        assertFalse(cfg.setAppRenderResolution(pkg, 0, 0));
        assertEquals(720, cfg.getAppRenderResolution(pkg)[1]);
    }

    @Rule
    public TemporaryFolder tmpDir = new TemporaryFolder();

    static class RecordingDriver implements VirtualDisplayPool.DisplayDriver {
        final AtomicInteger nextDisplayId = new AtomicInteger(200);
        final List<String> events = new ArrayList<>();
        int resizeCount = 0;
        int detachSurfaceCount = 0;
        int releaseDisplayCount = 0;
        boolean failDetach;

        @Override
        public boolean detachVirtualDisplaySurface(Object handle) {
            if (failDetach) return false;
            setVirtualDisplaySurface(handle, null);
            return true;
        }

        @Override
        public CreatedDisplay createVirtualDisplay(
                String name, int width, int height, int dpi, float fps, Object surface, boolean allowSecure) {
            int id = nextDisplayId.getAndIncrement();
            events.add("createVd:" + id);
            return new CreatedDisplay("vd-" + id, id, "uid-" + id);
        }

        @Override
        public void resizeVirtualDisplay(Object handle, int width, int height, int dpi) {
            resizeCount++;
        }

        @Override
        public void setVirtualDisplaySurface(Object handle, Object surface) {
            if (surface == null) {
                detachSurfaceCount++;
                events.add("detachSurface:" + handle);
            } else {
                events.add("attachSurface:" + handle);
            }
        }

        @Override
        public void releaseVirtualDisplay(Object handle, int displayId) {
            releaseDisplayCount++;
            events.add("releaseVd:" + displayId);
        }

        @Override
        public byte[] captureTaskSnapshotBytes(int taskId) {
            return ("jpeg-" + taskId).getBytes(StandardCharsets.UTF_8);
        }
    }

    @Test
    public void testBackDuringVideoOrientationRestoreDoesNotMinimizeOrDetachSurface() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "back-video-rotation.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1200, 2608, 320);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.video", "", 0, 0, 0, 0);
        int display = engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(wid);
        int task = ws.taskId;
        assertTrue(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 0, true));
        assertTrue(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 1, true));
        assertTrue(ws.contentHeight > ws.contentWidth);
        int releases = runtime.releasedSurfaceCount;
        int launches = runtime.launchCount;
        runtime.visibleTaskByDisplay.remove(display);
        assertTrue(engine.reconcileWindowAfterBack(wid));
        assertEquals(BridgeProtocol.STATE_LIVE, ws.state);
        // Some OEMs temporarily report neither a visible nor a running activity.
        runtime.runningBgTasks.remove(task);
        assertTrue(engine.reconcileWindowAfterBack(wid));
        assertTrue(ws == engine.getWindowSnapshot(wid));
        assertEquals(BridgeProtocol.STATE_LIVE, ws.state);
        assertEquals(display, ws.displayId);
        assertEquals(releases, runtime.releasedSurfaceCount);
        assertEquals(launches, runtime.launchCount);
        assertEquals(0, ws.emptyDisplayTicks);
        runtime.runningBgTasks.add(task);
        runtime.visibleTaskByDisplay.put(display, task);
        assertFalse(engine.reconcileWindowAfterBack(wid));
        engine.reconcileWithSystemTasks(ws.lastResizeAtMs + CompositorEngine.RESIZE_RECONCILE_GRACE_MS + 100L);
        assertEquals(BridgeProtocol.STATE_LIVE, ws.state);
        // A genuine root Back after the transition still minimizes.
        ws.lastResizeAtMs = System.currentTimeMillis() - CompositorEngine.RESIZE_RECONCILE_GRACE_MS - 100L;
        runtime.visibleTaskByDisplay.remove(display);
        assertFalse(engine.reconcileWindowAfterBack(wid));
        assertEquals(BridgeProtocol.STATE_MINIMIZED, ws.state);
    }

    @Test
    public void testBackTaskQueryCannotCommitObservationAcrossResize() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "back-query-race.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("com.example.video", "", 0, 0, 0, 0);
        int display = engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        WindowSession ws = engine.getWindowSnapshot(wid);
        ws.lastResizeAtMs = 0L;
        runtime.visibleTaskByDisplay.remove(display);
        runtime.onRunningTaskQuery = () -> ws.markResized(System.currentTimeMillis());
        assertTrue(engine.reconcileWindowAfterBack(wid));
        assertEquals(BridgeProtocol.STATE_LIVE, ws.state);
        assertEquals(0, runtime.releasedSurfaceCount);
    }

    @Test
    public void testVideoLandscapeRequestOnPortraitCanvasWithFullscreenAndMaximized() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "portrait-video.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1200, 2608, 320);
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int wid = engine.openOrFocusWindow("com.example.video", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(wid);
        assertTrue(engine.updateWindowFrame(wid, 100, 200, 900, 1700, BridgeProtocol.PRES_FLOATING));
        assertFalse(ws.manualOrientationOverride);
        IntRect original = ws.frame;
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, "com.example.video/.Player", 0, true));
        assertEquals(BridgeProtocol.PRES_FULLSCREEN, ws.presentation);
        assertTrue(ws.contentWidth > ws.contentHeight);
        assertTrue(ws.frame.left >= 0 && ws.frame.right <= 1200 && ws.frame.bottom <= 2608);
        assertEquals(original.width(), ws.restoreFrame.width());
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2608, 1200, 320);
        engine.refitAppOrientationWindows();
        assertEquals(2608, ws.frame.width());
        assertEquals(1200, ws.frame.height());
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, "com.example.video/.Player", -1, true));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1200, 2608, 320);
        engine.refitAppOrientationWindows();
        assertTrue(ws.contentHeight > ws.contentWidth);
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null));
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, "com.example.video/.Player", 6, true));
        assertEquals(BridgeProtocol.PRES_MAXIMIZED, ws.presentation);
        assertTrue(ws.contentWidth > ws.contentHeight);
        cfg.updateDisplayPrefs(-1, -1, -1, -1, 0);
        engine.restoreAutomaticOrientationWindows();
        assertTrue(ws.contentHeight > ws.contentWidth);
        assertEquals(Integer.MIN_VALUE, ws.orientationRequest);
    }

    static class FakeRuntime implements CompositorEngine.AppRuntimeBridge {
        final AtomicInteger nextTaskId = new AtomicInteger(900);
        final Set<Integer> aliveTasks = new HashSet<>();
        final Set<Integer> runningBgTasks = new HashSet<>();
        final Map<Integer, Integer> taskDisplayOverride = new HashMap<>();

        @Override public ParkedTaskState inspectParkedTask(int taskId, int displayId) {
            int actual = inspectTaskDisplayId(taskId);
            if (actual == 0) return ParkedTaskState.ON_HOST;
            if (actual > 0 || isTaskRunningWithActivities(taskId, displayId)) return ParkedTaskState.KEEP;
            return ParkedTaskState.EMPTY;
        }

        @Override public int inspectTaskDisplayId(int taskId) {
            return taskDisplayOverride.getOrDefault(taskId, -1);
        }
        final Map<Integer, Integer> topTaskByDisplay = new HashMap<>();
        final Map<Integer, List<Integer>> allTasksByDisplay = new HashMap<>();
        final Map<Integer, Integer> visibleTaskByDisplay = new HashMap<>();
        final Set<Integer> removedTasks = new HashSet<>();
        final List<String> forceStoppedPackages = new ArrayList<>();
        final List<String> events;
        int launchCount = 0;
        Integer forcedLaunchResult = null;
        boolean independentSupported = false;
        int independentLaunchCount = 0;
        int focusDisplayCount = 0;
        int allSurfacesDetachedCount = 0;
        int releasedSurfaceCount = 0;
        Runnable onRunningTaskQuery;

        FakeRuntime() {
            this(new ArrayList<>());
        }

        FakeRuntime(List<String> sharedEvents) {
            this.events = sharedEvents;
        }

        @Override
        public String resolveAppLabel(String pkg) {
            return "Label:" + pkg;
        }

        @Override
        public int launchOrMoveFullscreenApp(String pkg, String cls, int displayId, int existingTaskId) {
            launchCount++;
            if (forcedLaunchResult != null) return forcedLaunchResult;
            int tid = (existingTaskId > 0) ? existingTaskId : nextTaskId.getAndIncrement();
            aliveTasks.add(tid);
            runningBgTasks.add(tid);
            topTaskByDisplay.put(displayId, tid);
            visibleTaskByDisplay.put(displayId, tid);
            events.add("launch:" + tid + "@d" + displayId);
            return tid;
        }

        @Override
        public boolean supportsIndependentLaunch(String pkg, String cls, int userId) { return independentSupported; }

        @Override
        public boolean taskIdentityMatches(int taskId, String pkg, int userId) { return aliveTasks.contains(taskId); }

        @Override
        public int findOwnedVisibleTask(int displayId, String pkg, int userId, int ownedTaskId) {
            int found = topTaskByDisplay.getOrDefault(displayId, -1);
            return found > 0 && (ownedTaskId <= 0 || ownedTaskId == found) ? found : -1;
        }


        @Override
        public int launchIndependentFullscreenApp(String pkg, String cls, int userId, int displayId, int ownedTaskId) {
            independentLaunchCount++;
            return launchOrMoveFullscreenApp(pkg, cls, displayId, ownedTaskId);
        }

        @Override
        public int launchExplicitActivityOnDisplay(String pkg, String cls, int displayId) {
            launchCount++;
            int tid = topTaskByDisplay.getOrDefault(displayId, nextTaskId.getAndIncrement());
            aliveTasks.add(tid);
            runningBgTasks.add(tid);
            topTaskByDisplay.put(displayId, tid);
            visibleTaskByDisplay.put(displayId, tid);
            events.add("explicit:" + cls + "@d" + displayId);
            return tid;
        }

        @Override
        public int findTopTaskIdOnDisplay(int displayId, String expectedPkg) {
            return topTaskByDisplay.getOrDefault(displayId, -1);
        }

        @Override
        public List<Integer> findAllTaskIdsOnDisplay(int displayId) {
            List<Integer> extra = allTasksByDisplay.get(displayId);
            if (extra != null) return new ArrayList<>(extra);
            Integer top = topTaskByDisplay.get(displayId);
            if (top != null && top > 0) return java.util.Collections.singletonList(top);
            return java.util.Collections.emptyList();
        }

        @Override
        public int findTopVisibleTaskIdOnDisplay(int displayId, String expectedPkg) {
            Integer top = topTaskByDisplay.get(displayId);
            if (top == null || top <= 0) return -1;
            return visibleTaskByDisplay.getOrDefault(displayId, -1);
        }

        @Override
        public boolean isTaskRunningWithActivities(int taskId, int displayId) {
            if (onRunningTaskQuery != null) onRunningTaskQuery.run();
            if (aliveTasks.contains(taskId) && runningBgTasks.contains(taskId)) {
                return true;
            }
            Integer dispTid = topTaskByDisplay.get(displayId);
            return dispTid != null && aliveTasks.contains(dispTid) && runningBgTasks.contains(dispTid);
        }

        @Override
        public Set<Integer> collectAliveTaskIds() {
            return new HashSet<>(aliveTasks);
        }

        @Override
        public void removeTask(int taskId) {
            aliveTasks.remove(taskId);
            removedTasks.add(taskId);
            events.add("removeTask:" + taskId);
        }

        @Override
        public void forceStopPackage(String pkg) {
            forceStoppedPackages.add(pkg);
            events.add("forceStop:" + pkg);
        }

        @Override
        public void focusDisplay(int displayId) {
            focusDisplayCount++;
            events.add("focusDisplay:" + displayId);
        }

        @Override
        public void onAllClientSurfacesDetached() {
            allSurfacesDetachedCount++;
            events.add("allSurfacesDetached");
        }

        @Override
        public void onDisplayReleased(int displayId) {
            topTaskByDisplay.remove(displayId);
            events.add("onDisplayReleased:" + displayId);
        }

        @Override
        public void releaseSurfaceHandle(Object surface) { releasedSurfaceCount++; }
    }
}
