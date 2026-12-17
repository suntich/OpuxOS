package io.github.lengsukq.opaldesk.daemon.platform;

import android.content.ComponentName;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import static io.github.lengsukq.opaldesk.daemon.platform.TaskApiAdapter.*;

/** Bounded asynchronous display diagnostics and host task configuration watches. */
final class TaskDisplayDiagnostics {
    private final Supplier<List<?>> tasks;
    private final java.util.Map<String, Long> hostConfigWatches = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> hostConfigLast = new java.util.HashMap<>();
    private final java.util.Map<String, Integer> hostConfigCounts = new java.util.HashMap<>();
    private final java.util.Map<Integer, java.util.concurrent.ScheduledFuture<?>> displaySamples = new java.util.HashMap<>();
    private final java.util.Map<Integer, Long> displaySampleGenerations = new java.util.HashMap<>();
    private long nextDisplaySampleGeneration;
    private final java.util.concurrent.ScheduledThreadPoolExecutor displayDiagnosticExec =
            new java.util.concurrent.ScheduledThreadPoolExecutor(1, r -> {
                Thread t = new Thread(r, "OpalDisplayDiag");
                t.setDaemon(true);
                return t;
            });
    private static final long HOST_CONFIG_WATCH_MS = 120_000L;

    TaskDisplayDiagnostics(Supplier<List<?>> tasks) {
        this.tasks = tasks;
        displayDiagnosticExec.setRemoveOnCancelPolicy(true);
    }

    /** One bounded task query per debounced stack event, not a per-frame poll. */
    public void dispatchAppOrientations(java.util.Map<Integer, Integer> requests,
            io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine compositor) {
        List<?> tasks = this.tasks.get();
        if (tasks == null) {
            if (!requests.isEmpty()) System.out.println("OPALDESK_DISPLAY_DIAG orientation taskInfo=unavailable requests=" + requests);
            return;
        }
        Set<Integer> observed = new HashSet<>();
        for (Object t : tasks) {
            int displayId = readIntField(t, "displayId", -1);
            int taskId = extractTaskId(t);
            Integer requested = requests.get(taskId);
            if (requested != null) observed.add(taskId);
            if (displayId <= 0 || taskId <= 0 || !readBooleanField(t, "isVisible", true)) {
                if (requested != null) logOrientation(t, requested, false, "host_or_not_visible");
                continue;
            }
            Object top = readObjField(t, "topActivity");
            if (!(top instanceof ComponentName)) {
                if (requested != null) logOrientation(t, requested, false, "activity_unavailable");
                continue;
            }
            String key = ((ComponentName) top).flattenToShortString();
            Object info = readObjField(t, "topActivityInfo");
            if (requested != null) {
                boolean applied = compositor.onAppOrientationRequested(taskId, displayId, key, requested, true);
                logOrientation(t, requested, applied, "compositor");
            } else if (info instanceof android.content.pm.ActivityInfo) {
                compositor.onAppOrientationRequested(taskId, displayId, key,
                        ((android.content.pm.ActivityInfo) info).screenOrientation, false);
            }
        }
        for (Integer id : requests.keySet()) {
            if (!observed.contains(id)) System.out.println("OPALDESK_DISPLAY_DIAG orientation tid=" + id
                    + " request=" + requests.get(id) + " actualDisplay=unknown accepted=false");
        }
    }

    private static void logOrientation(Object task, int request, boolean accepted, String reason) {
        System.out.println("OPALDESK_DISPLAY_DIAG orientation request=" + request + " accepted=" + accepted
                + " reason=" + reason + " " + describeTaskConfiguration(task));
    }

