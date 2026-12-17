package io.github.lengsukq.opaldesk.daemon.config;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.IntRect;

import java.util.LinkedHashMap;
import java.util.Map;

import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.BOUNDS_DEBOUNCE_MS;
import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.BOUNDS_MIN_WRITE_NS;
import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.PackagePolicy;
import static io.github.lengsukq.opaldesk.daemon.config.DaemonConfig.SavedWindowBounds;

final class WindowProfileSettings {
    private WindowProfileSettings() {}

    static void setGlobalCustomDpi(DaemonConfig self, int dpi) {
        synchronized (self.lock) {
            if (dpi <= 0) {
                self.globalCustomDpi = 0;
            } else {
                self.globalCustomDpi = DisplayGeometryUtil.clampDpi(dpi);
            }
        }
        self.saveMainConf();
    }

    static int getAppCustomDpi(DaemonConfig self, String pkg) {
        if (!PackagePolicy.isValidPackageName(pkg)) return 0;
        synchronized (self.lock) {
            Integer v = self.appCustomDpis.get(pkg);
            return (v != null && v >= DisplayGeometryUtil.MIN_DPI && v <= DisplayGeometryUtil.MAX_DPI) ? v : 0;
        }
    }

    static int resolveEffectiveCustomDpi(DaemonConfig self, String pkg) {
        synchronized (self.lock) {
            if (PackagePolicy.isValidPackageName(pkg)) {
                Integer perApp = self.appCustomDpis.get(pkg);
                if (perApp != null && io.github.lengsukq.opaldesk.input.DisplayTuningBounds.isAppScalePercent(perApp)) return 0;
                if (perApp != null && perApp >= DisplayGeometryUtil.MIN_DPI && perApp <= DisplayGeometryUtil.MAX_DPI) {
                    return perApp;
                }
            }
            return (self.globalCustomDpi >= DisplayGeometryUtil.MIN_DPI && self.globalCustomDpi <= DisplayGeometryUtil.MAX_DPI)
                    ? self.globalCustomDpi : 0;
        }
    }

    static void setAppCustomDpi(DaemonConfig self, String pkg, int dpi) {
        if (!PackagePolicy.isValidPackageName(pkg)) return;
        dpi = io.github.lengsukq.opaldesk.input.DisplayTuningBounds.normalizeAppDisplayPreference(dpi);
        synchronized (self.lock) {
            if (dpi <= 0) {
                self.appCustomDpis.remove(pkg);
            } else if (self.appCustomDpis.size() < 512 || self.appCustomDpis.containsKey(pkg)) {
                self.appCustomDpis.put(pkg, dpi);
            }
        }
        self.profileStore.saveAppCustomDpis(self.appCustomDpis);
    }

    static void replaceAllAppCustomDpis(DaemonConfig self, Map<String, Integer> nextMap) {
        synchronized (self.lock) {
            self.appCustomDpis.clear();
            if (nextMap != null) {
                for (Map.Entry<String, Integer> e : nextMap.entrySet()) {
                    if (self.appCustomDpis.size() >= 512) break;
                    String pkg = e.getKey();
                    Integer v = e.getValue();
                    if (PackagePolicy.isValidPackageName(pkg) && v != null &&
                            io.github.lengsukq.opaldesk.input.DisplayTuningBounds.normalizeAppDisplayPreference(v) > 0) {
                        self.appCustomDpis.put(pkg, v);
                    }
                }
            }
        }
        self.profileStore.saveAppCustomDpis(self.appCustomDpis);
    }

    static boolean isValidWindowBoundsKey(String key) {
        if (key == null || key.length() > 250) return false;
        int separator = key.indexOf('#');
        if (separator < 0) return PackagePolicy.isValidPackageName(key);
        return PackagePolicy.isValidPackageName(key.substring(0, separator))
                && key.substring(separator).matches("(?:#u[1-9][0-9]{0,8})?(?:#w[1-9][0-9]{0,3})?");
    }

    static boolean isValidAppRenderResolution(int width, int height) {
        return width >= 240 && height >= 200 && width <= DisplayGeometryUtil.MAX_WINDOW_EDGE_PX
                && height <= DisplayGeometryUtil.MAX_WINDOW_EDGE_PX && (width & 1) == 0 && (height & 1) == 0
                && (long) width * height <= DisplayGeometryUtil.MAX_SUPERSAMPLED_PIXELS;
    }

