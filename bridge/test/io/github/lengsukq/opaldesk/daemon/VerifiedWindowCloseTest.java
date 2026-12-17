package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.VirtualDisplayPool;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import static org.junit.Assert.*;

public class VerifiedWindowCloseTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void outdatedLeaseNeverClosesReplacementOrSiblingProfile() {
        CompositorEngineTest.RecordingDriver driver = new CompositorEngineTest.RecordingDriver();
        CompositorEngineTest.FakeRuntime runtime = new CompositorEngineTest.FakeRuntime(driver.events);
        CompositorEngine engine = new CompositorEngine(
                new DaemonConfig(new File(temp.getRoot(), "verified-close.conf")),
                new VirtualDisplayPool(driver, 4, false), runtime, null);
        int id = engine.openOrFocusWindow("test.notes", "", 0, 0, 0, 0);
        int clone = engine.openOrFocusWindow("test.notes", "", 999, 0, 0, 0, 0);
        assertNotEquals(id, clone);
        assertTrue(engine.attachWindowSurface(id, new Object(), 800, 600, 240, 60f) > 0);
        assertTrue(engine.attachWindowSurface(clone, new Object(), 800, 600, 240, 60f) > 0);
        WindowSession target = engine.getWindowSnapshot(id);
        String unique = target.vdUniqueId = "test-display:" + id;
        target.taskConfirmedDisplayId = target.displayId;
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId + 1, unique));
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique + "-replaced"));
        assertFalse(engine.closeVerifiedWindow(clone, target.displayId, target.taskId, unique));
        target.taskConfirmedDisplayId = -1;
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
        target.taskConfirmedDisplayId = target.displayId;
        target.presentation = WindowContract.PRES_FULLSCREEN;
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
        target.presentation = WindowContract.PRES_FLOATING;
        target.stageParked = true;
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
        target.stageParked = false;
        // WM can move the task before the cached compositor scene observes it.
        runtime.taskDisplayOverride.put(target.taskId, 0);
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
        assertSame(target, engine.getWindowSnapshot(id));
        assertFalse(runtime.removedTasks.contains(target.taskId));
        // An unavailable task listing is not evidence of a match either.
        runtime.taskDisplayOverride.remove(target.taskId);
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
        runtime.taskDisplayOverride.put(target.taskId, target.displayId);
        assertTrue(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
        assertNull(engine.getWindowSnapshot(id));
        assertNotNull(engine.getWindowSnapshot(clone));
        assertFalse(engine.closeVerifiedWindow(id, target.displayId, target.taskId, unique));
    }
}
