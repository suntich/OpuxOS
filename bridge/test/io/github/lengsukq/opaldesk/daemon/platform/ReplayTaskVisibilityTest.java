package io.github.lengsukq.opaldesk.daemon.platform;

import org.junit.Test;
import static org.junit.Assert.*;

public class ReplayTaskVisibilityTest {
    private static class Base {
        public Object topActivity = new Object();
    }
    private static class NoRunning extends Base {
        public boolean isVisible = true;
        public int numActivities = 1;
    }
    private static class NoVisible extends Base {
        public boolean isRunning = true;
        public int numActivities = 1;
    }
    private static class NoCount extends Base {
        public boolean isRunning = true, isVisible = true;
    }
    private static class Complete extends NoCount {
        public int numActivities = 1;
    }

    @Test public void onlyReplayRequiresEveryVisibilityField() {
        for (Base partial : new Base[]{new Base(), new NoRunning(), new NoVisible(), new NoCount()}) {
            assertTrue(TaskApiAdapter.isTaskVisibleAndActive(partial, false));
            assertFalse(TaskApiAdapter.isTaskVisibleAndActive(partial, true));
        }
        Complete task = new Complete();
        assertTrue(TaskApiAdapter.isTaskVisibleAndActive(task, true));
        task.numActivities = 0;
        assertFalse(TaskApiAdapter.isTaskVisibleAndActive(task, true));
        task.numActivities = 1;
        task.isRunning = false;
        assertFalse(TaskApiAdapter.isTaskVisibleAndActive(task, true));
        task.isRunning = true;
        task.isVisible = false;
        assertFalse(TaskApiAdapter.isTaskVisibleAndActive(task, true));
        task.isVisible = true;
        task.topActivity = null;
        assertFalse(TaskApiAdapter.isTaskVisibleAndActive(task, true));
    }
}