    static boolean setAppRenderResolution(DaemonConfig self, String pkg, int width, int height) {
        if (!PackagePolicy.isValidPackageName(pkg)) return false;
        boolean reset = width == 0 && height == 0;
        if (!reset && !isValidAppRenderResolution(width, height)) return false;
        synchronized (self.ioLock) {
            Map<String, int[]> next;
            synchronized (self.lock) {
                int[] previous = self.appRenderResolutions.get(pkg);
                if (reset && previous == null) return true;
                if (!reset && previous != null && previous[0] == width && previous[1] == height) return true;
                if (!reset && previous == null && self.appRenderResolutions.size() >= 512) return false;
                next = new LinkedHashMap<>(self.appRenderResolutions);
                if (reset) next.remove(pkg);
                else next.put(pkg, new int[]{width, height});
            }
            if (!self.profileStore.saveAppRenderResolutions(next)) return false;
            synchronized (self.lock) {
                self.appRenderResolutions.clear();
                self.appRenderResolutions.putAll(next);
            }
            return true;
        }
    }

    static void rememberWindowBounds(DaemonConfig self, String pkg, IntRect frame, int curCanvasW, int curCanvasH,
            String presentation, boolean userAdjusted) {
        if (!isValidWindowBoundsKey(pkg) || frame == null || frame.isEmpty()) return;
        SavedWindowBounds bounds = SavedWindowBounds.fromCanvasRect(frame, curCanvasW, curCanvasH, presentation, userAdjusted);
        if (bounds == null) return;
        boolean writeNow;
        synchronized (self.lock) {
            if (bounds.equals(self.appWindowBounds.get(pkg))) return;
            if (self.appWindowBounds.size() >= 512 && !self.appWindowBounds.containsKey(pkg)) return;
            self.appWindowBounds.put(pkg, bounds);
            long now = System.nanoTime();
            writeNow = self.lastBoundsWriteNs == Long.MIN_VALUE || now - self.lastBoundsWriteNs >= BOUNDS_MIN_WRITE_NS;
            long generation = ++self.boundsWriteGeneration;
            if (self.pendingBoundsWrite != null) self.pendingBoundsWrite.cancel(false);
            self.pendingBoundsWrite = null;
            if (writeNow) {
                self.lastBoundsWriteNs = now;
            } else {
                if (self.boundsWriter == null) {
                    java.util.concurrent.ScheduledThreadPoolExecutor writer = new java.util.concurrent.ScheduledThreadPoolExecutor(1, r -> {
                        Thread t = new Thread(r, "OpalBoundsWriter"); t.setDaemon(true); return t;
                    });
                    writer.setRemoveOnCancelPolicy(true);
                    self.boundsWriter = writer;
                }
                long remainingMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
                        BOUNDS_MIN_WRITE_NS - (now - self.lastBoundsWriteNs));
                self.pendingBoundsWrite = self.boundsWriter.schedule(() -> {
                    synchronized (self.lock) {
                        if (generation != self.boundsWriteGeneration) return;
                        self.pendingBoundsWrite = null;
                        self.lastBoundsWriteNs = System.nanoTime();
                    }
                    // WindowProfileStore serializes I/O and reads the current map, never a stale snapshot.
                    self.profileStore.saveAppWindowBounds(self.appWindowBounds);
                }, Math.max(BOUNDS_DEBOUNCE_MS, remainingMs), java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        }
        if (writeNow) self.profileStore.saveAppWindowBounds(self.appWindowBounds);
    }

    static void flushPendingWindowBounds(DaemonConfig self) {
        synchronized (self.lock) {
            ++self.boundsWriteGeneration;
            if (self.pendingBoundsWrite != null) self.pendingBoundsWrite.cancel(false);
            self.pendingBoundsWrite = null;
            self.lastBoundsWriteNs = System.nanoTime();
        }
        self.profileStore.saveAppWindowBounds(self.appWindowBounds);
    }

    static void mergeWindowBounds(DaemonConfig self, Map<String, SavedWindowBounds> nextMap) {
        if (nextMap == null || nextMap.isEmpty()) return;
        synchronized (self.lock) {
            for (Map.Entry<String, SavedWindowBounds> e : nextMap.entrySet()) {
                if (isValidWindowBoundsKey(e.getKey()) && e.getValue() != null
                        && (self.appWindowBounds.size() < 512 || self.appWindowBounds.containsKey(e.getKey()))) {
                    self.appWindowBounds.put(e.getKey(), e.getValue());
                }
            }
        }
        self.flushPendingWindowBounds();
    }

    static void replaceAllWindowBounds(DaemonConfig self, Map<String, SavedWindowBounds> nextMap) {
        synchronized (self.lock) {
            self.appWindowBounds.clear();
            if (nextMap != null) {
                for (Map.Entry<String, SavedWindowBounds> e : nextMap.entrySet()) {
                    if (self.appWindowBounds.size() >= 512) break;
                    if (isValidWindowBoundsKey(e.getKey()) && e.getValue() != null) {
                        self.appWindowBounds.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        self.flushPendingWindowBounds();
    }

}
