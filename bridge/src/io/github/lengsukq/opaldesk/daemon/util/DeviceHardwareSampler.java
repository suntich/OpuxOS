package io.github.lengsukq.opaldesk.daemon.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Shared, rootless, on-demand hardware snapshot. Unreadable counters stay unknown. */
public final class DeviceHardwareSampler {
    private static final long PERIOD_NS = TimeUnit.SECONDS.toNanos(2);
    private static final long FRESH_NS = TimeUnit.SECONDS.toNanos(6);
    private final Executor worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalHardwareMetrics");
        t.setDaemon(true);
        return t;
    });
    private boolean busy;
    private long nextAt;
    private long sampledAt;
    private String snapshot = "{}";

    public synchronized String request() {
        long now = System.nanoTime();
        if (!busy && (nextAt == 0 || now - nextAt >= 0)) {
            busy = true;
            nextAt = now + PERIOD_NS;
            worker.execute(() -> {
                String result = "{}";
                try {
                    result = read(new File("/sys"));
                } catch (RuntimeException ignored) {
                    // Unsupported counters should not affect the desktop session.
                } finally {
                    synchronized (DeviceHardwareSampler.this) {
                        snapshot = result;
                        sampledAt = System.nanoTime();
                        busy = false;
                    }
                }
            });
        }
        return sampledAt != 0 && now - sampledAt <= FRESH_NS ? snapshot : "{}";
    }

    static String read(File sys) {
        SimpleJson.ObjectBuilder json = new SimpleJson.ObjectBuilder();
        SimpleJson.ArrayBuilder cores = new SimpleJson.ArrayBuilder();
        File cpuRoot = new File(sys, "devices/system/cpu");
        int lastCore = -1;
        for (int i = 0; i < 32; i++) {
            if (new File(cpuRoot, "cpu" + i).isDirectory()) lastCore = i;
        }
        for (int i = 0; i <= lastCore; i++) {
            File cpu = new File(cpuRoot, "cpu" + i);
            int mhz = khzToMhz(readLong(new File(cpu, "cpufreq/scaling_cur_freq")));
            cores.add(mhz);
        }
        json.putRaw("cpuMhz", cores.build());
        long gpuHz = readLong(new File(sys, "class/kgsl/kgsl-3d0/gpuclk"));
        if (gpuHz <= 0) gpuHz = readLong(new File(sys, "class/kgsl/kgsl-3d0/devfreq/cur_freq"));
        if (gpuHz <= 0) {
            File[] devfreq = new File(sys, "class/devfreq").listFiles();
            if (devfreq != null) for (File device : devfreq) {
                String name = device.getName().toLowerCase(Locale.ROOT);
                if (!name.contains("gpu") && !name.contains("kgsl") && !name.contains("mali")) continue;
                gpuHz = readLong(new File(device, "cur_freq"));
                if (gpuHz > 0) break;
            }
        }
        json.put("gpuMhz", hzToMhz(gpuHz));
        double cpu = Double.NaN, gpu = Double.NaN, ddr = Double.NaN, camera = Double.NaN;
        File[] thermal = new File(sys, "class/thermal").listFiles();
        if (thermal != null) for (File zone : thermal) {
            if (!zone.getName().startsWith("thermal_zone")) continue;
            String type = readLine(new File(zone, "type")).toLowerCase(Locale.ROOT);
            double temp = milliCelsius(readLong(new File(zone, "temp")));
            if (!Double.isFinite(temp)) continue;
            if (type.contains("cpu")) cpu = maxKnown(cpu, temp);
            else if (type.contains("gpu")) gpu = maxKnown(gpu, temp);
            else if (type.contains("ddr") || type.contains("dram")) ddr = maxKnown(ddr, temp);
            else if (type.contains("camera") || type.startsWith("cam_")) camera = maxKnown(camera, temp);
        }
        if (Double.isFinite(cpu)) json.put("cpuC", cpu);
        if (Double.isFinite(gpu)) json.put("gpuC", gpu);
        if (Double.isFinite(ddr)) json.put("ddrC", ddr);
        if (Double.isFinite(camera)) json.put("cameraC", camera);
        return json.build();
    }

    static int khzToMhz(long raw) { return hzToMhz(raw > 0 && raw <= 20_000_000L ? raw * 1000L : -1L); }
    static int hzToMhz(long raw) { return raw >= 1_000_000L && raw <= 20_000_000_000L ? (int) (raw / 1_000_000L) : -1; }
    static double milliCelsius(long raw) {
        if (raw < -30_000L || raw > 160_000L || raw == Long.MIN_VALUE) return Double.NaN;
        return raw / 1000.0;
    }
    private static double maxKnown(double old, double value) { return Double.isFinite(old) ? Math.max(old, value) : value; }
    private static long readLong(File file) {
        try { return Long.parseLong(readLine(file)); }
        catch (NumberFormatException ignored) { return Long.MIN_VALUE; }
    }
    private static String readLine(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (IOException | SecurityException ignored) { return ""; }
    }
}
