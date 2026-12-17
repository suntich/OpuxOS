package io.github.lengsukq.opaldesk.daemon.platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Owns one fallback status inset per trusted managed display and confirmed live task. */
final class TaskLocalStatusInset {
    private static final long TOKEN_WAIT_NS = TimeUnit.SECONDS.toNanos(12);
    private static final long REMOVE_RETRY_NS = TimeUnit.MILLISECONDS.toNanos(500);

    interface Source {
        void submit(Object taskToken, int width) throws ReflectiveOperationException;
        void remove(Object taskToken) throws ReflectiveOperationException;
    }

    private static final class Entry {
        final int taskId;
        final Object taskToken;
        final Source source;
        int width;
        boolean removalPending;
        long lastRemovalNs;

        Entry(int taskId, Object taskToken, Source source) {
            this.taskId = taskId;
            this.taskToken = taskToken;
            this.source = source;
        }

        boolean matches(int taskId, Object taskToken) {
            return this.taskId == taskId && this.taskToken.equals(taskToken);
        }
    }

    private static final class Target {
        final int taskId;
        final long startedNs;
        int width;

        Target(int taskId, int width, long startedNs) {
            this.taskId = taskId;
            this.width = width;
            this.startedNs = startedNs;
        }
    }

    private final Supplier<List<?>> readTasks;
    private final Supplier<Source> newSource;
    private final IntPredicate canAttach;
    private final LongSupplier nanoTime;
    private final Map<Integer, Entry> entries = new HashMap<>();
    private final Map<Integer, Target> pending = new HashMap<>();
    private boolean unsupported;

    TaskLocalStatusInset(TaskApiAdapter taskApi, IntPredicate canAttach) {
        this(taskApi::getTasks, TaskWindowStatusInsetSource::new, canAttach, System::nanoTime);
    }

    TaskLocalStatusInset(Supplier<List<?>> readTasks, Supplier<Source> newSource,
            IntPredicate canAttach, LongSupplier nanoTime) {
        this.readTasks = readTasks;
        this.newSource = newSource;
        this.canAttach = canAttach;
        this.nanoTime = nanoTime;
    }

    /** Retry pending token resolution on existing task-stack events and the normal task tick. */
    synchronized void reconcileTaskLocations() {
        if (entries.isEmpty() && pending.isEmpty()) return;
        List<?> tasks = readTasks.get();
        for (Integer displayId : new ArrayList<>(entries.keySet())) {
            Entry entry = entries.get(displayId);
            Object task = findTask(tasks, entry.taskId);
            Object token = TaskApiAdapter.readObjField(task, "token");
            boolean sameDisplay = readDisplayId(task) == displayId;
            boolean tokenChanged = token != null && !entry.matches(entry.taskId, token);
            if (sameDisplay && tokenChanged && !entry.removalPending && canInstall(displayId)) {
                pending.putIfAbsent(displayId, new Target(entry.taskId, entry.width, nanoTime.getAsLong()));
            }
            if (entry.removalPending || isOnOtherDisplay(task, displayId) || tokenChanged) removeSource(displayId);
        }
        for (Integer displayId : new ArrayList<>(pending.keySet())) {
            Target target = pending.get(displayId);
            if (target == null) continue; // A platform error can clear pending installations.
            boolean expired = nanoTime.getAsLong() - target.startedNs >= TOKEN_WAIT_NS;
            if (expired) log("EXPIRED", displayId, target.taskId, "");
            if (expired || applyTarget(displayId, target, findTask(tasks, target.taskId))) {
                pending.remove(displayId);
            }
        }
    }

    synchronized void reconcile(int displayId, int taskId, int width) {
        if (!canInstall(displayId) || taskId <= 0 || width <= 0) return;
        Object task = findTask(readTasks.get(), taskId);
        // A stale launch acknowledgement for another display cannot replace the current target.
        if (isOnOtherDisplay(task, displayId)) return;
        Target target = pending.get(displayId);
        boolean newTarget = target == null || target.taskId != taskId;
        if (newTarget) target = new Target(taskId, width, nanoTime.getAsLong());
        target.width = width;
        if (applyTarget(displayId, target, task)) {
            pending.remove(displayId);
        } else {
            pending.put(displayId, target);
            if (newTarget) log("DEFERRED", displayId, taskId, "");
        }
    }

