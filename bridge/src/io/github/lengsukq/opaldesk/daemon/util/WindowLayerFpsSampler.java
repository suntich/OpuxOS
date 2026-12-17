package io.github.lengsukq.opaldesk.daemon.util;

import java.util.TreeSet;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * On-demand, globally rate-limited application layer sampling. Never invokes a
 * subprocess on a Binder/render/input thread and never polls without a HUD request.
 */
public final class WindowLayerFpsSampler {
    private static final java.util.regex.Pattern TASK_FIELD =
            java.util.regex.Pattern.compile("\\s+t(\\d+)(?=[\\s}])");
    private static final long PERIOD_NS = TimeUnit.SECONDS.toNanos(2);
    private static final long FRESH_NS = TimeUnit.SECONDS.toNanos(4);
    private static final long WINDOW_NS = TimeUnit.MILLISECONDS.toNanos(1500);
    private final Executor worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalLayerFps");
        t.setDaemon(true);
        return t;
    });
    private boolean busy;
    private long nextAt;
    private String key = "";
    private float value = -1f;
    private long sampledAt;

    public synchronized float request(int windowId, int taskId, int displayId, long generation, String pkg) {
        if (taskId <= 0 || displayId <= 0) return -1f;
        final String target = windowId + ":" + taskId + ":" + displayId + ":" + generation;
        long now = System.nanoTime();
        float cached = target.equals(key) && now - sampledAt <= FRESH_NS ? value : -1f;
        if (!busy && (nextAt == 0 || now - nextAt >= 0)) {
            busy = true;
            nextAt = now + PERIOD_NS;
            worker.execute(() -> {
                float result = -1f;
                try {
                    result = sample(taskId, pkg);
                } catch (RuntimeException ignored) {
                    // Missing/denied SurfaceFlinger metrics are not zero FPS.
                } finally {
                    synchronized (WindowLayerFpsSampler.this) {
                        key = target;
                        value = result;
                        sampledAt = System.nanoTime();
                        busy = false;
                    }
                }
            });
        }
        return cached;
    }

    private static float sample(int taskId, String pkg) {
        ShellCommand.Result list = ShellCommand.runWithTimeout(500L, "dumpsys", "SurfaceFlinger", "--list");
        if (!list.isSuccess()) return -1f;
        String layer = selectLayer(list.output, taskId, pkg);
        if (layer == null) return -1f;
        ShellCommand.Result latency = ShellCommand.runWithTimeout(500L,
                "dumpsys", "SurfaceFlinger", "--latency", layer);
        return latency.isSuccess() ? parseLatency(latency.output, System.nanoTime()) : -1f;
    }

    // SurfaceView buffers are useful for games, but only if the listing links the
    // package unambiguously to the requested task. Otherwise never guess an app instance.
    static String selectLayer(String listing, int taskId, String pkg) {
        if (listing == null || taskId <= 0) return null;
        String prefix = "Task=" + taskId + "#";
        String taskLayer = null;
        boolean duplicateTaskLayer = false;
        boolean verifiedActivity = false, otherActivity = false;
        String appLayer = null;
        int bestRank = 0;
        boolean ambiguous = false;
        String component = pkg == null || pkg.isEmpty() ? null : pkg + "/";
        String activityComponent = " " + component;
        String surfaceComponent = "SurfaceView[" + component;
        for (String row : listing.split("\\r?\\n")) {
            String name = row.trim();
            if (name.startsWith(prefix)) {
                if (taskLayer != null && !taskLayer.equals(name)) duplicateTaskLayer = true;
                taskLayer = name;
            }
            if (component == null) continue;
            if (name.startsWith("ActivityRecord{")) {
                if (!name.contains(activityComponent)) continue;
                java.util.regex.Matcher token = TASK_FIELD.matcher(name);
                if (token.find() && Integer.toString(taskId).equals(token.group(1))) verifiedActivity = true;
                else otherActivity = true;
                continue;
            }
            // Match the component at its field boundary, never by package suffix.
            int rank = name.startsWith(surfaceComponent) ? (name.contains("(BLAST)") ? 3 : 2)
                    : name.startsWith(component) ? 1 : 0;
            if (rank > bestRank) {
                bestRank = rank;
                appLayer = name;
                ambiguous = false;
            } else if (rank > 0 && rank == bestRank && !name.equals(appLayer)) {
                ambiguous = true;
            }
        }
        if (verifiedActivity && !otherActivity && !ambiguous && appLayer != null) return appLayer;
        return duplicateTaskLayer ? null : taskLayer;
    }

    static float parseLatency(String output, long nowNs) {
        if (output == null || nowNs <= 0) return -1f;
        TreeSet<Long> times = new TreeSet<>();
        boolean header = false;
        for (String line : output.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (!header) {
                header = true;
                continue;
            }
            String[] columns = trimmed.split("\\s+");
            if (columns.length < 3) continue;
            try {
                long present = Long.parseLong(columns[1]);
                if (present > 0 && present != Long.MAX_VALUE && present <= nowNs
                        && nowNs - present <= WINDOW_NS) times.add(present);
            } catch (NumberFormatException ignored) {}
        }
        if (times.size() < 3 || nowNs - times.last() > TimeUnit.MILLISECONDS.toNanos(500)) return -1f;
        long span = times.last() - times.first();
        if (span <= 0) return -1f;
        double fps = (times.size() - 1) * 1_000_000_000.0 / span;
        return fps >= 1 && fps <= 240 ? (float) fps : -1f;
    }
}
