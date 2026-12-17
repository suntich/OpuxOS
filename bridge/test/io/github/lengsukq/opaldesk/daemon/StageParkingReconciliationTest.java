package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.CompositorEngineTest.FakeRuntime;
import io.github.lengsukq.opaldesk.daemon.CompositorEngineTest.RecordingDriver;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import static org.junit.Assert.*;

/** Exercise Stage Manager through the same action and task-stack callbacks as the daemon. */
public class StageParkingReconciliationTest {
    @Rule public TemporaryFolder tmpDir = new TemporaryFolder();
    private final RecordingDriver driver = new RecordingDriver();
    private final FakeRuntime runtime = new FakeRuntime(driver.events);
    private CompositorEngine engine;

    @Before public void setUp() {
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir.getRoot(), "stage.conf"));
        cfg.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 2560, 1600, 360);
        engine = new CompositorEngine(cfg, new VirtualDisplayPool(driver, 4, false), runtime, null);
    }

    private WindowSession open(String pkg) {
        int wid = engine.openOrFocusWindow(pkg, "", 0, 0, 0, 0);
        assertTrue(engine.attachWindowSurface(wid, new Object(), 800, 600, 240, 60f) > 0);
        return engine.getWindowSnapshot(wid);
    }

    private void park(WindowSession ws) {
        assertTrue(engine.performWindowAction(ws.windowId, BridgeProtocol.WIN_ACTION_STAGE_PARK, null));
        runtime.visibleTaskByDisplay.remove(ws.displayId);
    }

    @Test public void newGroupsRetainEarlierTasksSurfacesAndDisplaysBeyondIdleTimeout() {
        WindowSession first = open("com.example.first");
        int task = first.taskId, display = first.displayId, detaches = driver.detachSurfaceCount;
        park(first);
        WindowSession second = open("com.example.second");
        park(second);
        WindowSession third = open("com.example.third");
        for (long elapsed : new long[]{3_000, 4_000, 8_000, 60_000}) {
            engine.reconcileWithSystemTasks(third.lastLaunchAtMs + elapsed);
            assertSame(first, engine.getWindowSnapshot(first.windowId));
            assertSame(second, engine.getWindowSnapshot(second.windowId));
            assertTrue(first.stageParked && second.stageParked);
        }
        assertEquals(0, first.emptyDisplayTicks);
        assertEquals(0L, first.emptySinceMs);
        assertTrue(engine.performWindowAction(first.windowId, BridgeProtocol.WIN_ACTION_FOCUS, null));
        assertFalse(first.stageParked);
        assertEquals(task, first.taskId);
        assertEquals(display, first.displayId);
        assertEquals(3, runtime.launchCount);
        assertEquals(detaches, driver.detachSurfaceCount);
        assertEquals(0, runtime.releasedSurfaceCount);
        assertEquals(0, driver.releaseDisplayCount);
        assertTrue(runtime.removedTasks.isEmpty());
    }

    @Test public void pendingBackAndOldEmptyDisplayTicksCannotMinimizeNewlyParkedWindow() {
        WindowSession ws = open("com.example.back");
        runtime.visibleTaskByDisplay.remove(ws.displayId);
        engine.reconcileWithSystemTasks(ws.lastLaunchAtMs + 5_000);
        assertEquals(1, ws.emptyDisplayTicks);
        runtime.onRunningTaskQuery = () -> park(ws);
        assertFalse(engine.reconcileWindowAfterBack(ws.windowId));
        runtime.onRunningTaskQuery = null;
        assertFalse(engine.reconcileWindowAfterBack(ws.windowId));
        assertTrue(ws.stageParked);
        assertEquals(0, ws.emptyDisplayTicks);
        assertEquals(0L, ws.emptySinceMs);
        assertEquals(0, runtime.releasedSurfaceCount);
    }

    @Test public void taskScanStartedBeforeParkCannotCloseTheNewGroupMember() {
        WindowSession ws = open("com.example.race");
        open("com.example.other");
        runtime.topTaskByDisplay.remove(ws.displayId);
        runtime.aliveTasks.remove(ws.taskId);
        runtime.onRunningTaskQuery = () -> park(ws);
        engine.reconcileWithSystemTasks(ws.lastLaunchAtMs + 5_000);
        assertSame(ws, engine.getWindowSnapshot(ws.windowId));
        assertTrue(ws.stageParked);
        assertTrue(runtime.removedTasks.isEmpty());
    }

    @Test public void confirmedExitWhileParkedReleasesOnlyThatWindowEvenIfStillInRecents() {
        WindowSession ws = open("com.example.finish");
        park(ws);
        WindowSession other = open("com.example.other");
        runtime.topTaskByDisplay.remove(ws.displayId);
        runtime.runningBgTasks.remove(ws.taskId);
        long now = other.lastLaunchAtMs + 5_000;
        engine.reconcileWithSystemTasks(now);
        assertNotNull(engine.getWindowSnapshot(ws.windowId));
        engine.reconcileWithSystemTasks(now + CompositorEngine.EMPTY_DISPLAY_SETTLE_MS + 1);
        assertNull(engine.getWindowSnapshot(ws.windowId));
        assertSame(other, engine.getWindowSnapshot(other.windowId));
        assertEquals(1, driver.releaseDisplayCount);
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }

    @Test public void finalExitCheckCannotCloseGroupRestoredAndReparkedInSameTick() {
        WindowSession ws = open("com.example.restored");
        park(ws);
        runtime.runningBgTasks.remove(ws.taskId);
        runtime.topTaskByDisplay.remove(ws.displayId);
        long now = ws.lastLaunchAtMs + 5_000;
        engine.reconcileWithSystemTasks(now);
        long active = ws.lastActiveAtMs;
        int[] probes = {0};
        runtime.onRunningTaskQuery = () -> {
            if (++probes[0] != 2) return;
            assertTrue(engine.performWindowAction(ws.windowId, BridgeProtocol.WIN_ACTION_FOCUS, null));
            park(ws);
            ws.lastActiveAtMs = active; // Simulate a same-millisecond ABA transition.
        };
        engine.reconcileWithSystemTasks(now + CompositorEngine.EMPTY_DISPLAY_SETTLE_MS + 1);
        assertEquals(2, probes[0]);
        assertSame(ws, engine.getWindowSnapshot(ws.windowId));
        assertTrue(ws.stageParked);
        assertEquals(0L, ws.emptySinceMs);
        assertTrue(runtime.removedTasks.isEmpty());
    }

    @Test public void migrationToHostWhileParkedDetachesWithoutKillingHostTask() {
        WindowSession ws = open("com.example.returned");
        park(ws);
        runtime.topTaskByDisplay.remove(ws.displayId);
        runtime.taskDisplayOverride.put(ws.taskId, 0);
        engine.reconcileWithSystemTasks(ws.lastLaunchAtMs + 5_000);
        assertNull(engine.getWindowSnapshot(ws.windowId));
        assertTrue(runtime.aliveTasks.contains(ws.taskId));
        assertTrue(runtime.removedTasks.isEmpty());
        assertTrue(runtime.forceStoppedPackages.isEmpty());
        assertEquals(1, driver.releaseDisplayCount);
    }

    @Test public void explicitCloseWhileParkedStillReleasesTaskAndDisplay() {
        WindowSession ws = open("com.example.close");
        park(ws);
        assertTrue(engine.performWindowAction(ws.windowId, BridgeProtocol.WIN_ACTION_CLOSE, null));
        assertNull(engine.getWindowSnapshot(ws.windowId));
        assertTrue(runtime.removedTasks.contains(ws.taskId));
        assertEquals(1, driver.releaseDisplayCount);
    }
}
