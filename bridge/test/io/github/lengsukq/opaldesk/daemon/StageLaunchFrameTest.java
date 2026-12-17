package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import java.io.File;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class StageLaunchFrameTest {
    private static final String PKG = "com.example.notes";
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private final FirstDisplay driver = new FirstDisplay();
    private final CompositorEngineTest.FakeRuntime runtime = new CompositorEngineTest.FakeRuntime();
    private DaemonConfig config;
    private CompositorEngine engine;

    private static class FirstDisplay extends CompositorEngineTest.RecordingDriver {
        int firstWidth, firstHeight;
        @Override public CreatedDisplay createVirtualDisplay(String name, int w, int h, int dpi, float fps,
                Object surface, boolean secure) {
            firstWidth = w;
            firstHeight = h;
            return super.createVirtualDisplay(name, w, h, dpi, fps, surface, secure);
        }
    }

    @Before public void setup() {
        config = new DaemonConfig(new File(tmp.getRoot(), "stage.conf"));
        config.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        config.updateDisplayPrefs(-1, -1, DisplayGeometryUtil.WINDOW_SUPERSAMPLE_NATIVE_1X);
        engine = new CompositorEngine(config, new VirtualDisplayPool(driver, 4, false), runtime, null);
    }

    @Test public void firstPublishedFrameAndFirstDisplayAlreadyMatchStageAndRestoreDex() {
        int ordinary = engine.openOrFocusWindow(PKG, "", 0, 200, 160, 1000, 760);
        IntRect saved = engine.getWindowSnapshot(ordinary).frame;
        engine.closeAllWindows(false);
        config.flushPendingWindowBounds();
        int id = engine.openStageWindow(PKG, "", 0, 216, 100, 1900, 1100, false);
        WindowSession first = engine.getWindowSnapshot(id);
        assertEquals(saved, first.preStageFrame);
        assertEquals(new IntRect(216, 100, 1900, 1100), first.frame);
        assertTrue(first.toJson().contains("\"stageFrame\":true"));
        int width = first.contentWidth, height = first.contentHeight;
        assertEquals(1684, width);
        assertTrue(height > saved.height() && height < first.frame.height());
        assertTrue(engine.attachWindowSurface(id, new Object(), 0, 0, 0, 60f) > 0);
        assertEquals(width, driver.firstWidth);
        assertEquals(height, driver.firstHeight);
        assertEquals(0, driver.resizeCount);
        assertFalse(engine.updateWindowFrame(id, 0, 0, 800, 600, BridgeProtocol.PRES_MULTITASK_AREA));
        assertTrue(engine.updateWindowFrame(id, 0, 0, 0, 0, BridgeProtocol.PRES_STAGE_RESTORE));
        assertEquals(saved, engine.getWindowSnapshot(id).frame);
        assertNull(engine.getWindowSnapshot(id).preStageFrame);
    }

    @Test public void splitAndCloneNeverWriteVacancyAsOrdinaryBounds() {
        config.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1440, 3200, 560);
        config.setAppCustomDpi(PKG, 390);
        IntRect vacancy = new IntRect(0, 1690, 1440, 2950);
        int id = engine.openStageWindow(PKG, "", 999, 0, 1690, 1440, 2950, false);
        WindowSession window = engine.getWindowSnapshot(id);
        assertEquals(vacancy, window.frame);
        assertEquals(390, window.contentDpi);
        IntRect original = window.preStageFrame;
        assertNotEquals(vacancy, original);
        assertEquals(999, window.userId);
        engine.closeAllWindows(false);
        config.flushPendingWindowBounds();
        int reopened = engine.openOrFocusWindow(PKG, "", 999, 0, 0, 0, 0);
        assertEquals(original, engine.getWindowSnapshot(reopened).frame);
    }

    @Test public void concurrentOrUnsupportedDuplicateCannotResizeOrStealTheExistingWindow() {
        int id = engine.openOrFocusWindow(PKG, "", 0, 280, 130, 1180, 810);
        IntRect expected = engine.getWindowSnapshot(id).frame;
        assertEquals(-1, engine.openStageWindow(PKG, "", 0, 0, 100, 1880, 1080, false));
        assertEquals(CompositorEngine.LAUNCH_REJECTED,
                engine.openStageWindow(PKG, "", 0, 0, 100, 1880, 1080, true));
        runtime.independentSupported = true;
        int sibling = engine.openStageWindow(PKG, "", 0, 0, 100, 1880, 1080, true);
        assertEquals(1, engine.getWindowSnapshot(sibling).geometryInstanceSlot);
        assertEquals(expected, engine.getWindowSnapshot(id).frame);
        assertNull(engine.getWindowSnapshot(id).preStageFrame);
    }

    @Test public void invalidFrameOrProfileCannotFallBackToFloating() {
        assertEquals(-1, engine.openStageWindow(PKG, "", -1, 10, 100, 1100, 1100, false));
        assertEquals(-1, engine.openStageWindow(PKG, "", 0, 900, 100, 1000, 1100, false));
        assertEquals(-1, engine.openStageWindow(PKG, "", 0, 20, 100, 1000, 1201, false));
        assertEquals(-1, engine.openStageWindow(PKG, "", 0, Integer.MIN_VALUE, 100, 1000, 1100, false));
        assertNull(engine.getWindowSnapshot(1));
    }
}
