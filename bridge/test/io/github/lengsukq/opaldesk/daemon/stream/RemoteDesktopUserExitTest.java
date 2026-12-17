package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastProtocol.*;
import static org.junit.Assert.*;

public class RemoteDesktopUserExitTest {
    @Test
    public void terminalDeviceStateIsReliableAndLastEvenWithQueuedMedia() throws Exception {
        CountDownLatch firstWrite = new CountDownLatch(1);
        CountDownLatch unblock = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        List<String> wire = new ArrayList<>();
        OpalCastFrameTransport writer = new OpalCastFrameTransport() {
            @Override public Frame readFrame() { throw new AssertionError("sender must not read"); }
            @Override public void writeFrame(int type, int flags, long timestampUs, byte[] bytes, int off, int len)
                    throws IOException {
                if (type == TYPE_VIDEO_FRAME) {
                    firstWrite.countDown();
                    try {
                        if (!unblock.await(3, TimeUnit.SECONDS)) throw new IOException("test did not unblock");
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new IOException(error);
                    }
                    wire.add("video");
                } else {
                    assertEquals(TYPE_DEVICE_STATE, type);
                    wire.add(new String(bytes, off, len, StandardCharsets.UTF_8));
                }
            }
            @Override public void flush() { wire.add("flush"); }
        };
        AtomicInteger released = new AtomicInteger();
        ClientSession desktop = new ClientSession(
                1, DisplaySink.SINK_REMOTE_USB, true, true, SESSION_ROLE_DESKTOP, "", "client", "test",
                () -> { wire.add("close"); closed.countDown(); }, writer, null);
        try {
            desktop.enqueue(TYPE_VIDEO_FRAME, 0, 1, new byte[1], 1, ignored -> released.incrementAndGet());
            desktop.startSenderThread();
            assertTrue(firstWrite.await(3, TimeUnit.SECONDS));
            desktop.enqueue(TYPE_VIDEO_FRAME, 0, 2, new byte[1], 1, ignored -> released.incrementAndGet());
            desktop.enqueue(TYPE_PONG, 0, 3, encodePingPong(3));

            byte[] notice = OpalCastSessionPayloads.encodeDesktopUserExit(desktopState());
            assertTrue(desktop.queueDesktopUserExit(notice, 4L));
            assertFalse(desktop.acceptsUplink());
            assertFalse(desktop.queueDesktopUserExit(notice, 5L));
            assertFalse(desktop.enqueueBackpressured(TYPE_FILE_PULL_CHUNK, 0, 6L, new byte[1], 200L));
            desktop.enqueue(TYPE_VIDEO_FRAME, 0, 7, new byte[1], 1, ignored -> released.incrementAndGet());
            assertFalse(desktop.isClosed());
            unblock.countDown();

            assertTrue(closed.await(3, TimeUnit.SECONDS));
            assertEquals(List.of("video", "flush", new String(notice, StandardCharsets.UTF_8), "flush", "close"), wire);
            assertEquals(3, released.get());
            assertEquals(OpalCastSessionPayloads.END_REASON_DEX_USER_EXIT, desktop.closeReason);
        } finally {
            unblock.countDown();
            desktop.close("test cleanup");
        }
    }

    @Test
    public void terminalSnapshotKeepsV2AndIsOnlyOnTheDesktopTransport() throws Exception {
        assertEquals(2, PROTOCOL_VERSION);
        var state = desktopState();
        var telemetry = new String(OpalCastSessionPayloads.encodeDeviceState(state), StandardCharsets.UTF_8);
        assertFalse(telemetry.contains("sessionEndReason"));
        var out = new ByteArrayOutputStream();
        var closed = new CountDownLatch(1);
        var desktop = new ClientSession(
                20, DisplaySink.SINK_REMOTE_WIFI, false, true, SESSION_ROLE_DESKTOP, "", "peer", "test",
                closed::countDown, OpalCastFrameTransport.webSocket(null, out), null);
        for (String role : List.of(SESSION_ROLE_STANDALONE_APP, SESSION_ROLE_COMPANION, SESSION_ROLE_APP_CATALOG)) {
            var other = new ClientSession(21, DisplaySink.SINK_REMOTE_WIFI, false, true, role, "app", "peer", "test",
                    () -> {}, new ByteArrayOutputStream(), null);
            assertFalse(other.queueDesktopUserExit(OpalCastSessionPayloads.encodeDesktopUserExit(state), 1L));
            assertFalse(other.isClosed());
            other.close("test cleanup");
        }
        try {
            desktop.startSenderThread();
            assertTrue(desktop.queueDesktopUserExit(OpalCastSessionPayloads.encodeDesktopUserExit(state), 1L));
            assertTrue(closed.await(3, TimeUnit.SECONDS));
            // Server downlink is an unmasked WebSocket binary frame, unlike client uplink.
            var downlink = new DataInputStream(new ByteArrayInputStream(out.toByteArray()));
            assertEquals(0x82, downlink.readUnsignedByte());
            assertEquals(126, downlink.readUnsignedByte());
            Frame frame = decodeFrameBytes(downlink.readNBytes(downlink.readUnsignedShort()));
            assertEquals(TYPE_DEVICE_STATE, frame.type);
            String payload = new String(frame.payload, StandardCharsets.UTF_8);
            assertTrue(payload.contains("\"displayMode\":0"));
            assertTrue(payload.contains("\"sessionEndReason\":\"dex_user_exit\""));
            assertEquals(-1, downlink.read());
        } finally {
            desktop.close("test cleanup");
        }
    }

    @Test
    public void stalledWriterCanBeClosedExactlyOnceAtTheDeadline() {
        var closes = new AtomicInteger();
        var desktop = new ClientSession(
                20, DisplaySink.SINK_REMOTE_USB, true, true, SESSION_ROLE_DESKTOP, "", "peer", "test",
                closes::incrementAndGet, new ByteArrayOutputStream(), null);
        assertTrue(desktop.queueDesktopUserExit(OpalCastSessionPayloads.encodeDesktopUserExit(desktopState()), 1L));
        desktop.expireDesktopUserExit();
        desktop.expireDesktopUserExit();
        assertEquals(1, closes.get());
        assertTrue(desktop.isClosed());
    }

    private static DeviceState desktopState() {
        return new DeviceState("Test Android", DisplaySink.SINK_REMOTE_WIFI, DISPLAY_MODE_DEX,
                1600, 900, 260, 60, 0, 9000, -1, false, true);
    }
}
