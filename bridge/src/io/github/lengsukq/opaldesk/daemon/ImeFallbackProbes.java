package io.github.lengsukq.opaldesk.daemon;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** Only the latest tap may inspect the system IME or consume a show request. */
final class ImeFallbackProbes {
    interface Timer {
        void postDelayed(Runnable action, long delayMs);
    }

    private final AtomicLong generation = new AtomicLong();
    private final Timer timer;
    private final Executor worker;
    private final BooleanSupplier shouldStop;

    ImeFallbackProbes(Timer timer, Executor worker, BooleanSupplier shouldStop) {
        this.timer = timer;
        this.worker = worker;
        this.shouldStop = shouldStop;
    }

    void schedule(LongConsumer probe) {
        long gen = generation.incrementAndGet();
        Runnable dispatch = () -> {
            if (!isCurrent(gen)) return;
            worker.execute(() -> {
                // Reading the active IME can fall back to a shell command. Skip superseded
                // taps before that read and recheck after it in case a newer tap arrived.
                if (!isCurrent(gen)) return;
                if (shouldStop.getAsBoolean()) {
                    finish(gen);
                } else if (isCurrent(gen)) {
                    probe.accept(gen);
                }
            });
        };
        timer.postDelayed(dispatch, 110L);
        timer.postDelayed(dispatch, 260L);
        timer.postDelayed(dispatch, 480L);
        timer.postDelayed(dispatch, 800L);
    }

    boolean isCurrent(long gen) {
        return generation.get() == gen;
    }

    boolean finish(long gen) {
        return generation.compareAndSet(gen, gen + 1L);
    }
}
