package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public class CompactWindowChromeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private DaemonConfig config() throws Exception {
        var config = new DaemonConfig(tmp.newFile());
        config.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 160);
        config.setGlobalCustomDpi(160);
        return config;
    }

    @Test public void exactCaptionPixelsIncreaseAppAreaWithOneResizeAndKeepOuterBoundsAndDpi() throws Exception {
        var driver = new CompositorEngineTest.RecordingDriver();
        var engine = new CompositorEngine(config(), new VirtualDisplayPool(driver, 4, false),
                new CompositorEngineTest.FakeRuntime(), null);
        int wid = engine.openOrFocusWindow("com.example.notes", "", 100, 100, 700, 700);
        assertTrue(engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f) > 0);
        var standard = engine.getWindowSnapshot(wid);
        assertEquals(564, standard.contentHeight);
        int before = driver.resizeCount;
        engine.applyWorkspaceGeometry(false, false, 71L, 20);
        var compact = engine.getWindowSnapshot(wid);
        assertEquals(580, compact.contentHeight);
        assertEquals(standard.contentDpi, compact.contentDpi);
        assertEquals(standard.frame, compact.frame);
        assertEquals(before + 1, driver.resizeCount);
        assertTrue(engine.toSceneJson().contains("\"chromeRendererGeneration\":71"));
        assertTrue(engine.toSceneJson().contains("\"compactHeaderPx\":20"));
        assertTrue(engine.toSceneJson().contains("\"contentH\":580"));
        engine.applyWorkspaceGeometry(false, false, 71L, 20);
        engine.applyWorkspaceGeometry(false, false, 0L, 10);
        engine.applyWorkspaceGeometry(false, false, 71L, 1_000);
        assertEquals(before + 1, driver.resizeCount);
        engine.applyWorkspaceGeometry(false, false, 71L, 0);
        assertEquals(standard.contentHeight, engine.getWindowSnapshot(wid).contentHeight);
        assertEquals(before + 2, driver.resizeCount);
    }

    @Test public void stageUsesSameCaptionAndFullscreenAndMultitaskKeepWholeBuffer() throws Exception {
        var driver = new CompositorEngineTest.RecordingDriver();
        var engine = new CompositorEngine(config(), new VirtualDisplayPool(driver, 4, false),
                new CompositorEngineTest.FakeRuntime(), null);
        engine.applyWorkspaceGeometry(false, false, 55L, 25); // Actual rendered px at 1.25x.
        int wid = engine.openOrFocusWindow("com.example.stage", "", 100, 100, 700, 700);
        assertTrue(engine.attachWindowSurface(wid, new Object(), 0, 0, 0, 60f) > 0);
        assertEquals(574, engine.getWindowSnapshot(wid).contentHeight);
        assertTrue(engine.updateWindowFrame(wid, 200, 104, 1000, 904, BridgeProtocol.PRES_STAGE_AREA));
        assertEquals(774, engine.getWindowSnapshot(wid).contentHeight);
        assertTrue(engine.updateWindowFrame(wid, 0, 0, 0, 0, BridgeProtocol.PRES_STAGE_RESTORE));
        assertEquals(574, engine.getWindowSnapshot(wid).contentHeight);
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertEquals(1200, engine.getWindowSnapshot(wid).contentHeight);
        assertTrue(engine.performWindowAction(wid, BridgeProtocol.WIN_ACTION_TOGGLE_FULLSCREEN, null));
        assertEquals(new IntRect(100, 100, 700, 700), engine.getWindowSnapshot(wid).frame);
        assertTrue(engine.updateWindowFrame(wid, 300, 100, 900, 600, BridgeProtocol.PRES_MULTITASK_AREA));
        assertEquals(500, engine.getWindowSnapshot(wid).contentHeight);
        engine.applyWorkspaceGeometry(false, false, 55L, 0);
        assertEquals(500, engine.getWindowSnapshot(wid).contentHeight);
        assertTrue(engine.updateWindowFrame(wid, 0, 0, 0, 0, BridgeProtocol.PRES_MULTITASK_RESTORE));
        assertEquals(564, engine.getWindowSnapshot(wid).contentHeight);
    }

    @Test public void rendererDepartureDoesNotCarryCompactCaptionIntoAnotherWorkspace() throws Exception {
        var engine = new CompositorEngine(config(),
                new VirtualDisplayPool(new CompositorEngineTest.RecordingDriver(), 4, false),
                new CompositorEngineTest.FakeRuntime(), null);
        String before = engine.toSceneJson().split(",", 2)[0];
        engine.applyWorkspaceGeometry(false, false, 66L, 20);
        assertEquals(before, engine.toSceneJson().split(",", 2)[0]);
        assertTrue(engine.toSceneJson().contains("\"compactHeaderPx\":20"));
        engine.detachAllClientSurfaces();
        assertTrue(engine.toSceneJson().contains("\"chromeRendererGeneration\":0"));
        int wid = engine.openOrFocusWindow("com.example.other", "", 100, 100, 700, 700);
        assertEquals(564, engine.getWindowSnapshot(wid).contentHeight);
    }
}
