package io.github.lengsukq.opaldesk.daemon.platform;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;

public class TaskLocalStatusInsetTest {
    private static final int MANAGED_DISPLAY = 17;
    private static final int WIDTH = 526;
    private static final int FIRST_TASK = 123;
    private static final int NEXT_TASK = 456;
    private static final String FIRST_TOKEN = "first";
    private static final String NEXT_TOKEN = "next";

    private static final class TaskInfo {
        final int taskId;
        final int displayId;
        final Object token;

        TaskInfo(int id, int displayId, Object token) {
            this.taskId = id;
            this.displayId = displayId;
            this.token = token;
        }
    }

    private static final class Fixture {
        final List<String> operations = new ArrayList<>();
        List<?> tasks = List.of();
        boolean trusted = true;
        boolean rejectRemoval;
        int sourceCount;
        long nowNs;
        final TaskLocalStatusInset controller = new TaskLocalStatusInset(
                () -> tasks, this::newSource, id -> trusted && id == MANAGED_DISPLAY, () -> nowNs);

        private TaskLocalStatusInset.Source newSource() {
            final int source = ++sourceCount;
            return new TaskLocalStatusInset.Source() {
                @Override public void submit(Object token, int width) {
                    operations.add("add " + source + " " + token + " " + width);
                }

                @Override public void remove(Object token) {
                    operations.add("remove " + source + " " + token);
                    if (rejectRemoval) throw new IllegalStateException("test removal rejection");
                }
            };
        }

        void observe(int id, Object token) {
            tasks = List.of(new TaskInfo(id, MANAGED_DISPLAY, token));
        }

        void openInitial() {
            observe(FIRST_TASK, FIRST_TOKEN);
            controller.reconcile(MANAGED_DISPLAY, FIRST_TASK, WIDTH);
        }
    }

    @Test public void sameWidthDifferentTaskReplacesOnlyTheOriginalSource() {
        Fixture fixture = new Fixture();
        fixture.openInitial();
        fixture.observe(NEXT_TASK, NEXT_TOKEN);
        fixture.controller.reconcile(MANAGED_DISPLAY, NEXT_TASK, WIDTH);
        fixture.controller.reconcile(MANAGED_DISPLAY, NEXT_TASK, WIDTH);
        fixture.controller.detach(MANAGED_DISPLAY);
        assertEquals(List.of("add 1 first 526", "remove 1 first", "add 2 next 526", "remove 2 next"), fixture.operations);
    }

    @Test public void sameTaskAndWidthWithNewTokenIsReconciledOnAnObservedStackEvent() {
        Fixture fixture = new Fixture();
        fixture.openInitial();
        fixture.observe(FIRST_TASK, NEXT_TOKEN);
        fixture.controller.reconcileTaskLocations();
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of("add 1 first 526", "remove 1 first", "add 2 next 526"), fixture.operations);
    }

    @Test public void delayedTokenPreservesExistingInsetThenUsesLatestWidth() {
        Fixture fixture = new Fixture();
        fixture.openInitial();
        fixture.observe(NEXT_TASK, null);
        fixture.controller.reconcile(MANAGED_DISPLAY, NEXT_TASK, WIDTH);
        fixture.controller.resize(MANAGED_DISPLAY, WIDTH + 12);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of("add 1 first 526"), fixture.operations);
        fixture.observe(NEXT_TASK, NEXT_TOKEN);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of("add 1 first 526", "remove 1 first", "add 2 next 538"), fixture.operations);
    }

    @Test public void wrongDisplayStaleAcknowledgementCannotEjectTheConfirmedNewOwner() {
        Fixture fixture = new Fixture();
        fixture.observe(NEXT_TASK, NEXT_TOKEN);
        fixture.controller.reconcile(MANAGED_DISPLAY, NEXT_TASK, WIDTH);
        fixture.tasks = List.of(new TaskInfo(FIRST_TASK, 0, FIRST_TOKEN), new TaskInfo(NEXT_TASK, MANAGED_DISPLAY, NEXT_TOKEN));
        fixture.controller.reconcile(MANAGED_DISPLAY, FIRST_TASK, WIDTH);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of("add 1 next 526"), fixture.operations);
    }

    @Test public void lateTokenAfterReleaseOrExpiryDoesNotCreateASource() {
        Fixture fixture = new Fixture();
        fixture.observe(FIRST_TASK, null);
        fixture.controller.reconcile(MANAGED_DISPLAY, FIRST_TASK, WIDTH);
        fixture.controller.detach(MANAGED_DISPLAY);
        fixture.observe(FIRST_TASK, FIRST_TOKEN);
        fixture.controller.reconcileTaskLocations();

        fixture.observe(NEXT_TASK, null);
        fixture.controller.reconcile(MANAGED_DISPLAY, NEXT_TASK, WIDTH);
        fixture.nowNs = TimeUnit.SECONDS.toNanos(20);
        fixture.observe(NEXT_TASK, NEXT_TOKEN);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of(), fixture.operations);
    }

    @Test public void untrustedDisplayAndPhysicalDisplayCannotUseFallback() {
        Fixture fixture = new Fixture();
        fixture.trusted = false;
        fixture.observe(FIRST_TASK, FIRST_TOKEN);
        fixture.controller.reconcile(MANAGED_DISPLAY, FIRST_TASK, WIDTH);
        fixture.tasks = List.of(new TaskInfo(FIRST_TASK, 0, FIRST_TOKEN));
        fixture.controller.reconcile(0, FIRST_TASK, WIDTH);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of(), fixture.operations);
    }

    @Test public void removalFailureDoesNotAttachANewSourceUntilSafeRetry() {
        Fixture fixture = new Fixture();
        fixture.openInitial();
        fixture.rejectRemoval = true;
        fixture.observe(NEXT_TASK, NEXT_TOKEN);
        fixture.controller.reconcile(MANAGED_DISPLAY, NEXT_TASK, WIDTH);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of("add 1 first 526", "remove 1 first"), fixture.operations);
        fixture.rejectRemoval = false;
        fixture.nowNs = TimeUnit.SECONDS.toNanos(1);
        fixture.controller.reconcileTaskLocations();
        assertEquals(List.of("add 1 first 526", "remove 1 first", "remove 1 first", "add 2 next 526"), fixture.operations);
    }
}
