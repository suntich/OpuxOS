package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;


import io.github.lengsukq.opaldesk.daemon.CompositorEngineTest.FakeRuntime;
import io.github.lengsukq.opaldesk.daemon.CompositorEngineTest.RecordingDriver;

public class WindowSurfaceLifecycleTest {

    @Rule
    public TemporaryFolder tmpDir = new TemporaryFolder();

    @Test
    public void testFailedSurfaceDetachRetainsHandleUntilSuccessfulRetry() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "detach.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.openOrFocusWindow("org.mozilla.firefox", "", 0, 0, 0, 0);
        assertTrue(engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f) > 0);
        int released = runtime.releasedSurfaceCount;
        driver.failDetach = true;
        assertFalse(engine.detachWindowSurface(wid, false));
        try {
            engine.detachAllClientSurfaces();
            throw new AssertionError("Unconfirmed detach must fail cleanup");
        } catch (IllegalStateException expected) {
            assertEquals(released, runtime.releasedSurfaceCount);
        }
        driver.failDetach = false;
        engine.detachAllClientSurfaces();
        assertEquals(released + 1, runtime.releasedSurfaceCount);
        assertNotNull(engine.getWindowSnapshot(wid));
    }

    @Test
    public void testWidgetActionAllocatesDisplayWithoutLaunchingHomeOrForceStopping() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int wid = engine.prepareWidgetActionWindow("org.mozilla.firefox", 0);
        assertTrue(wid > 0);
        assertEquals(wid, engine.prepareWidgetActionWindow("org.mozilla.firefox", 0));
        assertTrue(engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f) > 0);
        WindowSession pending = engine.getWindowSnapshot(wid);
        assertTrue(pending.widgetActionOnly);
        assertEquals(-1, pending.taskId);
        assertEquals(0, runtime.launchCount);
        assertTrue(runtime.forceStoppedPackages.isEmpty());
        engine.reconcileWithSystemTasks(pending.widgetActionUntilMs - 1L);
        assertNotNull(engine.getWindowSnapshot(wid));
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }

    @Test
    public void testUnattachedWidgetWindowExpiresWithoutAffectingOtherApps() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        int normal = engine.openOrFocusWindow("com.example.normal", "", 0, 0, 0, 0);
        int wid = engine.prepareWidgetActionWindow("org.mozilla.firefox", 0);
        engine.reconcileWithSystemTasks(engine.getWindowSnapshot(wid).widgetActionUntilMs + 1L);
        assertNull(engine.getWindowSnapshot(wid));
        assertNotNull(engine.getWindowSnapshot(normal));
        assertEquals(0, runtime.launchCount);
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }

    @Test
    public void testFreshRejectedLaunchClosesOnlyItsWindowWithoutForceStop() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, () -> {});
        int wid = engine.openOrFocusWindow("org.mozilla.firefox", "", 0, 0, 0, 0);
        runtime.forcedLaunchResult = CompositorEngine.LAUNCH_REJECTED;
        assertEquals(-1, engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f));
        assertNull(engine.getWindowSnapshot(wid));
        assertEquals(1, driver.releaseDisplayCount);
        assertTrue(runtime.forceStoppedPackages.isEmpty());
        assertTrue(runtime.removedTasks.isEmpty());
        runtime.forcedLaunchResult = -1;
        int pending = engine.openOrFocusWindow("org.mozilla.firefox", "", 0, 0, 0, 0);
        assertTrue(engine.attachWindowSurface(pending, new Object(), 0, 0, 0, 60f) > 0);
        assertNotNull(engine.getWindowSnapshot(pending));
    }

    @Test
    public void testAsyncSurfaceAttachUsesLatestCommittedGeometry() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), new FakeRuntime(), () -> {});
        int wid = engine.openOrFocusWindow("org.mozilla.firefox", "", 0, 0, 0, 0);
        assertTrue(engine.resizeWindowDisplay(wid, 800, 600, 260));
        assertTrue(engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f) > 0);
        WindowSession current = engine.getWindowSnapshot(wid);
        assertEquals(800, current.contentWidth);
        assertEquals(600, current.contentHeight);
        assertEquals(260, current.contentDpi);
    }

    @Test
    public void testTransientStageLayoutRestoresNormalGeometryAndDoesNotStealFocus() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "stage.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int w1 = engine.openOrFocusWindow("com.example.notes", "", 0, 0, 0, 0);
        engine.updateWindowFrame(w1, 200, 160, 1000, 760, BridgeProtocol.PRES_FLOATING);
        IntRect original = engine.getWindowSnapshot(w1).frame;
        int w2 = engine.openOrFocusWindow("com.example.browser", "", 0, 0, 0, 0);
        assertTrue(engine.getWindowSnapshot(w2).focused);
        assertTrue(engine.updateWindowFrame(w1, 300, 100, 1900, 1100, BridgeProtocol.PRES_STAGE_AREA));
        assertEquals(new IntRect(300, 100, 1900, 1100), engine.getWindowSnapshot(w1).frame);
        assertTrue(engine.getWindowSnapshot(w2).focused);
        assertTrue(engine.updateWindowFrame(w1, 500, 200, 1300, 800, BridgeProtocol.PRES_STAGE_AREA));
        assertTrue(engine.updateWindowFrame(w1, 0, 0, 0, 0, BridgeProtocol.PRES_STAGE_RESTORE));
        assertEquals(original, engine.getWindowSnapshot(w1).frame);
        assertTrue(engine.getWindowSnapshot(w2).focused);
        assertTrue(engine.updateWindowFrame(w1, 0, 0, 0, 0, BridgeProtocol.PRES_STAGE_RESTORE));
        assertEquals(original, engine.getWindowSnapshot(w1).frame);
    }

    @Test
    public void testStageRestorePreservesMaximizedPresentationAndFloatingRestoreFrame() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "stage2.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int w = engine.openOrFocusWindow("com.example.notes", "", 0, 0, 0, 0);
        engine.updateWindowFrame(w, 200, 160, 1000, 760, BridgeProtocol.PRES_FLOATING);
        IntRect floating = engine.getWindowSnapshot(w).frame;
        engine.performWindowAction(w, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null);
        IntRect maximized = engine.getWindowSnapshot(w).frame;
        assertTrue(engine.updateWindowFrame(w, 300, 100, 1900, 1100, BridgeProtocol.PRES_STAGE_AREA));
        assertEquals(BridgeProtocol.PRES_FLOATING, engine.getWindowSnapshot(w).presentation);
        assertTrue(engine.updateWindowFrame(w, 0, 0, 0, 0, BridgeProtocol.PRES_STAGE_RESTORE));
        assertEquals(BridgeProtocol.PRES_MAXIMIZED, engine.getWindowSnapshot(w).presentation);
        assertEquals(maximized, engine.getWindowSnapshot(w).frame);
        engine.performWindowAction(w, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null);
        assertEquals(floating, engine.getWindowSnapshot(w).frame);
    }

    @Test
    public void testMoveWithoutSizeChangePerformsZeroVirtualDisplayResizes() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime();
        AtomicInteger dirtyEvents = new AtomicInteger();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, dirtyEvents::incrementAndGet);

        int w1 = engine.openOrFocusWindow("org.mozilla.firefox", "", 0, 0, 0, 0);
        assertTrue(w1 > 0);
        int dispId = engine.attachWindowSurface(w1, new Object(), 1000, 700, 200, 120f);
        assertTrue(dispId >= 200);
        assertEquals(0, driver.resizeCount);

        WindowSession before = engine.getWindowSnapshot(w1);
        int width = before.frame.width();
        int height = before.frame.height();

        // Pure translation move (same width & height): MUST NOT resize the underlying VirtualDisplay!
        assertTrue(engine.updateWindowFrame(w1, 240, 160, 240 + width, 160 + height, BridgeProtocol.PRES_FLOATING));
        assertEquals("Pure window translation must trigger 0 VirtualDisplay resizes", 0, driver.resizeCount);

        // Snap left & toggle maximize: MUST resize VirtualDisplay and preserve restoreFrame
        IntRect savedFloating = engine.getWindowSnapshot(w1).frame;
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null));
        assertEquals(BridgeProtocol.PRES_MAXIMIZED, engine.getWindowSnapshot(w1).presentation);
        assertEquals(1, driver.resizeCount);

        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null));
        assertEquals(BridgeProtocol.PRES_FLOATING, engine.getWindowSnapshot(w1).presentation);
        assertEquals(savedFloating, engine.getWindowSnapshot(w1).frame);

        // Toggle true app fullscreen: fills full canvas edge-to-edge (0, 0, 1920, 1200) with zero header subtraction
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        WindowSession fsWin = engine.getWindowSnapshot(w1);
        assertEquals(BridgeProtocol.PRES_FULLSCREEN, fsWin.presentation);
        assertEquals(new IntRect(0, 0, 1920, 1200), fsWin.frame);
        assertEquals(1920, fsWin.contentWidth);
        assertEquals(1200, fsWin.contentHeight);

        // Toggle fullscreen off -> cleanly restores floating frame
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertEquals(BridgeProtocol.PRES_FLOATING, engine.getWindowSnapshot(w1).presentation);
        assertEquals(savedFloating, engine.getWindowSnapshot(w1).frame);
    }

    @Test
    public void testProfilePersistenceLruHibernationWakeAndDeadTaskCleanup() throws Exception {
        File confF = new File(tmpDir.getRoot(), "main.conf");
        File profF = new File(tmpDir.getRoot(), "profiles.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 2, false);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        // Reject blocked system packages
        assertEquals(-1, engine.openOrFocusWindow("com.android.systemui", "", 0, 0, 0, 0));
        assertEquals(-1, engine.openOrFocusWindow(BridgeBuildConfig.HELPER_PACKAGE, "", 0, 0, 0, 0));

        int w1 = engine.openOrFocusWindow("com.tiktok.lite", "", 0, 0, 0, 0);
        int w2 = engine.openOrFocusWindow("com.Slack", "", 0, 0, 0, 0);
        int w3 = engine.openOrFocusWindow("org.telegram.messenger", "", 0, 0, 0, 0);

        assertFalse("Obsolete window profile file must not be created", profF.exists());
        assertTrue(engine.attachWindowSurface(w1, "surf1", 540, 1080, 320, 60f) > 0);
        Thread.sleep(5L);
        assertTrue(engine.attachWindowSurface(w2, "surf2", 1200, 800, 200, 60f) > 0);
        Thread.sleep(5L);

        // Attaching 3rd window on maxVd=2 pool hibernates w1 with a cached JPEG snapshot
        assertTrue(engine.attachWindowSurface(w3, "surf3", 1024, 768, 220, 60f) > 0);
        WindowSession s1 = engine.getWindowSnapshot(w1);
        assertEquals(BridgeProtocol.STATE_HIBERNATED, s1.state);
        assertNotNull(engine.getHibernatedSnapshotBytes(w1));

        String json = engine.toSceneJson();
        assertTrue(json.contains("\"pkg\":\"com.tiktok.lite\""));
        assertTrue(json.contains("\"state\":\"HIBERNATED\""));
        assertTrue(json.contains("\"activeVdCount\":2"));

        // Waking hibernated w1 must transition state back to LIVE so client mounts TextureView
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_WAKE, null));
        assertEquals(BridgeProtocol.STATE_LIVE, engine.getWindowSnapshot(w1).state);

        // Minimizing and restoring w2 via openOrFocusWindow must also transition back to LIVE
        assertTrue(engine.performWindowAction(w2, BridgeProtocol.WIN_ACTION_MINIMIZE, null));
        assertEquals(BridgeProtocol.STATE_MINIMIZED, engine.getWindowSnapshot(w2).state);
        assertEquals(w2, engine.openOrFocusWindow("com.Slack", "", 0, 0, 0, 0));
        assertEquals(BridgeProtocol.STATE_LIVE, engine.getWindowSnapshot(w2).state);

        // Simulate w3's underlying Android task exiting on its own -> reconcile cleans up window w3
        WindowSession s3 = engine.getWindowSnapshot(w3);
        s3.lastActiveAtMs = System.currentTimeMillis() - 5000L;
        runtime.aliveTasks.remove(s3.taskId);
        runtime.topTaskByDisplay.remove(s3.displayId);
        engine.reconcileWithSystemTasks();
        assertNull("Exited task window should be auto-removed during reconciliation", engine.getWindowSnapshot(w3));
    }

    @Test
    public void stageParkingKeepsOriginalTaskSurfaceAndDisplayAcrossSwitches() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "stage-park.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 360);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);
        int wid = engine.openOrFocusWindow("com.example.stage", "", 0, 0, 0, 0);
        int display = engine.attachWindowSurface(wid, new Object(), 800, 600, 240, 60f);
        int task = engine.getWindowSnapshot(wid).taskId;
        int detachBefore = driver.detachSurfaceCount;
        for (int i = 0; i < 4; i++) {
            assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_STAGE_PARK, null));
            WindowSession parked = engine.getWindowSnapshot(wid);
            assertTrue(parked.stageParked);
            assertTrue(parked.isMinimized());
            assertTrue(parked.isLive());
            assertEquals(display, parked.displayId);
            assertEquals(task, parked.taskId);
            assertEquals(0L, parked.minimizedAtMs);
            assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_FOCUS, null));
            assertFalse(engine.getWindowSnapshot(wid).stageParked);
        }
        assertEquals(1, runtime.launchCount);
        assertEquals(detachBefore, driver.detachSurfaceCount);
        assertEquals(0, driver.releaseDisplayCount);
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_STAGE_PARK, null));
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_MINIMIZE, null));
        assertFalse(engine.getWindowSnapshot(wid).stageParked);
        assertEquals(BridgeProtocol.STATE_MINIMIZED, engine.getWindowSnapshot(wid).state);
        assertTrue(driver.detachSurfaceCount > detachBefore);
    }

    @Test
    public void testFullscreenMinimizeKeepsVirtualDisplayAliveAndCloseRemovesTaskBeforeDisplay() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c2.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 360);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("tv.danmaku.bili", "", 0, 0, 0, 0);
        int dispId = engine.attachWindowSurface(w1, new Object(), 788, 1078, 306, 60f);
        assertEquals(1, runtime.launchCount);
        WindowSession floating = engine.getWindowSnapshot(w1);
        IntRect savedFrame = floating.frame;
        int tid = floating.taskId;

        // Enter fullscreen, then click "Return to Desktop" (minimizeAllWindows)
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertEquals(BridgeProtocol.PRES_FULLSCREEN, engine.getWindowSnapshot(w1).presentation);

        engine.minimizeAllWindows();
        WindowSession minWin = engine.getWindowSnapshot(w1);
        assertNotNull("Minimizing from fullscreen must NOT close the window", minWin);
        assertEquals(BridgeProtocol.STATE_MINIMIZED, minWin.state);
        assertEquals(BridgeProtocol.PRES_FLOATING, minWin.presentation);
        assertEquals(savedFrame, minWin.frame);
        assertEquals("VirtualDisplay MUST stay leased on minimize so Android never bounces app to Phone Display 0",
                dispId, minWin.displayId);
        assertEquals(0, driver.releaseDisplayCount);
        assertTrue(driver.detachSurfaceCount >= 1);
        assertTrue(runtime.removedTasks.isEmpty());

        // Restore from Dock: reuses exact VirtualDisplay lease with 0 relaunch
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_FOCUS, null));
        assertEquals(BridgeProtocol.STATE_LIVE, engine.getWindowSnapshot(w1).state);
        int resumedDispId = engine.attachWindowSurface(w1, new Object(), minWin.contentWidth, minWin.contentHeight, minWin.contentDpi, 60f);
        assertEquals(dispId, resumedDispId);
        assertEquals("Resuming minimized window must reuse task without relaunch", 1, runtime.launchCount);
        assertEquals(1, runtime.focusDisplayCount);

        // Close window: task MUST be removed BEFORE VirtualDisplay is released
        driver.events.clear();
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertNull(engine.getWindowSnapshot(w1));
        int rmIdx = driver.events.indexOf("removeTask:" + tid);
        int relIdx = driver.events.indexOf("releaseVd:" + dispId);
        assertTrue("removeTask must be called on close", rmIdx >= 0);
        assertTrue("releaseVd must be called on close", relIdx >= 0);
        assertTrue("removeTask MUST execute before releaseVd to prevent Display 0 bounce", rmIdx < relIdx);
    }

    @Test
    public void testBackAtRootPreventsBlankWindowOnMoveToBackAndFinish() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c3.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 360);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        // 1. Sub-page Back: task remains visible -> window stays LIVE
        int w1 = engine.openOrFocusWindow("com.tencent.mm", "", 0, 0, 0, 0);
        int d1 = engine.attachWindowSurface(w1, new Object(), 720, 1280, 280, 60f);
        engine.reconcileWindowAfterBack(w1);
        assertEquals(BridgeProtocol.STATE_LIVE, engine.getWindowSnapshot(w1).state);

        // 2. Root Back with moveTaskToBack(true): display loses visible task while task still runs in bg -> minimize cleanly
        runtime.visibleTaskByDisplay.remove(d1);
        engine.reconcileWindowAfterBack(w1);
        WindowSession minWs = engine.getWindowSnapshot(w1);
        assertNotNull("Backgrounded task should minimize to Dock instead of showing blank white screen", minWs);
        assertEquals(BridgeProtocol.STATE_MINIMIZED, minWs.state);

        // Reopening from Dock must bring the hidden task back via launchOrMoveFullscreenApp (not skip relaunch!)
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_FOCUS, null));
        int launchesBeforeWake = runtime.launchCount;
        engine.attachWindowSurface(w1, new Object(), 720, 1280, 280, 60f);
        assertEquals("Waking a moveTaskToBack window must re-surface it", launchesBeforeWake + 1, runtime.launchCount);

        // 3. Root Back with finish(): task no longer visible AND no running activities (even if still in recent tasks) -> close cleanly
        int tid1 = engine.getWindowSnapshot(w1).taskId;
        runtime.visibleTaskByDisplay.remove(d1);
        runtime.runningBgTasks.remove(tid1);
        engine.reconcileWindowAfterBack(w1);
        assertNull("Exited app must close window cleanly instead of leaving a blank white window",
                engine.getWindowSnapshot(w1));
    }

    @Test
    public void reloadWindowRefreshesLaunchGracePeriodAndPreservesDisplay() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c4.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 360);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("com.tencent.mm", "", 0, 0, 0, 0);
        int d1 = engine.attachWindowSurface(w1, new Object(), 1236, 1738, 480, 60f);
        WindowSession before = engine.getWindowSnapshot(w1);
        before.lastLaunchAtMs = 1L;
        before.emptyDisplayTicks = 2;

        int launchesBefore = runtime.launchCount;
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_RELOAD_APP, null));

        WindowSession after = engine.getWindowSnapshot(w1);
        assertNotNull("Reloading an app must never prematurely close the window", after);
        assertEquals("Reload must keep the same VirtualDisplay alive", d1, after.displayId);
        assertEquals(0, after.emptyDisplayTicks);
        assertTrue("Reload must refresh lastLaunchAtMs grace window", after.lastLaunchAtMs > 1L);
        assertEquals(launchesBefore + 1, runtime.launchCount);
    }

    @Test
    public void transientFullscreenActivityHandoffDoesNotPrematurelyMinimizeOrCloseWindow() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "c5.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 360);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("com.limelight", "", 0, 0, 0, 0);
        int d1 = engine.attachWindowSurface(w1, new Object(), 1920, 1080, 240, 120f);
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));

        WindowSession ws = engine.getWindowSnapshot(w1);
        long t0 = 100_000L;
        ws.lastLaunchAtMs = t0 - 10_000L;
        ws.lastActiveAtMs = t0 - 500L;

        // Simulate Moonlight / UU远程 launching its fullscreen streaming Activity:
        // top visible task momentarily disappears across three rapid 40ms TaskStackObserver callbacks.
        runtime.visibleTaskByDisplay.remove(d1);
        engine.reconcileWithSystemTasks(t0);
        engine.reconcileWithSystemTasks(t0 + 40L);
        engine.reconcileWithSystemTasks(t0 + 180L);

        WindowSession duringTransition = engine.getWindowSnapshot(w1);
        assertNotNull("Rapid TaskStackObserver callbacks must NOT close streaming window", duringTransition);
        assertEquals("Fullscreen streaming window must remain LIVE during sub-900ms Activity handoff",
                BridgeProtocol.STATE_LIVE, duringTransition.state);
        assertEquals(BridgeProtocol.PRES_FULLSCREEN, duringTransition.presentation);

        // Streaming Activity becomes visible at +320ms -> emptySinceMs & emptyDisplayTicks reset cleanly!
        int streamTid = 999;
        runtime.aliveTasks.add(streamTid);
        runtime.runningBgTasks.add(streamTid);
        runtime.topTaskByDisplay.put(d1, streamTid);
        runtime.visibleTaskByDisplay.put(d1, streamTid);
        engine.reconcileWithSystemTasks(t0 + 320L);
        assertEquals(0, engine.getWindowSnapshot(w1).emptyDisplayTicks);
        assertEquals(0L, engine.getWindowSnapshot(w1).emptySinceMs);
        assertEquals(streamTid, engine.getWindowSnapshot(w1).taskId);

        // Simulate lobby task finishing right after spawning NEW_TASK fullscreen stream on same display:
        // aliveTasks no longer has streamTid (999), while new task 1005 is running on d1 but briefly invisible!
        runtime.aliveTasks.remove(streamTid);
        runtime.runningBgTasks.remove(streamTid);
        int newStreamTid = 1005;
        runtime.aliveTasks.add(newStreamTid);
        runtime.runningBgTasks.add(newStreamTid);
        runtime.topTaskByDisplay.put(d1, newStreamTid);
        runtime.visibleTaskByDisplay.remove(d1);
        ws.lastActiveAtMs = t0 - 3_000L;
        engine.reconcileWithSystemTasks(t0 + 400L);
        assertNotNull("Finishing lobby task while new stream task runs on same display must NOT close window",
                engine.getWindowSnapshot(w1));
        assertEquals(BridgeProtocol.STATE_LIVE, engine.getWindowSnapshot(w1).state);

        runtime.visibleTaskByDisplay.put(d1, newStreamTid);
        engine.reconcileWithSystemTasks(t0 + 520L);
        assertEquals(newStreamTid, engine.getWindowSnapshot(w1).taskId);

        // Detaching last client surface (e.g. exiting DesktopActivity) triggers Display 0 focus restore callback
        int beforeDetachCb = runtime.allSurfacesDetachedCount;
        assertTrue(engine.detachWindowSurface(w1, false));
        assertEquals(beforeDetachCb + 1, runtime.allSurfacesDetachedCount);

        // Re-attach and verify helper-death detachAllClientSurfaces also triggers Display 0 focus restore
        engine.attachWindowSurface(w1, new Object(), 1920, 1080, 240, 120f);
        ws.lastLaunchAtMs = t0 - 10_000L;
        ws.lastActiveAtMs = t0 - 500L;
        engine.detachAllClientSurfaces();
        assertEquals(beforeDetachCb + 2, runtime.allSurfacesDetachedCount);

        // Later, if the app truly moves itself to background for >= EMPTY_DISPLAY_SETTLE_MS, it minimizes cleanly
        runtime.visibleTaskByDisplay.remove(d1);
        engine.reconcileWithSystemTasks(t0 + 5_000L);
        assertEquals(BridgeProtocol.STATE_LIVE, engine.getWindowSnapshot(w1).state);
        engine.reconcileWithSystemTasks(t0 + 5_000L + CompositorEngine.EMPTY_DISPLAY_SETTLE_MS + 50L);
        assertEquals(BridgeProtocol.STATE_MINIMIZED, engine.getWindowSnapshot(w1).state);
    }
}
