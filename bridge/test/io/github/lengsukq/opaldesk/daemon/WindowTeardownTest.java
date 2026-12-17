package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class WindowTeardownTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void newSceneSurvivesOldBatchAndFailingDriver() {
        var released = new AtomicInteger();
        var driver = new CompositorEngineTest.RecordingDriver() {
            @Override public void releaseVirtualDisplay(Object handle, int displayId) {
                if (released.incrementAndGet() == 1) throw new IllegalStateException("driver failure");
            }
        };
        var pool = new VirtualDisplayPool(driver, 4, false);
        var replacement = new AtomicInteger();
        var engine = new CompositorEngine[1];
        var runtime = new CompositorEngineTest.FakeRuntime() {
            @Override public void releaseSurfaceHandle(Object surface) {
                if (replacement.get() == 0) replacement.set(open(engine[0], "replacement"));
                throw new IllegalStateException("surface failure");
            }
        };
        engine[0] = new CompositorEngine(new DaemonConfig(new File(tmp.getRoot(), "batch.conf")), pool, runtime, null);
        open(engine[0], "one");
        open(engine[0], "two");
        engine[0].closeAllWindows(false);
        assertEquals(2, released.get());
        assertEquals(0, runtime.allSurfacesDetachedCount);
        assertEquals(1, pool.getActiveCount());
        assertNotNull(pool.getLease(replacement.get()));
        engine[0].closeAllWindows(false);
        engine[0].closeAllWindows(false);
        assertEquals(3, released.get());
    }

    private static int open(CompositorEngine engine, String suffix) {
        int id = engine.openOrFocusWindow("com.example." + suffix, "", 0, 0, 0, 0);
        engine.attachWindowSurface(id, new Object(), 800, 600, 240, 60);
        return id;
    }
}
