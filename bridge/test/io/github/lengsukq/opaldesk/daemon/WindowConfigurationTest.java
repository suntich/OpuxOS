package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.WindowSnapGeometry;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;


import io.github.lengsukq.opaldesk.daemon.CompositorEngineTest.FakeRuntime;
import io.github.lengsukq.opaldesk.daemon.CompositorEngineTest.RecordingDriver;

public class WindowConfigurationTest {

    @Rule
    public TemporaryFolder tmpDir = new TemporaryFolder();

    @Test
    public void testCustomGlobalAndPerAppDpiOverridesAndReapply() throws Exception {
        File confF = new File(tmpDir.getRoot(), "dpi_main.conf");
        File profF = new File(tmpDir.getRoot(), "dpi_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        cfg.setGlobalCustomDpi(260);
        cfg.setAppCustomDpi("com.tencent.mm", 340);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("org.mozilla.firefox", "", 0, 0, 0, 0);
        assertEquals(260, engine.getWindowSnapshot(w1).contentDpi);

        int w2 = engine.openOrFocusWindow("com.tencent.mm", "", 0, 0, 0, 0);
        assertEquals(340, engine.getWindowSnapshot(w2).contentDpi);

        engine.attachWindowSurface(w2, new Object(), 0, 0, 0, 60f);
        assertEquals(340, engine.getWindowSnapshot(w2).contentDpi);
        cfg.setAppCustomDpi("com.tencent.mm", 300);
        engine.reapplyAppDpi("com.tencent.mm");
        assertEquals(300, engine.getWindowSnapshot(w2).contentDpi);
        assertTrue(driver.resizeCount >= 1);

        DaemonConfig reloaded = new DaemonConfig(confF);
        reloaded.loadAll();
        assertEquals(260, reloaded.getGlobalCustomDpi());
        assertEquals(300, reloaded.getAppCustomDpi("com.tencent.mm"));
        assertEquals(260, reloaded.resolveEffectiveCustomDpi("org.mozilla.firefox"));
        assertEquals(300, reloaded.resolveEffectiveCustomDpi("com.tencent.mm"));
    }

    @Test
    public void fixedDpiSurvivesResizeAndAppliesOnlyToMatchingPackageIncludingClones() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "fixed-dpi.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 240);
        cfg.updateDisplayPrefs(cfg.getTargetFps(), 100, DisplayGeometryUtil.WINDOW_SUPERSAMPLE_NATIVE_1X);
        cfg.setGlobalCustomDpi(240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        String pkg = "test.notes";
        int primary = engine.openOrFocusWindow(pkg, "", 0, 100, 100, 700, 1000);
        int clone = engine.openOrFocusWindow(pkg, "", 999, 800, 100, 1500, 900);
        int sibling = engine.openOrFocusWindow("test.other", "", 0, 0, 0, 0);
        assertTrue(primary > 0 && clone > 0 && primary != clone);
        int display = engine.attachWindowSurface(primary, new Object(), 0, 0, 0, 60f);
        WindowSession before = engine.getWindowSnapshot(primary);
        int launches = runtime.launchCount;

        cfg.setAppCustomDpi(pkg, 275);
        engine.reapplyAppDpi(pkg);
        assertEquals(275, engine.getWindowSnapshot(primary).contentDpi);
        assertEquals(275, engine.getWindowSnapshot(clone).contentDpi);
        assertEquals(240, engine.getWindowSnapshot(sibling).contentDpi);
        assertEquals(before.frame.width(), engine.getWindowSnapshot(primary).frame.width());
        assertEquals(before.frame.height(), engine.getWindowSnapshot(primary).frame.height());
        int resizes = driver.resizeCount;
        engine.reapplyAppDpi(pkg);
        assertEquals(resizes, driver.resizeCount);
        assertTrue(engine.performWindowAction(primary, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null));
        assertEquals(275, engine.getWindowSnapshot(primary).contentDpi);
        assertEquals(display, engine.getWindowSnapshot(primary).displayId);
        assertEquals(before.taskId, engine.getWindowSnapshot(primary).taskId);
        assertEquals(launches, runtime.launchCount);

        cfg.setAppCustomDpi(pkg, 0);
        engine.reapplyAppDpi(pkg);
        assertEquals(240, engine.getWindowSnapshot(primary).contentDpi);
        assertEquals(240, engine.getWindowSnapshot(clone).contentDpi);
    }

    @Test
    public void testPerAppLastClosedWindowBoundsPersistenceAndRestore() throws Exception {
        File confF = new File(tmpDir.getRoot(), "bounds_main.conf");
        File profF = new File(tmpDir.getRoot(), "bounds_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2000, 1000, 240);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("com.example.notes", "", 0, 0, 0, 0);
        assertTrue(engine.updateWindowFrame(w1, 200, 120, 1000, 720, BridgeProtocol.PRES_FLOATING));
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertNull(engine.getWindowSnapshot(w1));

        DaemonConfig reloaded = new DaemonConfig(confF);
        reloaded.loadAll();
        CompositorEngine engine2 = new CompositorEngine(reloaded, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int w2 = engine2.openOrFocusWindow("com.example.notes", "", 0, 0, 0, 0);
        IntRect restored = engine2.getWindowSnapshot(w2).frame;
        assertEquals(200, restored.left);
        assertEquals(120, restored.top);
        assertEquals(800, restored.width());
        assertEquals(600, restored.height());
    }

    @Test
    public void testOpenOrFocusWindowSwitchesSettingsSubActivityInPlace() throws Exception {
        File confF = new File(tmpDir.getRoot(), "settings_main.conf");
        File profF = new File(tmpDir.getRoot(), "settings_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);

        List<String> events = new ArrayList<>();
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        String wifiCls = "com.android.settings.Settings$WifiSettingsActivity";
        String btCls = "com.android.settings.Settings$BluetoothSettingsActivity";
        int w1 = engine.openOrFocusWindow("com.android.settings", wifiCls, 0, 0, 0, 0);
        int dispId = engine.attachWindowSurface(w1, new Object(), 900, 700, 240, 60f);
        assertTrue(dispId > 0);
        assertEquals(wifiCls, engine.getWindowSnapshot(w1).activityClass);

        // Switching an already-live Settings window to Bluetooth should dispatch explicit activity launch on same display.
        int w2 = engine.openOrFocusWindow("com.android.settings", btCls, 0, 0, 0, 0);
        assertEquals(w1, w2);
        assertEquals(btCls, engine.getWindowSnapshot(w1).activityClass);
        assertTrue(events.contains("explicit:" + btCls + "@d" + dispId));

        // Minimize, then open Wi-Fi again: re-attaching surface must launch the updated Wi-Fi activity.
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_MINIMIZE, null));
        int w3 = engine.openOrFocusWindow("com.android.settings", wifiCls, 0, 0, 0, 0);
        assertEquals(w1, w3);
        int dispId2 = engine.attachWindowSurface(w1, new Object(), 900, 700, 240, 60f);
        assertEquals(dispId, dispId2);
        assertTrue(events.contains("explicit:" + wifiCls + "@d" + dispId));
    }

    @Test
    public void testCloseRemovesAllTasksOnDisplayBeforeReleaseAndSkipsForceStopForSettings() throws Exception {
        // Guard against AOSP constant mismatch (1 = REMOVE_CONTENT_MODE_MOVE_TO_PRIMARY, 2 = DESTROY)
        assertEquals(2, BridgeProtocol.REMOVE_CONTENT_MODE_DESTROY);

        File confF = new File(tmpDir.getRoot(), "close_all_tasks_main.conf");
        File profF = new File(tmpDir.getRoot(), "close_all_tasks_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        // 1. Settings window with TWO tasks hosted on the same VirtualDisplay (e.g. SubSettings + WifiSettings)
        int wSettings = engine.openOrFocusWindow(
                "com.android.settings",
                "com.android.settings.Settings$WifiSettingsActivity",
                0, 0, 0, 0);
        int dSettings = engine.attachWindowSurface(wSettings, new Object(), 900, 700, 240, 60f);
        int primaryTid = engine.getWindowSnapshot(wSettings).taskId;
        int secondaryTid = 8966;
        runtime.aliveTasks.add(secondaryTid);
        runtime.allTasksByDisplay.put(dSettings, java.util.Arrays.asList(primaryTid, secondaryTid));

        driver.events.clear();
        assertTrue(engine.performWindowAction(wSettings, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertNull(engine.getWindowSnapshot(wSettings));

        int rmPrimary = driver.events.indexOf("removeTask:" + primaryTid);
        int rmSecondary = driver.events.indexOf("removeTask:" + secondaryTid);
        int relSettings = driver.events.indexOf("releaseVd:" + dSettings);
        assertTrue("Primary task must be removed before VirtualDisplay release", rmPrimary >= 0 && rmPrimary < relSettings);
        assertTrue("Secondary task on same VirtualDisplay must ALSO be removed before release",
                rmSecondary >= 0 && rmSecondary < relSettings);
        assertFalse("Closing com.android.settings must NOT call am force-stop",
                runtime.forceStoppedPackages.contains("com.android.settings"));

        // 2. Normal third-party media app MUST still be force-stopped on explicit close
        int wMedia = engine.openOrFocusWindow("tv.danmaku.bili", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wMedia, new Object(), 1200, 800, 240, 60f);
        assertTrue(engine.performWindowAction(wMedia, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertTrue("Closing third-party media app should still force-stop background playback",
                runtime.forceStoppedPackages.contains("tv.danmaku.bili"));
    }

    @Test
    public void testDefaultPortraitWindowCanRotateToLandscapeAndBack() {
        File confF = new File(tmpDir.getRoot(), "orient_main.conf");
        File profF = new File(tmpDir.getRoot(), "orient_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int wid = engine.openOrFocusWindow("com.ss.android.ugc.aweme", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);

        WindowSession before = engine.getWindowSnapshot(wid);
        assertTrue("New desktop window starts portrait", before.contentHeight > before.contentWidth);

        // Manual orientation switching remains available.
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_ORIENTATION, null));
        WindowSession landscape = engine.getWindowSnapshot(wid);
        assertEquals(BridgeProtocol.PRES_FLOATING, landscape.presentation);
        assertTrue("First toggle rotates to landscape", landscape.contentWidth > landscape.contentHeight);

        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_ORIENTATION, null));
        WindowSession portrait = engine.getWindowSnapshot(wid);
        assertTrue("Second toggle restores portrait orientation", portrait.contentHeight > portrait.contentWidth);
    }

    @Test
    public void testAppOrientationRequestsAreTransientAndRespectManualOverride() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "app-orientation.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        RecordingDriver driver = new RecordingDriver();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), new FakeRuntime(), null);
        int wid = engine.openOrFocusWindow("com.example.video", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(wid);
        IntRect original = ws.frame;
        int task = ws.taskId, display = ws.displayId;
        assertTrue(ws.contentHeight > ws.contentWidth);
        assertFalse(engine.onAppOrientationRequested(task, display + 1, "com.example.video/.Player", 0, true));
        assertFalse(engine.onAppOrientationRequested(task, display, "com.android.permissioncontroller/.Dialog", 0, true));
        assertTrue(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 6, true));
        assertTrue(ws.contentWidth > ws.contentHeight);
        assertNotNull(ws.preAutoOrientationFrame);
        int count = driver.resizeCount;
        assertFalse(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 6, true));
        assertFalse(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 1, false));
        assertEquals(count, driver.resizeCount);
        assertTrue(engine.onAppOrientationRequested(task, display, "com.example.video/.Home", -1, false));
        assertEquals(original.left, ws.frame.left);
        assertEquals(original.top, ws.frame.top);
        assertEquals(original.width(), ws.frame.width());
        assertEquals(original.height(), ws.frame.height());
        assertNull(ws.preAutoOrientationFrame);
        assertTrue(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 0, true));
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_ORIENTATION, null));
        assertTrue(ws.manualOrientationOverride);
        assertFalse(engine.onAppOrientationRequested(task, display, "com.example.video/.Player", 8, true));
        assertTrue(ws.contentHeight > ws.contentWidth);
    }

    @Test
    public void testAutomaticRotationDoesNotOverwriteRememberedBoundsAndCanBeDisabled() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "app-orientation-memory.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int wid = engine.openOrFocusWindow("com.example.game", "", 0, 0, 0, 0);
        engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(wid);
        IntRect original = ws.frame;
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, "com.example.game/.Game", 0, false));
        cfg.updateDisplayPrefs(-1, -1, -1, -1, 0);
        engine.restoreAutomaticOrientationWindows();
        assertNull(ws.preAutoOrientationFrame);
        assertTrue(ws.contentHeight > ws.contentWidth);
        assertFalse(engine.onAppOrientationRequested(ws.taskId, ws.displayId, "com.example.game/.Game", 0, true));
        cfg.updateDisplayPrefs(-1, -1, -1, -1, 1);
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, "com.example.game/.Game", 0, true));
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_CLOSE, null));
        int reopened = engine.openOrFocusWindow("com.example.game", "", 0, 0, 0, 0);
        WindowSession remembered = engine.getWindowSnapshot(reopened);
        assertEquals(original.width(), remembered.frame.width());
        assertEquals(original.height(), remembered.frame.height());
        assertTrue(remembered.contentHeight > remembered.contentWidth);
    }

    @Test
    public void testRememberedWindowBoundsSurviveEmptySlotSyncAndDaemonRestart() {
        File conf = new File(tmpDir.getRoot(), "memory.conf");
        DaemonConfig cfg = new DaemonConfig(conf);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int wid = engine.openOrFocusWindow("com.example.memory", "", 280, 160, 900, 860);
        WindowSession first = engine.getWindowSnapshot(wid);
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_CLOSE, null));
        cfg.mergeWindowBounds(java.util.Collections.emptyMap());
        cfg.updateDisplayPrefs(-1, -1, -1, WindowSnapGeometry.PRESET_DESKTOP);
        DaemonConfig reloaded = new DaemonConfig(conf);
        reloaded.loadAll();
        assertEquals(WindowSnapGeometry.PRESET_DESKTOP, reloaded.getDefaultWindowPreset());
        CompositorEngine restored = new CompositorEngine(reloaded,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int reopenedId = restored.openOrFocusWindow("com.example.memory", "", 0, 0, 0, 0);
        WindowSession reopened = restored.getWindowSnapshot(reopenedId);
        assertEquals(first.frame.left, reopened.frame.left);
        assertEquals(first.frame.top, reopened.frame.top);
        assertEquals(first.frame.width(), reopened.frame.width());
        assertEquals(first.frame.height(), reopened.frame.height());
        int freshId = restored.openOrFocusWindow("com.example.newapp", "", 0, 0, 0, 0);
        WindowSession fresh = restored.getWindowSnapshot(freshId);
        assertTrue(fresh.contentWidth > fresh.contentHeight);
    }

    @Test
    public void userAdjustedWindowRetainsItsSizeAfterReopenAndAppOrientationRequest() {
        File conf = new File(tmpDir.getRoot(), "user-layout-memory.conf");
        DaemonConfig cfg = new DaemonConfig(conf);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        String pkg = "com.example.map";
        int wid = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        assertTrue(engine.updateWindowFrame(wid, 100, 120, 1100, 720, BridgeProtocol.PRES_FLOATING));
        IntRect expected = engine.getWindowSnapshot(wid).frame;
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_CLOSE, null));
        DaemonConfig loaded = new DaemonConfig(conf);
        loaded.loadAll();
        assertTrue(loaded.getSavedWindowBounds(pkg).userAdjusted);
        CompositorEngine reopened = new CompositorEngine(loaded,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        int next = reopened.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        reopened.attachWindowSurface(next, new Object(), 0, 0, 0, 60f);
        reopened.reconcileWithSystemTasks();
        WindowSession ws = reopened.getWindowSnapshot(next);
        assertEquals(expected.width(), ws.frame.width());
        assertEquals(expected.height(), ws.frame.height());
        assertFalse(reopened.onAppOrientationRequested(ws.taskId, ws.displayId, pkg + "/.Map", 1, true));
        assertEquals(expected.width(), ws.frame.width());
        assertEquals(expected.height(), ws.frame.height());
    }

    @Test
    public void untouchedWindowStillFollowsAppAfterReopen() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "untouched-memory.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        String pkg = "com.example.video";
        int id = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        assertTrue(engine.performWindowAction(id, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertFalse(cfg.getSavedWindowBounds(pkg).userAdjusted);
        int reopened = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        engine.attachWindowSurface(reopened, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(reopened);
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, pkg + "/.Video", 0, true));
        assertTrue(ws.contentWidth > ws.contentHeight);
    }

    @Test
    public void explicitTaskLayoutSupersedesTransientAppOrientation() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "restored-layout.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1080, 240);
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(new RecordingDriver(), 4, false), new FakeRuntime(), null);
        String pkg = "com.example.map";
        int id = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        engine.attachWindowSurface(id, new Object(), 0, 0, 0, 60f);
        engine.reconcileWithSystemTasks();
        WindowSession ws = engine.getWindowSnapshot(id);
        assertTrue(engine.onAppOrientationRequested(ws.taskId, ws.displayId, pkg + "/.Home", 0, true));
        assertNotNull(ws.preAutoOrientationFrame);
        assertTrue(engine.updateWindowFrame(id, 100, 120, 1100, 720, BridgeProtocol.PRES_FLOATING));
        assertNull(ws.preAutoOrientationFrame);
        IntRect restored = ws.frame;
        assertFalse(engine.onAppOrientationRequested(ws.taskId, ws.displayId, pkg + "/.Map", 1, true));
        assertEquals(restored.width(), ws.frame.width());
        assertEquals(restored.height(), ws.frame.height());
    }

    @Test
    public void testUpdateWindowFrameDoesNotChurnZOrderWhenAlreadyTopFocused() {
        File confF = new File(tmpDir.getRoot(), "zorder_main.conf");
        File profF = new File(tmpDir.getRoot(), "zorder_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1440, 3200, 560);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("com.example.one", "", 0, 0, 0, 0);
        int w2 = engine.openOrFocusWindow("com.example.two", "", 0, 0, 0, 0);
        WindowSession s1Before = engine.getWindowSnapshot(w1);
        WindowSession s2Before = engine.getWindowSnapshot(w2);
        assertTrue("Second opened window must start above first", s2Before.zOrder > s1Before.zOrder);

        // Moving or resizing the already-top focused window keeps its zOrder unchanged
        assertTrue(engine.updateWindowFrame(w2, 100, 200, 1000, 1400, BridgeProtocol.PRES_FLOATING));
        WindowSession s2AfterMove = engine.getWindowSnapshot(w2);
        assertEquals("Top window zOrder must not churn on drag/resize release", s2Before.zOrder, s2AfterMove.zOrder);
        assertTrue(s2AfterMove.focused);

        // Moving or focusing the lower window promotes it strictly above w2
        assertTrue(engine.updateWindowFrame(w1, 120, 240, 1020, 1440, BridgeProtocol.PRES_FLOATING));
        WindowSession s1AfterFocus = engine.getWindowSnapshot(w1);
        assertTrue("Lower window must rise strictly above previous top window", s1AfterFocus.zOrder > s2AfterMove.zOrder);
        assertTrue(s1AfterFocus.focused);
        assertFalse(engine.getWindowSnapshot(w2).focused);
    }

    @Test
    public void testSnapFocusedWindowQuickSplitTwoAndSwitchNextWindow() {
        File confF = new File(tmpDir.getRoot(), "snap_main.conf");
        File profF = new File(tmpDir.getRoot(), "snap_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        // Empty workspace returns false
        assertFalse(engine.snapFocusedWindow(true));
        assertFalse(engine.applyQuickSplitTwo());
        assertFalse(engine.switchNextWindow());

        // Single window: snap right, snap left, and quick split -> snaps left
        int w1 = engine.openOrFocusWindow("com.example.alpha", "", 0, 0, 0, 0);
        engine.attachWindowSurface(w1, new Object(), 1000, 700, 240, 60f);

        DisplayGeometryUtil.IntRect expectedLeft =
                WindowSnapGeometry.computeSnapFrame(BridgeProtocol.PRES_SNAP_LEFT, 1920, 1200, 240);
        DisplayGeometryUtil.IntRect expectedRight =
                WindowSnapGeometry.computeSnapFrame(BridgeProtocol.PRES_SNAP_RIGHT, 1920, 1200, 240);

        assertTrue(engine.snapFocusedWindow(false));
        WindowSession s1Right = engine.getWindowSnapshot(w1);
        assertEquals(BridgeProtocol.PRES_SNAP_RIGHT, s1Right.presentation);
        assertEquals(expectedRight.left, s1Right.frame.left);
        assertEquals(expectedRight.right, s1Right.frame.right);

        assertTrue(engine.snapFocusedWindow(true));
        WindowSession s1Left = engine.getWindowSnapshot(w1);
        assertEquals(BridgeProtocol.PRES_SNAP_LEFT, s1Left.presentation);
        assertEquals(expectedLeft.left, s1Left.frame.left);
        assertEquals(expectedLeft.right, s1Left.frame.right);

        // Single window applyQuickSplitTwo snaps to left half
        assertTrue(engine.snapFocusedWindow(false));
        assertTrue(engine.applyQuickSplitTwo());
        assertEquals(BridgeProtocol.PRES_SNAP_LEFT, engine.getWindowSnapshot(w1).presentation);

        // Two windows applyQuickSplitTwo places focused window left and second window right
        int w2 = engine.openOrFocusWindow("com.example.beta", "", 0, 0, 0, 0);
        engine.attachWindowSurface(w2, new Object(), 1000, 700, 240, 60f);
        assertTrue(engine.applyQuickSplitTwo());
        WindowSession s2Split = engine.getWindowSnapshot(w2);
        WindowSession s1Split = engine.getWindowSnapshot(w1);
        assertEquals(BridgeProtocol.PRES_SNAP_LEFT, s2Split.presentation);
        assertEquals(expectedLeft.left, s2Split.frame.left);
        assertEquals(BridgeProtocol.PRES_SNAP_RIGHT, s1Split.presentation);
        assertEquals(expectedRight.right, s1Split.frame.right);
        assertTrue(s2Split.focused);

        // switchNextWindow cycles focus cleanly between w2 -> w1 -> w2
        assertTrue(engine.switchNextWindow());
        assertTrue(engine.getWindowSnapshot(w1).focused);
        assertFalse(engine.getWindowSnapshot(w2).focused);
        assertTrue(engine.switchNextWindow());
        assertTrue(engine.getWindowSnapshot(w2).focused);
    }

    @Test
    public void nativeLocalApplicationDensityIgnoresDesktopChromeScale() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "local_density.conf"));
        cfg.updateRuntimeConfig(-1, 4, 1080, 2400, 315, 0, 0, 0, 0, 420, true);
        cfg.updateDisplayPrefs(0, 100, DisplayGeometryUtil.WINDOW_SUPERSAMPLE_NATIVE_1X);
        RecordingDriver driver = new RecordingDriver();
        CompositorEngine engine = new CompositorEngine(cfg,
                new VirtualDisplayPool(driver, 4, false), new FakeRuntime(driver.events), null);
        int w = engine.openOrFocusWindow("com.android.settings", "", 100, 100, 700, 1000);
        engine.attachWindowSurface(w, new Object(), 0, 0, 0, 60f);
        assertEquals(420, engine.getWindowSnapshot(w).contentDpi);
        cfg.updateRuntimeConfig(-1, -1, 1080, 2400, 500, 0, 0, 0, 0, 420, true);
        engine.reapplyWindowDpiScale();
        assertEquals(420, engine.getWindowSnapshot(w).contentDpi);
        assertTrue(engine.performWindowAction(w, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertEquals(420, engine.getWindowSnapshot(w).contentDpi);
        cfg.updateDisplayPrefs(0, 125, DisplayGeometryUtil.WINDOW_SUPERSAMPLE_NATIVE_1X);
        engine.reapplyWindowDpiScale();
        assertEquals(525, engine.getWindowSnapshot(w).contentDpi);
    }

    @Test
    public void responsiveLayoutResizesAndScalesWithoutForceStop() throws Exception {
        File confF = new File(tmpDir.getRoot(), "responsive_main.conf");
        File profF = new File(tmpDir.getRoot(), "responsive_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 240);
        cfg.updateDisplayPrefs(cfg.getTargetFps(), 100, DisplayGeometryUtil.WINDOW_SUPERSAMPLE_NATIVE_1X);
        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("com.tencent.mm", "",
                100, 100, 700, 1000);
        int d1 = engine.attachWindowSurface(w1, new Object(), 0, 0, 0, 60f);
        WindowSession before = engine.getWindowSnapshot(w1);
        int originalFrameWidth = before.frame.width();
        int originalFrameHeight = before.frame.height();
        int oldTid = before.taskId;
        int launchesBefore = runtime.launchCount;
        assertEquals(240, before.contentDpi);
        assertEquals(w1, engine.openOrFocusWindow("com.tencent.mm", "",
                100, 100, 700, 1000));
        // A removed profile command must not select a different layout or change window geometry.
        assertFalse(engine.performWindowAction(w1, 9, null)); // retired profile action
        WindowSession afterLegacy = engine.getWindowSnapshot(w1);
        assertEquals(originalFrameWidth, afterLegacy.frame.width());
        assertEquals(originalFrameHeight, afterLegacy.frame.height());

        cfg.setAppCustomDpi("com.tencent.mm",
                io.github.lengsukq.opaldesk.input.DisplayTuningBounds.encodeAppScalePercent(125));
        engine.reapplyAppDpi("com.tencent.mm");
        WindowSession scaled = engine.getWindowSnapshot(w1);
        assertEquals(300, scaled.contentDpi);
        assertEquals(originalFrameWidth, scaled.frame.width());
        assertEquals(originalFrameHeight, scaled.frame.height());
        assertEquals(d1, scaled.displayId);
        assertEquals(oldTid, scaled.taskId);
        assertEquals(launchesBefore, runtime.launchCount);
        assertFalse(runtime.removedTasks.contains(oldTid));
        assertFalse(runtime.forceStoppedPackages.contains("com.tencent.mm"));

        int scaledContentWidth = scaled.contentWidth;
        assertTrue(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null));
        WindowSession maximized = engine.getWindowSnapshot(w1);
        assertEquals(300, maximized.contentDpi);
        assertTrue(maximized.contentWidth > scaledContentWidth);
        assertEquals(d1, maximized.displayId);
        DaemonConfig reloaded = new DaemonConfig(confF);
        reloaded.loadAll();
        assertEquals(125, reloaded.resolveEffectiveWindowScalePct("com.tencent.mm"));
        assertEquals(0, reloaded.resolveEffectiveCustomDpi("com.tencent.mm"));

        int settings = engine.openOrFocusWindow("com.android.settings", "", 0, 0, 0, 0);
        engine.attachWindowSurface(settings, new Object(), 0, 0, 0, 60f);
        cfg.setAppCustomDpi("com.android.settings",
                io.github.lengsukq.opaldesk.input.DisplayTuningBounds.encodeAppScalePercent(90));
        engine.reapplyAppDpi("com.android.settings");
        assertFalse(runtime.forceStoppedPackages.contains("com.android.settings"));
    }

    @Test
    public void repeatedOrientationChangesDuringOffSurfaceResizeTransientNeverAutoMinimize() throws Exception {
        File confF = new File(tmpDir.getRoot(), "profile_switch_grace_main.conf");
        File profF = new File(tmpDir.getRoot(), "profile_switch_grace_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);

        RecordingDriver driver = new RecordingDriver();
        VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
        FakeRuntime runtime = new FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int wSettings = engine.openOrFocusWindow("com.android.settings", "", 0, 0, 0, 0);
        int dSettings = engine.attachWindowSurface(wSettings, new Object(), 618, 1274, 240, 60f);
        WindowSession ws = engine.getWindowSnapshot(wSettings);
        int tid = ws.taskId;

        // Simulate window already past initial launch grace period
        long now = System.currentTimeMillis();
        ws.lastLaunchAtMs = now - 10_000L;
        ws.lastActiveAtMs = now - 5_000L;

        // Simulate consecutive orientation changes where TaskStackObserver fires reconcile while
        // off-surface resize momentarily drops the visible task (runningBg remains true).
        for (int i = 0; i < 4; i++) {
            assertTrue(engine.performWindowAction(wSettings, BridgeProtocol.WIN_ACTION_TOGGLE_ORIENTATION, null));
            long resizeTs = engine.getWindowSnapshot(wSettings).lastResizeAtMs;
            assertTrue("Orientation change must record lastResizeAtMs", resizeTs > 0L);
            assertEquals(0, engine.getWindowSnapshot(wSettings).emptyDisplayTicks);
            assertEquals(0L, engine.getWindowSnapshot(wSettings).emptySinceMs);

            runtime.visibleTaskByDisplay.remove(dSettings);
            runtime.runningBgTasks.add(tid);
            engine.reconcileWithSystemTasks(resizeTs + 100L);
            engine.reconcileWithSystemTasks(resizeTs + CompositorEngine.EMPTY_DISPLAY_SETTLE_MS + 100L);

            WindowSession after = engine.getWindowSnapshot(wSettings);
            assertNotNull("Repeated orientation change must never close window", after);
            assertEquals("Repeated orientation change must never auto-minimize during resize grace window",
                    BridgeProtocol.STATE_LIVE, after.state);
            assertEquals(0, after.emptyDisplayTicks);
        }

        // Once well past resize grace period, a genuine background move still minimizes after settle
        long afterGrace = engine.getWindowSnapshot(wSettings).lastResizeAtMs + CompositorEngine.RESIZE_RECONCILE_GRACE_MS + 500L;
        engine.reconcileWithSystemTasks(afterGrace);
        engine.reconcileWithSystemTasks(afterGrace + CompositorEngine.EMPTY_DISPLAY_SETTLE_MS + 50L);
        assertEquals(BridgeProtocol.STATE_MINIMIZED, engine.getWindowSnapshot(wSettings).state);
    }

    @Test
    public void slowVirtualDisplayResizeDoesNotBlockSceneQueriesOrPoolReads() throws Exception {
        java.util.concurrent.CountDownLatch resizeEntered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowResizeFinish = new java.util.concurrent.CountDownLatch(1);
        RecordingDriver blockingDriver = new RecordingDriver() {
            @Override
            public void resizeVirtualDisplay(Object handle, int width, int height, int dpi) {
                super.resizeVirtualDisplay(handle, width, height, dpi);
                resizeEntered.countDown();
                try {
                    allowResizeFinish.await(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        FakeRuntime runtime = new FakeRuntime();
        File confF = new File(tmpDir.getRoot(), "resize_nonblock_main.conf");
        File profF = new File(tmpDir.getRoot(), "resize_nonblock_prof.conf");
        DaemonConfig cfg = new DaemonConfig(confF);
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        VirtualDisplayPool pool = new VirtualDisplayPool(blockingDriver, 4, false);
        CompositorEngine engine = new CompositorEngine(cfg, pool, runtime, null);

        int w1 = engine.openOrFocusWindow("com.tencent.mm", "", 0, 0, 0, 0);
        assertTrue(engine.attachWindowSurface(w1, new Object(), 1000, 700, 240, 60f) > 0);

        java.util.concurrent.atomic.AtomicBoolean resizeResult = new java.util.concurrent.atomic.AtomicBoolean(false);
        Thread resizer = new Thread(() -> {
            resizeResult.set(engine.performWindowAction(w1, BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE, null));
        }, "TestSlowResizer");
        resizer.start();

        assertTrue("Resize thread must enter driver.resizeVirtualDisplay",
                resizeEntered.await(3, java.util.concurrent.TimeUnit.SECONDS));

        // While driver.resizeVirtualDisplay is blocked mid-flight, another thread MUST be able to
        // read scene JSON, window snapshots, and active display count immediately without blocking!
        java.util.concurrent.CountDownLatch readerDone = new java.util.concurrent.CountDownLatch(1);
        Thread reader = new Thread(() -> {
            String json = engine.toSceneJson();
            WindowSession snap = engine.getWindowSnapshot(w1);
            int activeCount = engine.getActiveDisplayCount();
            if (json != null && !json.isEmpty() && snap != null && activeCount == 1) {
                readerDone.countDown();
            }
        }, "TestSceneReader");
        reader.start();

        try {
            assertTrue("Scene queries & pool reads MUST NOT block while VirtualDisplay resize is in flight",
                    readerDone.await(2, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            allowResizeFinish.countDown();
        }
        resizer.join(3000L);
        assertTrue(resizeResult.get());
    }
    @Test
    public void independentWindowsUseDistinctDisplaysAndClosingOneKeepsTheOther() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "multi.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        RecordingDriver driver = new RecordingDriver();
        FakeRuntime runtime = new FakeRuntime();
        runtime.independentSupported = true;
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
        String pkg = "com.example.multi";
        int first = engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0);
        int d1 = engine.attachWindowSurface(first, new Object(), 800,600,240,60);
        int t1 = runtime.topTaskByDisplay.get(d1);
        int second = engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0,true);
        int d2 = engine.attachWindowSurface(second, new Object(), 800,600,240,60);
        int t2 = runtime.topTaskByDisplay.get(d2);
        assertTrue(first != second);
        assertTrue(d1 != d2);
        assertTrue(t1 != t2);
        assertTrue(runtime.independentLaunchCount > 0);
        engine.performWindowAction(second, BridgeProtocol.WIN_ACTION_RELOAD_APP, null);
        assertTrue(runtime.aliveTasks.contains(t1));
        assertTrue(runtime.forceStoppedPackages.isEmpty());
        engine.performWindowAction(second, BridgeProtocol.WIN_ACTION_CLOSE, null);
        assertTrue(runtime.aliveTasks.contains(t1));
        assertFalse(runtime.removedTasks.contains(t1));
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }

    @Test
    public void incompatibleIndependentLaunchDoesNotReuseOrCloseOriginal() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "deny.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        FakeRuntime runtime = new FakeRuntime();
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        String pkg = "com.example.single";
        int original = engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0);
        assertEquals(CompositorEngine.LAUNCH_REJECTED, engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0,true));
        assertEquals(original,engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0));
        assertTrue(runtime.removedTasks.isEmpty());
    }

    @Test
    public void independentReloadFailureDoesNotReportSuccessOrStopSibling() throws Exception {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "reload-fail.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        FakeRuntime runtime = new FakeRuntime();
        runtime.independentSupported = true;
        CompositorEngine engine = new CompositorEngine(cfg, new VirtualDisplayPool(new RecordingDriver(), 4, false), runtime, null);
        String pkg = "com.example.multi";
        int first = engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0);
        int d1 = engine.attachWindowSurface(first, new Object(), 800,600,240,60);
        int t1 = runtime.topTaskByDisplay.get(d1);
        int second = engine.openOrFocusWindow(pkg, "", 0, 0,0,0,0,true);
        engine.attachWindowSurface(second, new Object(), 800,600,240,60);
        runtime.forcedLaunchResult = CompositorEngine.LAUNCH_REJECTED;
        assertFalse(engine.performWindowAction(second, BridgeProtocol.WIN_ACTION_RELOAD_APP, null));
        assertTrue(runtime.aliveTasks.contains(t1));
        assertFalse(runtime.removedTasks.contains(t1));
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }
}