    private boolean canInstall(int displayId) {
        return !unsupported && displayId > 0 && canAttach.test(displayId);
    }

    /** Returns false only while the verified task token or old-source cleanup is pending. */
    private boolean applyTarget(int displayId, Target target, Object task) {
        if (!canInstall(displayId) || isOnOtherDisplay(task, displayId)) return true;
        if (readDisplayId(task) != displayId) return false;
        Object token = TaskApiAdapter.readObjField(task, "token");
        if (token == null) return false;

        Entry entry = entries.get(displayId);
        if (entry != null && (entry.removalPending || !entry.matches(target.taskId, token))) {
            if (!removeSource(displayId)) return false;
            entry = null;
        }
        // Width is only a fast path after ownership has been confirmed.
        if (entry != null && entry.width == target.width) return true;
        submitSource(displayId, target, token, entry);
        return true;
    }

    private void submitSource(int displayId, Target target, Object token, Entry existing) {
        if (!canInstall(displayId)) return;
        try {
            Entry entry = existing != null ? existing : new Entry(target.taskId, token, newSource.get());
            entry.source.submit(token, target.width);
            entry.width = target.width;
            entries.put(displayId, entry);
            log("SUBMITTED", displayId, target.taskId, " width=" + target.width);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            unsupported = true;
            pending.clear();
            log("UNAVAILABLE", displayId, target.taskId, " error=" + failure.getClass().getSimpleName());
        }
    }

    synchronized void resize(int displayId, int width) {
        Target target = pending.get(displayId);
        if (target != null) {
            target.width = width;
            return; // A later task observation will use the newest geometry, not the old task.
        }
        Entry entry = entries.get(displayId);
        if (entry != null && !entry.removalPending) reconcile(displayId, entry.taskId, width);
    }

    synchronized void detach(int displayId) {
        pending.remove(displayId);
        removeSource(displayId);
    }

    private boolean removeSource(int displayId) {
        Entry entry = entries.get(displayId);
        if (entry == null) return true;
        long now = nanoTime.getAsLong();
        if (entry.removalPending && now - entry.lastRemovalNs < REMOVE_RETRY_NS) return false;
        entry.lastRemovalNs = now;
        try {
            // Use the original token AND source owner even when the task has moved.
            entry.source.remove(entry.taskToken);
            entries.remove(displayId);
            log("REMOVED", displayId, entry.taskId, "");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            entry.removalPending = true;
            log("REMOVE_WARN", displayId, entry.taskId, " error=" + failure.getClass().getSimpleName());
            return false;
        }
    }

    synchronized void retryFailedDetach(int displayId) {
        Entry entry = entries.get(displayId);
        if (entry != null && entry.removalPending) removeSource(displayId);
    }

    synchronized void detachAll() {
        pending.clear();
        for (Integer displayId : new ArrayList<>(entries.keySet())) removeSource(displayId);
    }

    private static Object findTask(List<?> tasks, int taskId) {
        if (tasks == null) return null;
        for (Object task : tasks) {
            if (TaskApiAdapter.extractTaskId(task) == taskId) return task;
        }
        return null;
    }

    private static int readDisplayId(Object task) {
        return TaskApiAdapter.readIntField(task, "displayId", -1);
    }

    private static boolean isOnOtherDisplay(Object task, int displayId) {
        int observed = readDisplayId(task);
        return observed >= 0 && observed != displayId;
    }

    private static void log(String result, int displayId, int taskId, String detail) {
        System.out.println("OPALDESK_TASK_INSET_" + result + " displayId=" + displayId + " taskId=" + taskId + detail);
    }
}
