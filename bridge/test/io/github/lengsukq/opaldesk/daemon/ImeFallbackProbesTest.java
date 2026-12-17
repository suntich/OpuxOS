package io.github.lengsukq.opaldesk.daemon;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import static org.junit.Assert.*;

public class ImeFallbackProbesTest {
    private final List<Long> delays = new ArrayList<>();
    private final Queue<Runnable> timers = new ArrayDeque<>();
    private final Queue<Runnable> work = new ArrayDeque<>();
    private int reads;
    private boolean bridgeActive;
    private final ImeFallbackProbes probes = new ImeFallbackProbes((action, delay) -> {
        delays.add(delay);
        timers.add(action);
    }, work::add, () -> {
        reads++;
        return bridgeActive;
    });

    private void drain() {
        while (!timers.isEmpty()) timers.remove().run();
        while (!work.isEmpty()) work.remove().run();
    }

    @Test public void settingsReadOnlyRunsOnWorkerAndRetriesKeepTheirDeadlines() {
        List<Long> attempts = new ArrayList<>();
        probes.schedule(attempts::add);
        assertEquals(List.of(110L, 260L, 480L, 800L), delays);
        timers.remove().run();
        assertEquals(0, reads);
        drain();
        assertEquals(4, reads);
        assertEquals(4, attempts.size());
        assertEquals(1, attempts.stream().distinct().count());
    }

    @Test public void rapidTapsSkipStaleTimersAndAlreadyQueuedReads() {
        for (int i = 0; i < 10; i++) {
            probes.schedule(gen -> fail("stale tap"));
        }
        while (!timers.isEmpty()) timers.remove().run();
        assertEquals(4, work.size());
        probes.schedule(gen -> assertTrue(probes.finish(gen)));
        drain();
        assertEquals(1, reads);
    }

    @Test public void bridgeImeStopsRetriesBeforeAnyDump() {
        bridgeActive = true;
        probes.schedule(gen -> fail("bridge IME must not invoke fallback"));
        drain();
        assertEquals(1, reads);
    }

    @Test public void supersededProbeCannotConsumeNewerTap() {
        probes.schedule(old -> {
            probes.schedule(next -> assertTrue(probes.finish(next)));
            assertFalse(probes.finish(old));
        });
        drain();
        drain();
        assertEquals(2, reads);
    }
}
