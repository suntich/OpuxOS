package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import java.io.File;
import java.util.List;
import java.util.function.BiConsumer;

/** Same fake runtime as the no-resize regression tests. Does not time Android IPC. */
public final class WindowBenchmark {
    public static void run(BiConsumer<String, Runnable> measure, File configFile) {
        var config = new DaemonConfig(configFile);
        var driver = new CompositorEngineTest.RecordingDriver() {
            @Override public CreatedDisplay createVirtualDisplay(String name, int width, int height,
                    int dpi, float fps, Object surface, boolean secure) {
                return new CreatedDisplay(surface, nextDisplayId.incrementAndGet(), "test");
            }
            @Override public void releaseVirtualDisplay(Object handle, int id) { releaseDisplayCount++; }
        };
        var pool = new VirtualDisplayPool(driver, 4, false);
        var engine = new CompositorEngine(config, pool, new CompositorEngineTest.FakeRuntime(), null);
        int id = engine.openOrFocusWindow("org.example.bench", "", 0, 0, 0, 0);
        Object surface = new Object();
        engine.attachWindowSurface(id, surface, 800, 600, 200, 60f);
        var window = engine.getWindowSnapshot(id);
        int width = window.frame.width(), height = window.frame.height();
        measure.accept("move", () -> {
            int x = 100 + (int) (engine.getStateSeq() & 31);
            if (!engine.updateWindowFrame(id, x, 100, x + width, 100 + height, BridgeProtocol.PRES_FLOATING))
                throw new AssertionError();
        });
        if (driver.resizeCount != 0) throw new AssertionError("move triggered a resize");
        pool.releaseLease(id);
        var windows = List.of(window);
        measure.accept("lease", () -> {
            if (pool.acquireOrBind(window, surface, 800, 600, 200, 60f, windows, null) == null)
                throw new AssertionError("lease unavailable");
            pool.releaseLease(id);
        });
        if (pool.getActiveCount() != 0) throw new AssertionError("leaked lease");
    }
}
