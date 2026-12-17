package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.input.RectInputMatrix;
import io.github.lengsukq.opaldesk.daemon.WindowBenchmark;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import java.util.function.Consumer;
import java.util.Arrays;

/** JVM trend report. No wall-clock assertions on shared CI runners. */
public final class CastBenchmark {
    private static volatile long checksum;
    private static final int BATCH = 1024;

    private static void measure(String name, Runnable work) {
        long[] samples = new long[501];
        for (int i = -200; i < samples.length; i++) {
            long start = System.nanoTime();
            for (int j = 0; j < BATCH; j++) work.run();
            if (i >= 0) samples[i] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        System.out.printf("%s,%d,%d,%d%n", name, samples[250]/BATCH, samples[475]/BATCH, samples[495]/BATCH);
    }

    public static void main(String[] args) {
        System.out.println("operation,p50_batch_ns_per_op,p95_batch_ns_per_op,p99_batch_ns_per_op");
        var s = new ActiveRemoteSession(1, 1, false, false, "", "", 0, "");
        s.displayId = 42;
        s.width = 1920;
        s.height = 1080;
        var snapshot = s.readInputGeometry();
        measure("input", () -> {
            if (snapshot != s.readInputGeometry()) throw new AssertionError();
            checksum = (long) RectInputMatrix.mapAxis((int) checksum % 1280 + 1, 1280, snapshot.streamWidth);
        });
        byte[] header = new byte[OpalCastProtocol.HEADER_SIZE];
        measure("header", () -> {
            OpalCastProtocol.encodeHeader(header, 1, 0, 2048, checksum);
            checksum += header[17] + 1;
        });
        var queue = new SessionMediaQueue();
        Runnable command = () -> checksum++;
        measure("fifo", () -> queue.submit(Runnable::run, command));
        var input = new java.io.ByteArrayInputStream(header);
        OpalCastProtocol.encodeHeader(header, 1, 0, 0, 1234L);
        byte[] scratch = new byte[header.length];
        measure("decode", () -> {
            input.reset();
            try {
                checksum += OpalCastProtocol.readFrame(input, scratch).timestampUs;
            } catch (java.io.IOException failure) {
                throw new AssertionError(failure);
            }
        });
        byte[] frame = new byte[65536];
        Consumer<byte[]> release = bytes -> checksum++;
        var listener = ProjectionVideoCallbacks.adapt(new ProjectionResources.VideoListener() {
            public void onVideoConfig(ProjectionResources.VideoFormat format, long ts) {}
            public void onEncoderError(String reason) { throw new AssertionError(reason); }
            public void onVideoFrame(byte[] data, int len, boolean key, boolean inline, long ts, Consumer<byte[]> done) {
                if (data != frame || len != 2048 || done != release) throw new AssertionError();
                done.accept(data);
            }
        });
        long start = checksum;
        measure("pooled_frame", () -> listener.onVideoFrame(frame, 2048, false, false, checksum, release));
        if (checksum - start != 701L * BATCH) throw new AssertionError("release count");
        WindowBenchmark.run(CastBenchmark::measure, new java.io.File(args[0]));
    }
}
