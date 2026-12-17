package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public class ExpandedWindowOrientationTest {
    private static final String APP = "com.example.video";
    private static final String PLAYER = APP + "/.Player";
    private static final int PORTRAIT = 1;
    private static final int SENSOR_LANDSCAPE = 6;
    private static final IntRect CAST = new IntRect(0, 0, 2560, 1304);
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private final CompositorEngineTest.RecordingDriver driver = new CompositorEngineTest.RecordingDriver();
    private final CompositorEngineTest.FakeRuntime runtime = new CompositorEngineTest.FakeRuntime();
    private DaemonConfig config;
    private CompositorEngine engine;
    private WindowSession player;
    private IntRect original;

    private void start(boolean cast, boolean local) throws Exception {
        config = new DaemonConfig(tmp.newFile());
        config.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1304, 240, 64, 28, 0, 0, 240, local);
        if (cast) assertTrue(config.beginProjectionCanvas(123, CAST.width(), CAST.height(), 240));
        config.updateDisplayPrefs(-1, -1, DisplayGeometryUtil.WINDOW_SUPERSAMPLE_NATIVE_1X);
        config.setAppCustomDpi(APP, 210);
        engine = new CompositorEngine(config, new VirtualDisplayPool(driver, 4, false), runtime, null);
        int id = engine.openOrFocusWindow(APP, "", 0, 0, 0, 0);
        assertTrue(engine.updateWindowFrame(id, 200, 100, 800, 1100, BridgeProtocol.PRES_FLOATING));
        assertTrue(engine.attachWindowSurface(id, new Object(), 0, 0, 0, 60f) > 0);
        engine.reconcileWithSystemTasks();
        player = engine.getWindowSnapshot(id);
        original = player.frame;
    }

    private void action(int command) {
        assertTrue(engine.performWindowAction(player.windowId, command, null));
    }

    private void playAndReturn(IntRect expected) {
        int resizes = driver.resizeCount;
        int launches = runtime.launchCount;
        int task = player.taskId, display = player.displayId;
        assertTrue(engine.onAppOrientationRequested(task, display, PLAYER, SENSOR_LANDSCAPE, true));
        assertEquals(expected, player.frame);
        assertTrue(engine.onAppOrientationRequested(task, display, PLAYER, PORTRAIT, true));
        assertEquals(expected, player.frame);
        assertTrue(engine.onAppOrientationRequested(task, display, APP + "/.Home", PORTRAIT, false));
        engine.refitAppOrientationWindows();
        assertEquals(expected, player.frame);
        assertEquals(resizes, driver.resizeCount);
        assertEquals(launches, runtime.launchCount);
        assertEquals(task, player.taskId);
        assertEquals(display, player.displayId);
        assertEquals(210, player.contentDpi);
        assertTrue(player.focused);
    }

    @Test public void castMaximizeVideoReturnAndRemoteExitDoNotShrinkOrRestart() throws Exception {
        start(true, false);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE);
        IntRect work = player.frame;
        playAndReturn(work);
        assertEquals(BridgeProtocol.PRES_MAXIMIZED, player.presentation);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN);
        playAndReturn(CAST);
        assertEquals(CAST.width(), player.contentWidth);
        assertEquals(CAST.height(), player.contentHeight);
        assertTrue(engine.exitFullscreenIfActive());
        assertFalse(engine.exitFullscreenIfActive());
        assertEquals(BridgeProtocol.PRES_MAXIMIZED, player.presentation);
        assertEquals(work, player.frame);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE);
        assertEquals(original, player.frame);
    }

    @Test public void externalFixedPortraitBufferNeverShrinksExpandedShellOrChangesDpi() throws Exception {
        start(false, false);
        assertTrue(config.setAppRenderResolution(APP, 720, 1280));
        action(BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN);
        playAndReturn(CAST);
        assertEquals(720, player.contentWidth);
        assertEquals(1280, player.contentHeight);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN);
        assertEquals(original, player.frame);
    }

    @Test public void nativeRotationFitsContentNotShellAndSurvivesChromeChanges() throws Exception {
        start(false, true);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE);
        IntRect work = player.frame;
        assertTrue(engine.onAppOrientationRequested(player.taskId, player.displayId, PLAYER, PORTRAIT, true));
        assertEquals(work, player.frame);
        assertTrue(player.contentHeight > player.contentWidth);
        engine.applyWorkspaceGeometry(false, false, 21, 20);
        assertEquals(work, player.frame);
        assertTrue(player.contentHeight > player.contentWidth);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN);
        assertEquals(CAST, player.frame);
        assertTrue(player.contentHeight > player.contentWidth);
        assertTrue(engine.exitFullscreenIfActive());
        assertEquals(work, player.frame);
        assertTrue(player.contentHeight > player.contentWidth);
    }

    @Test public void releasingManagedLayoutDoesNotDismissPlayingFullscreen() throws Exception {
        start(true, false);
        action(BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE);
        IntRect work = player.frame;
        for (String mode : new String[]{BridgeProtocol.PRES_STAGE_AREA, BridgeProtocol.PRES_MULTITASK_AREA}) {
            assertTrue(engine.updateWindowFrame(player.windowId, 300, 110, 2300, 1100, mode));
            action(BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN);
            int resizes = driver.resizeCount;
            String restore = mode.equals(BridgeProtocol.PRES_STAGE_AREA)
                    ? BridgeProtocol.PRES_STAGE_RESTORE : BridgeProtocol.PRES_MULTITASK_RESTORE;
            assertTrue(engine.updateWindowFrame(player.windowId, 0, 0, 0, 0, restore));
            assertEquals(BridgeProtocol.PRES_FULLSCREEN, player.presentation);
            assertEquals(CAST, player.frame);
            assertEquals(resizes, driver.resizeCount);
            assertTrue(engine.exitFullscreenIfActive());
            assertEquals(BridgeProtocol.PRES_MAXIMIZED, player.presentation);
            assertEquals(work, player.frame);
        }
        action(BridgeProtocol.WIN_ACTION_TOGGLE_MAXIMIZE);
        assertEquals(original, player.frame);
    }

    @Test public void delayedStageOrMultitaskFitCannotCancelFullscreen() throws Exception {
        start(true, false);
        for (String mode : new String[]{BridgeProtocol.PRES_STAGE_AREA, BridgeProtocol.PRES_MULTITASK_AREA}) {
            assertTrue(engine.updateWindowFrame(player.windowId, 300, 110, 2300, 1100, mode));
            IntRect slot = player.frame;
            action(BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN);
            assertFalse(engine.updateWindowFrame(player.windowId, 160, 150, 1100, 1000, mode));
            assertEquals(BridgeProtocol.PRES_FULLSCREEN, player.presentation);
            assertEquals(CAST, player.frame);
            assertTrue(engine.exitFullscreenIfActive());
            assertEquals(slot, player.frame);
            String restore = mode.equals(BridgeProtocol.PRES_STAGE_AREA)
                    ? BridgeProtocol.PRES_STAGE_RESTORE : BridgeProtocol.PRES_MULTITASK_RESTORE;
            assertTrue(engine.updateWindowFrame(player.windowId, 0, 0, 0, 0, restore));
            assertEquals(original, player.frame);
        }
    }
}
