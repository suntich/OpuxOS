package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ExternalMouseRouterDebounceTest {

    @Test
    public void temporaryMouseTargetRestoresSavedPreferenceAndIgnoresStaleTimeout() throws Exception {
        File tmpDir = Files.createTempDirectory("opal_input_rescue_test").toFile();
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir, "v2.conf"));
        List<Runnable> tasks = new ArrayList<>();
        ExternalMouseRouter.DelayScheduler scheduler = new ExternalMouseRouter.DelayScheduler() {
            @Override public void postDelayed(Runnable task, long delayMs) { tasks.add(task); }
            @Override public void removeCallbacks(Runnable task) { tasks.remove(task); }
        };
        ExternalMouseEventSynthesizer synth = new ExternalMouseEventSynthesizer(null) {
            @Override boolean isReady() { return true; }
            @Override String getDisplayUniqueId(int displayId) { return "local:" + displayId; }
            @Override int getDisplayPhysicalPort(int displayId) { return displayId; }
            @Override int detectHardwareInputFlags() { return 0; }
            @Override CandidateScanResult scanCandidateDevices() {
                return new CandidateScanResult(new LinkedHashMap<>(), false);
            }
            @Override int getDisplayImePolicy(int displayId) { return BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY; }
            @Override boolean setDisplayImePolicy(int displayId, int policy) { return true; }
        };
        ExternalMouseRouter router = new ExternalMouseRouter(null, cfg, null, synth, scheduler);
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_EXTERNAL, 5);
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5, false);
        assertEquals(BridgeProtocol.MOUSE_TARGET_EXTERNAL, cfg.getMouseTargetMode());
        assertEquals(BridgeProtocol.MOUSE_TARGET_LOCAL, router.getEffectiveMouseTargetMode());
        Runnable stale = tasks.get(0);
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5, false);
        stale.run();
        assertEquals(BridgeProtocol.MOUSE_TARGET_LOCAL, router.getEffectiveMouseTargetMode());
        tasks.get(0).run();
        assertEquals(BridgeProtocol.MOUSE_TARGET_EXTERNAL, router.getEffectiveMouseTargetMode());
        assertEquals(BridgeProtocol.MOUSE_TARGET_EXTERNAL, cfg.getMouseTargetMode());
    }

    @Test
    public void debouncedPhysicalKeyboardDisconnectSuppressesTransientBlipAndHonorsSustainedDisconnect() throws Exception {
        File tmpDir = Files.createTempDirectory("opal_kbd_debounce_test").toFile();
        DaemonConfig cfg = new DaemonConfig(new File(tmpDir, "v2.conf"));
        AtomicInteger hwFlags = new AtomicInteger(1);
        List<String> policyCalls = new ArrayList<>();
        List<Boolean> kbdEvents = new ArrayList<>();
        List<Runnable> scheduledTasks = new ArrayList<>();
        List<Long> scheduledDelays = new ArrayList<>();

        ExternalMouseRouter.DelayScheduler fakeScheduler = new ExternalMouseRouter.DelayScheduler() {
            @Override
            public void postDelayed(Runnable task, long delayMs) {
                scheduledTasks.add(task);
                scheduledDelays.add(delayMs);
            }

            @Override
            public void removeCallbacks(Runnable task) {
                scheduledTasks.remove(task);
            }
        };

        ExternalMouseEventSynthesizer fakeSynth = new ExternalMouseEventSynthesizer(null) {
            @Override boolean isReady() { return true; }
            @Override String getDisplayUniqueId(int displayId) { return displayId == 5 ? "local:hdmi-5" : null; }
            @Override int getDisplayPhysicalPort(int displayId) { return displayId == 5 ? 1 : -1; }
            @Override int detectHardwareInputFlags() { return hwFlags.get(); }
            @Override CandidateScanResult scanCandidateDevices() {
                return new CandidateScanResult(new LinkedHashMap<>(), false);
            }
            @Override int getDisplayImePolicy(int displayId) { return BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY; }
            @Override boolean setDisplayImePolicy(int displayId, int policy) {
                policyCalls.add(displayId + ":" + policy);
                return true;
            }
        };

        ExternalMouseRouter router = new ExternalMouseRouter(null, cfg, null, fakeSynth, fakeScheduler);
        router.setPhysicalKeyboardListener(kbdEvents::add);
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_EXTERNAL, 5);

        assertTrue(router.hasPhysicalKeyboard());
        assertEquals(Collections.singletonList(true), kbdEvents);
        assertEquals(Collections.singletonList("5:" + BridgeProtocol.DISPLAY_IME_POLICY_LOCAL), policyCalls);

        // Brief disconnect (< 3s): schedules debounced task without flipping state or DisplayImePolicy
        hwFlags.set(0);
        router.refreshPhysicalKeyboardState(true);
        assertEquals(1, scheduledTasks.size());
        assertEquals(Long.valueOf(ExternalMouseRouter.PHYSICAL_KBD_DISCONNECT_DEBOUNCE_MS), scheduledDelays.get(0));
        assertTrue(router.hasPhysicalKeyboard());
        assertEquals(Collections.singletonList(true), kbdEvents);
        assertEquals(Collections.singletonList("5:" + BridgeProtocol.DISPLAY_IME_POLICY_LOCAL), policyCalls);

        // Reconnect before 3s elapses: cancels pending disconnect and avoids any IME flip churn
        Runnable staleTask = scheduledTasks.get(0);
        hwFlags.set(1);
        router.refreshPhysicalKeyboardState(true);
        assertTrue(scheduledTasks.isEmpty());
        staleTask.run();
        assertTrue(router.hasPhysicalKeyboard());
        assertEquals(Collections.singletonList(true), kbdEvents);
        assertEquals(1, policyCalls.size());

        // Sustained disconnect: state stays true until debounce fires, then flips once and restores policy
        hwFlags.set(0);
        router.refreshPhysicalKeyboardState(true);
        assertEquals(1, scheduledTasks.size());
        assertTrue(router.hasPhysicalKeyboard());

        scheduledTasks.get(0).run();
        assertFalse(router.hasPhysicalKeyboard());
        assertEquals(Arrays.asList(true, false), kbdEvents);
        assertEquals(Collections.singletonList("5:" + BridgeProtocol.DISPLAY_IME_POLICY_LOCAL), policyCalls);
    }
}
