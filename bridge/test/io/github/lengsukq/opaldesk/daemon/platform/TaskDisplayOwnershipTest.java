package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.daemon.compositor.ParkedTaskState;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class TaskDisplayOwnershipTest {
    static final class Task {
        final int taskId, displayId, numActivities;
        final boolean isRunning;
        Task(int taskId, int displayId, boolean isRunning, int numActivities) {
            this.taskId = taskId;
            this.displayId = displayId;
            this.isRunning = isRunning;
            this.numActivities = numActivities;
        }
    }

    @Test public void migratedTaskIsNotRunningOnOriginalDisplay() {
        Task task = new Task(11, 0, true, 1);
        assertFalse(TaskApiAdapter.hasRunningActivitiesOnDisplay(Collections.singletonList(task), 11, 15));
        assertTrue(TaskApiAdapter.hasRunningActivitiesOnDisplay(Collections.singletonList(task), 11, 0));
    }

    @Test public void nestedTaskStillCountsOnlyOnItsOwnDisplay() {
        Task host = new Task(11, 0, true, 1);
        Task nested = new Task(12, 15, true, 1);
        assertTrue(TaskApiAdapter.hasRunningActivitiesOnDisplay(Arrays.asList(host, nested), 11, 15));
        assertFalse(TaskApiAdapter.hasRunningActivitiesOnDisplay(Arrays.asList(host, nested), 11, 16));
    }

    @Test public void stageKeepsUnknownTruncatedOrUnrelatedDisplayObservations() {
        Task other = new Task(60, 0, true, 1);
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(null, 11, 15));
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(Collections.emptyList(), 11, 15));
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(
                Collections.nCopies(TaskApiAdapter.DEFAULT_MAX_TASKS, other), 11, 15));
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(Arrays.asList(other, null), 11, 15));
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(Arrays.asList(new Task(11, 17, true, 1)), 11, 15));
    }

    @Test public void stageDistinguishesHiddenOrReplacementActivitiesFromExitAndHostReturn() {
        Task parked = new Task(11, 15, true, 1);
        Task nested = new Task(12, 15, true, 1);
        Task finished = new Task(11, 15, false, 0);
        Task host = new Task(11, 0, true, 1);
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(Arrays.asList(parked), 11, 15));
        assertEquals(ParkedTaskState.KEEP, ParkedTaskInspector.inspect(Arrays.asList(finished, nested), 11, 15));
        assertEquals(ParkedTaskState.EMPTY, ParkedTaskInspector.inspect(Arrays.asList(finished), 11, 15));
        assertEquals(ParkedTaskState.EMPTY, ParkedTaskInspector.inspect(Arrays.asList(new Task(12, 0, true, 1)), 11, 15));
        assertEquals(ParkedTaskState.ON_HOST, ParkedTaskInspector.inspect(Arrays.asList(host), 11, 15));
    }

    @Test public void emptyOrFinishedTaskIsNotRunning() {
        assertFalse(TaskApiAdapter.hasRunningActivitiesOnDisplay(Arrays.asList(
                new Task(11, 15, false, 1), new Task(12, 15, true, 0)), 11, 15));
    }
}
