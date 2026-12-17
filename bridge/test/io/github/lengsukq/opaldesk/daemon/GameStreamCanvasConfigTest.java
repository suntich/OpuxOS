package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import java.io.File;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class GameStreamCanvasConfigTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void applicationDensityIsIndependentOfChromeAndProjectionLease() {
        DaemonConfig cfg = new DaemonConfig(new File(tmp.getRoot(), "density.conf"));
        cfg.updateRuntimeConfig(-1, -1, 1080, 2400, 315, 0, 0, 0, 0, 420, true);
        assertEquals(315, cfg.getCanvasDpi());
        assertEquals(420, cfg.getCanvasAppBaseDpi());
        assertTrue(cfg.usesNativeLocalAppDensity());
        assertTrue(cfg.beginProjectionCanvas(10, 1920, 1080, 160));
        cfg.updateRuntimeConfig(-1, -1, 1920, 1080, 200, 0, 0, 0, 0, 160, false);
        assertEquals(200, cfg.getCanvasDpi());
        assertEquals(160, cfg.getCanvasAppBaseDpi());
        assertFalse(cfg.usesNativeLocalAppDensity());
        // Even matching pixel dimensions do not admit a competing local renderer.
        cfg.updateRuntimeConfig(-1, -1, 1920, 1080, 420, 0, 0, 0, 0, 420, true);
        assertEquals(160, cfg.getCanvasAppBaseDpi());
        cfg.endProjectionCanvas(10);
        assertEquals(315, cfg.getCanvasDpi());
        assertEquals(420, cfg.getCanvasAppBaseDpi());
        assertTrue(cfg.usesNativeLocalAppDensity());
    }

    @Test public void negotiatedCanvasIsSessionScopedAndRejectsPhoneUpdates() throws Exception {
        File conf=new File(tmp.getRoot(),"daemon.conf"), profiles=new File(tmp.getRoot(),"profiles.conf");
        DaemonConfig cfg=new DaemonConfig(conf);
        cfg.updateRuntimeConfig(-1,-1,1080,2400,320);
        assertTrue(cfg.beginProjectionCanvas(1,1920,1080,240));
        assertFalse(cfg.beginProjectionCanvas(2,2560,1440,240));
        cfg.updateRuntimeConfig(-1,-1,1080,2400,320);
        assertEquals(1920,cfg.getCanvasWidth());
        assertEquals(1080,cfg.getCanvasHeight());
        assertEquals(240,cfg.getCanvasDpi());
        cfg.endProjectionCanvas(2);
        assertEquals(1920,cfg.getCanvasWidth());
        cfg.endProjectionCanvas(1);
        assertEquals(1080,cfg.getCanvasWidth());
        assertEquals(2400,cfg.getCanvasHeight());
        assertTrue(cfg.beginProjectionCanvas(2,3024,1900,240));
        assertEquals(3024,cfg.getCanvasWidth());
        assertEquals(1900,cfg.getCanvasHeight());
        cfg.endProjectionCanvas(1);
        assertEquals(3024,cfg.getCanvasWidth());
        cfg.endProjectionCanvas(2);
        DaemonConfig persisted=new DaemonConfig(conf);
        persisted.loadAll();
        assertEquals(1080,persisted.getCanvasWidth());
        assertEquals(2400,persisted.getCanvasHeight());
    }
}