    /** Coalesce rapid resize requests; read TaskInfo off the rendering/resize path. */
    public void scheduleDisplayConfigSample(int displayId, String reason) {
        if (displayId <= 0) return;
        synchronized (displaySamples) {
            java.util.concurrent.ScheduledFuture<?> old = displaySamples.remove(displayId);
            if (old != null) old.cancel(false);
            if (displaySamples.size() >= 32 || displayDiagnosticExec.isShutdown()) return;
            long generation = ++nextDisplaySampleGeneration;
            displaySampleGenerations.put(displayId, generation);
            displaySamples.put(displayId, displayDiagnosticExec.schedule(() -> {
                synchronized (displaySamples) {
                    if (!java.util.Objects.equals(displaySampleGenerations.get(displayId), generation)) return;
                    displaySamples.remove(displayId);
                    displaySampleGenerations.remove(displayId);
                }
                logDisplayTaskConfigurations(displayId, reason);
            }, 250L, java.util.concurrent.TimeUnit.MILLISECONDS));
        }
    }

    public void logDisplayTaskConfigurations(int displayId, String reason) {
        try {
            List<?> tasks = this.tasks.get();
            int found = 0;
            if (tasks != null) for (Object task : tasks) {
                if (readIntField(task, "displayId", -1) != displayId) continue;
                System.out.println("OPALDESK_DISPLAY_DIAG stage=" + reason + " " + describeTaskConfiguration(task));
                if (++found >= 4) break;
            }
            if (found == 0) System.out.println("OPALDESK_DISPLAY_DIAG stage=" + reason
                    + " display=" + displayId + " taskInfo=" + (tasks == null ? "unavailable" : "not_found"));
        } catch (RuntimeException e) {
            System.out.println("OPALDESK_DISPLAY_DIAG stage=" + reason + " display=" + displayId + " taskInfo=unavailable");
        }
    }

    public void logTaskBeforeLaunch(int taskId, String pkg, int userId) {
        if (taskId <= 0) return;
        try {
            List<?> tasks = this.tasks.get();
            if (tasks != null) for (Object task : tasks) {
                if (extractTaskId(task) == taskId && pkg.equals(extractTaskPkg(task)) && extractTaskUserId(task) == userId) {
                    System.out.println("OPALDESK_DISPLAY_DIAG stage=before_launch " + describeTaskConfiguration(task));
                    return;
                }
            }
            System.out.println("OPALDESK_DISPLAY_DIAG stage=before_launch tid=" + taskId + " taskInfo=unavailable");
        } catch (RuntimeException ignored) {}
    }

    public void shutdownDisplayDiagnostics() {
        synchronized (displaySamples) {
            displayDiagnosticExec.shutdownNow();
            displaySamples.clear();
            displaySampleGenerations.clear();
        }
    }

    /** TaskInfo is a server-side snapshot, not proof of the Activity's Resources configuration. */
    public void logHostTaskConfiguration(int taskId, String pkg, int userId) {
        List<?> running = this.tasks.get();
        if (running == null) return;
        for (Object task : running) {
            if (extractTaskId(task) != taskId || readIntField(task, "displayId", -1) != 0
                    || !pkg.equals(extractTaskPkg(task)) || extractTaskUserId(task) != userId) continue;
            logHostConfiguration(task, "migrated");
            return;
        }
        System.out.println("OPALDESK_HOST_TASK_CONFIG_UNVERIFIED tid=" + taskId);
        watchHostTaskAfterClose(pkg, userId);
    }

    private static String hostWatchKey(String pkg, int userId) { return userId + ":" + pkg; }

    public void watchHostTaskAfterClose(String pkg, int userId) {
        if (pkg == null || pkg.isEmpty()) return;
        synchronized (hostConfigWatches) {
            if (hostConfigWatches.size() >= 64) {
                String oldest = hostConfigWatches.keySet().iterator().next();
                hostConfigWatches.remove(oldest);
                hostConfigLast.remove(oldest);
                hostConfigCounts.remove(oldest);
            }
            String key = hostWatchKey(pkg, userId);
            hostConfigWatches.put(key, android.os.SystemClock.uptimeMillis() + HOST_CONFIG_WATCH_MS);
            hostConfigLast.remove(key);
            hostConfigCounts.remove(key);
        }
    }

