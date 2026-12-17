package io.github.lengsukq.opaldesk.daemon.audio;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionAacCaptureTest {
    private static final class Listener implements AudioStreamCapturer.AudioListener {
        final List<Boolean> states = new ArrayList<>();
        int callbacks;
        public void onAudioConfig(int sampleRate, int channels, byte[] asc, long pts) { callbacks++; }
        public void onAudioFrame(byte[] data, long pts) { callbacks++; }
        public void onAudioStateChanged(boolean active) { states.add(active); }
    }

    @Test public void appOnlyAacRejectsFailedRegistrationAndDirectDeviceRequests() {
        Listener listener = new Listener();
        var capture = AudioStreamCapturer.forAppOnlyAac(null, listener);
        assertFalse(capture.permitsRemoteSubmix(true));
        assertFalse(capture.permitsRemoteSubmix(false));
        // No Context means no AudioPolicy. Neither path may open a device-wide source.
        assertFalse(capture.start(true, List.of(12345)));
        assertFalse(capture.start());
        assertFalse(capture.isActive());
        assertEquals(List.of(false, false), listener.states);
        assertEquals(0, listener.callbacks);
    }

    @Test public void failedUidRebuildStopsWithoutFallbackOrSuccessfulRestart() throws Exception {
        Listener listener = new Listener();
        var capture = AudioStreamCapturer.forAppOnlyAac(null, listener);
        // Simulate an active split capture on an OS without updateMixingRules. No actual
        // recorder or encoder is required to take the real policy rebuild path.
        var access = java.lang.invoke.MethodHandles.privateLookupIn(AudioStreamCapturer.class,
                java.lang.invoke.MethodHandles.lookup());
        for (String name : List.of("running", "active", "splitModeRequested", "splitPolicyActive"))
            access.findVarHandle(AudioStreamCapturer.class, name, boolean.class).set(capture, true);
        for (String name : List.of("registeredSplitPolicy", "registeredSplitMix"))
            access.findVarHandle(AudioStreamCapturer.class, name, Object.class).set(capture, new Object());
        assertTrue(capture.isSplitPolicyActive());
        assertFalse(capture.start(true, List.of(23456)));
        assertFalse(capture.permitsRemoteSubmix(true));
        assertFalse(capture.isActive());
        assertEquals(List.of(false), listener.states);
        assertEquals(0, listener.callbacks);
    }

    @Test public void normalOpalCastKeepsItsFallbackAndPcmNeedsExplicitDeviceGrant() {
        var normal = new AudioStreamCapturer(null, new Listener());
        assertTrue(normal.permitsRemoteSubmix(true));
        assertTrue(normal.permitsRemoteSubmix(false));
        var pcm = AudioStreamCapturer.forPcm(null, new AudioStreamCapturer.PcmListener() {
            public void onPcm(byte[] data, int length) {}
            public void onAudioStateChanged(boolean active) {}
        });
        assertFalse(pcm.permitsRemoteSubmix(true));
        assertTrue(pcm.permitsRemoteSubmix(false));
    }
}
