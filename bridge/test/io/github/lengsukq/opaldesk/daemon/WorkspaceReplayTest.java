package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.compositor.WorkspaceReplayController;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import java.io.File;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static io.github.lengsukq.opaldesk.daemon.contract.WindowContract.*;
import static org.junit.Assert.*;

public class WorkspaceReplayTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private final Object owner = new Object();
    private long gen;
    private final Runtime runtime = new Runtime();
    private final CompositorEngineTest.RecordingDriver driver = new CompositorEngineTest.RecordingDriver();
    private final VirtualDisplayPool pool = new VirtualDisplayPool(driver, 4, false);
    private static final String APP = "org.example.work";
    private CompositorEngine engine;
    private WorkspaceReplayController replay;
    private DaemonConfig config;

    private static class Runtime extends CompositorEngineTest.FakeRuntime {
        int starts;
        boolean conflict;
        boolean uncertain, unreadable;
        @Override public int findReplayVisibleTask(int displayId, String pkg, int userId, int ownedTaskId) {
            return unreadable ? -1 : findOwnedVisibleTask(displayId, pkg, userId, ownedTaskId);
        }
        Runnable beforeStart;
        @Override public boolean launchReplayApp(String pkg, String cls, int userId, int displayId, boolean independent,
                Map<Integer, Integer> siblings, BooleanSupplier current) {
            if (beforeStart != null) beforeStart.run();
            if (conflict || !current.getAsBoolean()) return false;
            starts++;
            if (uncertain) return false;
            int task = nextTaskId.getAndIncrement();
            topTaskByDisplay.put(displayId, task);
            visibleTaskByDisplay.put(displayId, task);
            aliveTasks.add(task);
            return true;
        }
    }

    @Before public void setup() {
        config = new DaemonConfig(new File(tmp.getRoot(), "replay.conf"));
        config.updateRuntimeConfig(BridgeProtocol.INPUT_BACKEND_AUTO, 4, 1920, 1200, 240);
        engine = new CompositorEngine(config, pool, runtime, null);
        replay = engine.workspaceReplay;
        gen = DesktopOwnership.INSTANCE.acquireHelper(owner);
        assertTrue(gen > 0);
    }

    @After public void done() {
        assertTrue(DesktopOwnership.INSTANCE.releaseConfirmed(owner, gen, engine::detachAllClientSurfaces));
        config.flushPendingWindowBounds();
    }

    private void ready() { assertTrue(DesktopOwnership.INSTANCE.rendererReady(owner, gen, 0)); }

    private int create(long ticket, boolean first, boolean manual, String pkg, int user, int slot, String presentation) {
        return replay.create(gen, ticket, engine.getStateSeq(), first, manual, 1920, 1200, 240,
                pkg, "", user, slot, slot > 0, presentation, 60, 100, 1400, 1020);
    }

    private int auto() { return create(1, true, false, APP, 0, 0, PRES_FLOATING); }
    private int attach(int id) { return engine.attachWindowSurface(id, new Object(), 0, 0, 0, 60); }

    @Test public void needsReadyOwnerAndExactSceneAndCanvas() {
        assertNull(replay.snapshot(gen));
        assertTrue(auto() < 0);
        ready();
        assertNotNull(replay.snapshot(gen));
        assertNull(replay.snapshot(gen + 1));
        for (int bad = 0; bad < 3; bad++) {
            assertTrue(replay.create(gen, 1, engine.getStateSeq() + (bad == 0 ? 1 : 0), true, false,
                    bad == 1 ? 1200 : 1920, 1200, bad == 2 ? 320 : 240, APP, "", 0, 0, false,
                    PRES_FLOATING, 10, 70, 900, 980) < 0);
        }
        assertEquals(0, engine.getWindowCount());
        assertTrue(auto() > 0);
    }

    @Test public void hotAndMinimizedSessionsAreNotEmptyOrWakeableByReplay() {
        ready();
        int existing = engine.openOrFocusWindow(APP, "", 0, 0, 0, 0);
        assertTrue(engine.performWindowAction(existing, WIN_ACTION_MINIMIZE, null));
        assertTrue(auto() < 0);
        assertTrue(create(2, true, true, APP, 0, 0, PRES_MAXIMIZED) < 0);
        assertTrue(engine.getWindowSnapshot(existing).isMinimized());
        assertFalse(engine.getWindowSnapshot(existing).focused);
        assertEquals(1, engine.getWindowCount());
        assertEquals(0, runtime.starts);
    }

    @Test public void coldReservationIsNotConfirmationAndFocusIsOneShot() {
        ready();
        int id = auto();
        assertTrue(id > 0);
        assertFalse(engine.getWindowSnapshot(id).focused);
        assertFalse(replay.focus(gen, 1, engine.getStateSeq(), id));
        int display = attach(id);
        assertTrue(display > 0);
        assertEquals(display, attach(id));
        assertEquals(1, runtime.starts);
        assertEquals(0, runtime.launchCount + runtime.focusDisplayCount);
        assertFalse(replay.discard(gen, 1, id));
        engine.reconcileWithSystemTasks();
        assertEquals(display, engine.getWindowSnapshot(id).taskConfirmedDisplayId);
        assertFalse(replay.focus(gen, 2, engine.getStateSeq(), id));
        assertTrue(replay.focus(gen, 1, engine.getStateSeq(), id));
        assertTrue(engine.getWindowSnapshot(id).focused);
        assertFalse(replay.focus(gen, 1, engine.getStateSeq(), id));
        replay.cancel(gen, 1);
        assertNotNull(engine.getWindowSnapshot(id));
    }

    @Test public void missingVisibilityEvidenceKeepsAnUnfocusedPlaceholderUntilVerified() {
        ready();
        runtime.unreadable = true;
        int id = auto();
        int display = attach(id);
        assertTrue(display > 0);
        engine.reconcileWithSystemTasks(System.currentTimeMillis() + 5000);
        engine.reconcileWithSystemTasks(System.currentTimeMillis() + 10000);
        WindowSession pending = engine.getWindowSnapshot(id);
        assertNotNull(pending);
        assertTrue(pending.taskConfirmedDisplayId <= 0);
        assertFalse(pending.focused);
        assertFalse(replay.focus(gen, 1, engine.getStateSeq(), id));
        assertFalse(replay.discard(gen, 1, id));
        runtime.unreadable = false;
        engine.reconcileWithSystemTasks();
        assertEquals(display, engine.getWindowSnapshot(id).taskConfirmedDisplayId);
        assertEquals(1, runtime.starts);
        assertTrue(runtime.removedTasks.isEmpty());
    }

    @Test public void ambiguousReceiptIsNotRetriedOrClosedByTimeoutOrCancel() {
        ready();
        runtime.uncertain = true;
        int id = auto();
        int display = attach(id);
        assertTrue(display > 0);
        assertFalse(replay.discard(gen, 1, id));
        engine.reconcileWithSystemTasks(System.currentTimeMillis() + 5000);
        engine.reconcileWithSystemTasks(System.currentTimeMillis() + 10000);
        assertNotNull(engine.getWindowSnapshot(id));
        assertFalse(replay.focus(gen, 1, engine.getStateSeq(), id));
        replay.cancel(gen, 1);
        assertEquals(display, attach(id));
        assertEquals(1, runtime.starts);
        assertTrue(runtime.removedTasks.isEmpty());
        assertTrue(runtime.forceStoppedPackages.isEmpty());
    }

    @Test public void staleGenerationCannotObserveOrCancelReplacementRenderer() {
        ready();
        int id = auto();
        long old = gen;
        assertTrue(DesktopOwnership.INSTANCE.releaseConfirmed(owner, gen, engine::detachAllClientSurfaces));
        gen = DesktopOwnership.INSTANCE.acquireHelper(owner);
        ready();
        assertNotEquals(old, gen);
        assertNull(replay.snapshot(old));
        assertNull(engine.getWindowSnapshot(id));
        int next = auto();
        assertTrue(next > 0);
        assertFalse(replay.discard(old, 1, next));
        assertTrue(attach(next) > 0);
    }

    @Test public void hostConflictNeverFallsBackToNormalLaunchOrClose() {
        ready();
        runtime.conflict = true;
        int id = auto();
        assertTrue(attach(id) < 0);
        assertNull(engine.getWindowSnapshot(id));
        assertEquals(0, runtime.starts + runtime.launchCount + runtime.focusDisplayCount + runtime.independentLaunchCount);
        assertTrue(runtime.forceStoppedPackages.isEmpty());
        assertTrue(runtime.removedTasks.isEmpty());
        assertEquals(0, pool.getActiveCount());
        assertTrue(create(1, false, false, "org.example.safe", 0, 0, PRES_FLOATING) > 0);
    }

    @Test public void cancelledDuringPlatformQueryPreventsLaunchAndStaleFirstClaim() {
        ready();
        runtime.beforeStart = () -> replay.cancel(gen, 1);
        int id = auto();
        assertTrue(attach(id) < 0);
        assertEquals(0, runtime.starts);
        assertEquals(0, engine.getWindowCount());
        assertTrue(auto() < 0);
        assertTrue(create(3, true, false, APP, 0, 0, PRES_FLOATING) < 0);
        replay.cancel(gen, 4);
        assertTrue(create(4, true, true, APP, 0, 0, PRES_FLOATING) < 0);
    }

    @Test public void addedWindowCancelsFurtherStepsAndCannotBeDiscarded() {
        ready();
        int id = auto();
        int other = engine.openOrFocusWindow("org.example.other", "", 0, 0, 0, 0);
        assertTrue(create(1, false, false, "org.example.extra", 0, 0, PRES_FLOATING) < 0);
        assertTrue(attach(id) < 0);
        assertFalse(replay.discard(gen, 1, other));
        replay.cancel(gen, 1);
        assertNotNull(engine.getWindowSnapshot(other));
        assertTrue(engine.getWindowSnapshot(other).focused);
        assertNull(engine.getWindowSnapshot(id));
    }

    @Test public void separateProfilesAndReservationsConsumeBudgetWithoutEvicting() {
        ready();
        pool.setConfiguredMaxDisplays(2);
        assertTrue(auto() > 0);
        assertTrue(create(1, false, false, APP, 999, 2, PRES_FLOATING) > 0);
        assertTrue(create(1, false, false, "org.example.extra", 0, 0, PRES_FLOATING) < 0);
        assertEquals(2, engine.getWindowCount());
        assertEquals(0, driver.releaseDisplayCount);
        replay.cancel(gen, 1);
        assertEquals(0, engine.getWindowCount());
    }

    @Test public void bothTransientLayoutsRememberOrdinaryGeometryAndRestoreWithoutFocus() {
        ready();
        config.rememberWindowBounds(APP, new DisplayGeometryUtil.IntRect(333, 200, 1120, 900), 1920, 1200, PRES_FLOATING);
        for (String mode : new String[] {PRES_STAGE_AREA, PRES_MULTITASK_AREA}) {
            int id = create(1, engine.getWindowCount() == 0 && engine.getStateSeq() == 1, false, APP, 0, 0, mode);
            assertTrue(id > 0);
            WindowSession window = engine.getWindowSnapshot(id);
            assertNotNull(window.preStageFrame);
            assertEquals(333, window.preStageFrame.left, 1);
            assertEquals(PRES_MULTITASK_AREA.equals(mode), window.multitaskFrame);
            assertFalse(window.focused);
            assertTrue(engine.updateWindowFrame(id, 0, 0, 0, 0,
                    window.multitaskFrame ? PRES_MULTITASK_RESTORE : PRES_STAGE_RESTORE));
            assertEquals(333, window.frame.left, 1);
            assertTrue(replay.discard(gen, 1, id));
        }
    }

    @Test public void manualSupplementRetainsOldFocusAndCannotFocusAnExtraWindow() {
        ready();
        int old = engine.openOrFocusWindow("org.example.old", "", 0, 0, 0, 0);
        int id = create(1, true, true, APP, 0, 0, PRES_MAXIMIZED);
        assertTrue(id > 0);
        assertEquals(PRES_MAXIMIZED, engine.getWindowSnapshot(id).presentation);
        assertTrue(attach(id) > 0);
        engine.reconcileWithSystemTasks();
        assertFalse(replay.focus(gen, 1, engine.getStateSeq(), id));
        assertTrue(engine.getWindowSnapshot(old).focused);
        assertFalse(engine.getWindowSnapshot(id).focused);
    }
}