    /** Only inspect previously managed packages, at most four distinct visible host configurations. */
    public void logWatchedHostTasks() {
        synchronized (hostConfigWatches) {
            long now = android.os.SystemClock.uptimeMillis();
            hostConfigWatches.entrySet().removeIf(e -> e.getValue() <= now);
            hostConfigLast.keySet().retainAll(hostConfigWatches.keySet());
            hostConfigCounts.keySet().retainAll(hostConfigWatches.keySet());
            if (hostConfigWatches.isEmpty()) return;
        }
        List<?> tasks = this.tasks.get();
        if (tasks == null) return;
        for (Object task : tasks) {
            if (readIntField(task, "displayId", -1) != 0 || !isTaskVisibleAndActive(task, false)) continue;
            String key = hostWatchKey(extractTaskPkg(task), extractTaskUserId(task));
            synchronized (hostConfigWatches) {
                if (!hostConfigWatches.containsKey(key) || hostConfigCounts.getOrDefault(key, 0) >= 4) continue;
            }
            String signature = describeTaskConfiguration(task);
            synchronized (hostConfigWatches) {
                if (!hostConfigWatches.containsKey(key) || signature.equals(hostConfigLast.get(key))) continue;
                int count = hostConfigCounts.getOrDefault(key, 0);
                if (count >= 4) continue;
                hostConfigLast.put(key, signature);
                hostConfigCounts.put(key, count + 1);
            }
            System.out.println("OPALDESK_HOST_TASK_CONFIG reason=reopened " + signature);
        }
    }

    private static void logHostConfiguration(Object task, String reason) {
        System.out.println("OPALDESK_HOST_TASK_CONFIG reason=" + reason + " " + describeTaskConfiguration(task));
    }

    static String describeTaskConfiguration(Object task) {
        try {
            return describeTaskConfigurationUnchecked(task);
        } catch (RuntimeException ignored) {
            return "source=TaskInfo activityResources=unavailable configuration=unavailable";
        }
    }

    private static String describeTaskConfigurationUnchecked(Object task) {
        Object cfg = readObjField(task, "configuration");
        Object window = readObjField(cfg, "windowConfiguration");
        Object compat = readObjField(task, "appCompatTaskInfo");
        return "source=TaskInfo activityResources=unavailable tid=" + extractTaskId(task)
                + " pkg=" + extractTaskPkg(task) + " user=" + extractTaskUserId(task)
                + " display=" + readIntField(task, "displayId", -1)
                + " visible=" + readObjField(task, "isVisible")
                + " visibleRequested=" + readObjField(task, "isVisibleRequested")
                + " focused=" + readObjField(task, "isFocused")
                + " running=" + readObjField(task, "isRunning")
                + " activities=" + readIntField(task, "numActivities", -1)
                + " topActivity=" + readObjField(task, "topActivity")
                + " baseActivity=" + readObjField(task, "baseActivity")
                + " dpi=" + readIntField(cfg, "densityDpi", -1)
                + " dp=" + readIntField(cfg, "screenWidthDp", -1) + "x" + readIntField(cfg, "screenHeightDp", -1)
                + " smallestDp=" + readIntField(cfg, "smallestScreenWidthDp", -1)
                + " fontScale=" + readObjField(cfg, "fontScale")
                + " orientation=" + readIntField(cfg, "orientation", -1)
                + " bounds=" + callDiagnosticGetter(window, "getBounds")
                + " appBounds=" + callDiagnosticGetter(window, "getAppBounds")
                + " windowMode=" + callDiagnosticGetter(window, "getWindowingMode")
                + " sizeCompat=" + diagnosticCompatField(task, compat, "topActivityInSizeCompat")
                + " letterboxed=" + diagnosticCompatField(task, compat, "topActivityBoundsLetterboxed")
                + " compatScale=" + diagnosticCompatField(task, compat, "topActivitySizeCompatScale")
                + " compatReason=" + TaskLaunchPolicy.describeCleanLaunchReason(task);
    }

    private static Object callDiagnosticGetter(Object target, String method) {
        if (target == null) return "unavailable";
        try { return target.getClass().getMethod(method).invoke(target); }
        catch (ReflectiveOperationException | RuntimeException ignored) { return "unavailable"; }
    }

    private static Object diagnosticCompatField(Object task, Object compat, String name) {
        Object value = readObjField(compat, name);
        if (value == null) value = readObjField(task, name);
        return value != null ? value : "unavailable";
    }
}
