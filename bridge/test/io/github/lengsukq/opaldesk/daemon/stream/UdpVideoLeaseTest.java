package io.github.lengsukq.opaldesk.daemon.stream;

import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastProtocol.*;
import static org.junit.Assert.*;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

public class UdpVideoLeaseTest {
    private static final int WIFI = DisplaySink.SINK_REMOTE_WIFI;

    @Test public void zeroPortNeedsExplicitWifiDesktopConsent() throws Exception {
        String offer = "{\"clientPlatform\":\"macos\",\"transportHint\":\"wifi_tls\",\"udpMediaPort\":0";
        HelloMsg legacy = decodeHello((offer + "}").getBytes(StandardCharsets.UTF_8));
        HelloMsg current = decodeHello((offer + ",\"udpFrameAck\":true}").getBytes(StandardCharsets.UTF_8));
        HelloMsg companion = decodeHello((offer + ",\"udpFrameAck\":true,\"sessionRole\":\"companion\"}")
                .getBytes(StandardCharsets.UTF_8));
        assertFalse(RemoteAuthHandshakeHandler.acceptsUdpOffer(WIFI, legacy));
        assertTrue(RemoteAuthHandshakeHandler.acceptsUdpOffer(WIFI, current));
        assertFalse(RemoteAuthHandshakeHandler.acceptsUdpOffer(WIFI, companion));
        assertFalse(RemoteAuthHandshakeHandler.acceptsUdpOffer(DisplaySink.SINK_REMOTE_USB_TETHER, current));
        HelloMsg oldAndroid = decodeHello("{\"udpMediaPort\":1234}".getBytes(StandardCharsets.UTF_8));
        assertTrue(RemoteAuthHandshakeHandler.acceptsUdpOffer(WIFI, oldAndroid));
        assertFalse(oldAndroid.udpFrameAck);
    }

    @Test public void encryptedLoopbackWithHealthyControlAndLostDownlinkRestartsOnReliableKey() throws Exception {
        try (Loop loop = new Loop()) {
            long fence = loop.configure(11);
            loop.send(TYPE_VIDEO_FRAME, 1, 1); // Socket punched, config not acknowledged.
            assertEquals(1, loop.reliable().payload[0]);
            loop.ping(UdpVideoLease.FENCE, fence);
            loop.send(TYPE_VIDEO_FRAME, 0, 2); // Not a key yet.
            assertEquals(2, loop.reliable().payload[0]);
            loop.send(TYPE_VIDEO_FRAME, 1, 3);
            OpalCastUdpMediaChannel.DecodedFrame key = loop.receive();
            assertEquals(3, key.payload[0]);
            long progress = ((long) key.sessionId << 32) | key.frameSeq;
            loop.ping(UdpVideoLease.PROGRESS, progress);
            loop.now.addAndGet(60_000); // No encoded video: a static desktop must not expire.
            loop.ping(0, 42);
            loop.send(TYPE_VIDEO_FRAME, 0, 4);
            assertEquals(42L, decodePingPong(loop.reliable().payload));
            assertEquals(4, loop.receive().payload[0]);
            assertTrue(loop.udp.isReadyForMedia());
            // Simulate one-way loss: the client still punches and the TLS connection is alive.
            loop.punch();
            loop.ping(UdpVideoLease.PROGRESS, progress); // duplicate
            loop.ping(UdpVideoLease.PROGRESS, progress + 50); // future
            loop.ping(UdpVideoLease.PROGRESS, (progress + 1) ^ (1L << 32)); // wrong session
            int before = loop.idrs.get();
            for (int i = 0; i < 8; i++) {
                loop.now.addAndGet(300);
                loop.send(TYPE_VIDEO_FRAME, 0, 5);
            }
            loop.send(TYPE_VIDEO_FRAME, 1, 6);
            Frame config = loop.reliable();
            assertEquals(TYPE_VIDEO_CONFIG, config.type);
            assertEquals(11, config.payload[0]);
            assertTrue(loop.idrs.get() > before);
            assertFalse(loop.udp.isReadyForMedia());
            Frame fresh = loop.reliable();
            assertEquals(1, fresh.flags);
            assertEquals(6, fresh.payload[0]);
        }
    }

    @Test public void oldGenerationCannotEnableUdpAndLostFirstKeyRecoversEvenWithoutAnimation() throws Exception {
        try (Loop loop = new Loop()) {
            long old = loop.configure(1);
            long current = loop.configure(2);
            loop.ping(UdpVideoLease.FENCE, old);
            loop.send(TYPE_VIDEO_FRAME, 1, 3);
            assertEquals(3, loop.reliable().payload[0]);
            loop.ping(UdpVideoLease.FENCE, current);
            loop.send(TYPE_VIDEO_FRAME, 1, 4);
            assertEquals(4, loop.receive().payload[0]);
            loop.now.addAndGet(2000);
            loop.send(TYPE_VIDEO_FRAME, 1, 5);
            assertEquals(2, loop.reliable().payload[0]);
            assertEquals(5, loop.reliable().payload[0]);
        }
    }

    private static final class Loop implements AutoCloseable {
        final OpalCastUdpMediaChannel udp = OpalCastUdpMediaChannel.create(0, 128 * 1024);
        final DatagramSocket socket = new DatagramSocket(0);
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final AtomicLong now = new AtomicLong(100);
        final AtomicInteger idrs = new AtomicInteger();
        final ClientSession session;
        int read;

        Loop() throws Exception {
            udp.startPunchListener();
            socket.setSoTimeout(2000);
            punch();
            Class<?> listener = RemoteStreamServer.SessionListener.class;
            session = new ClientSession(1, WIFI, false, true, SESSION_ROLE_DESKTOP, "", "test", "test",
                    () -> {}, OpalCastFrameTransport.raw(null, output),
                    (RemoteStreamServer.SessionListener) Proxy.newProxyInstance(listener.getClassLoader(),
                            new Class<?>[] { listener }, (p, m, a) -> {
                                if ("onRequestIdr".equals(m.getName())) idrs.incrementAndGet();
                                return null;
                            }), now::get);
            session.attachUdpMediaChannel(udp, true);
            session.startSenderThread();
        }

        void punch() throws Exception {
            byte[] punch = OpalCastUdpMediaChannel.buildPunchPacket(udp.getSessionId(), 1);
            socket.send(new DatagramPacket(punch, punch.length, InetAddress.getLoopbackAddress(), udp.getLocalPort()));
            assertEquals(OpalCastUdpMediaChannel.MEDIA_TYPE_PUNCH, packet()[12]);
        }

        byte[] packet() throws Exception {
            DatagramPacket datagram = new DatagramPacket(new byte[1500], 1500);
            socket.receive(datagram);
            return Arrays.copyOf(datagram.getData(), datagram.getLength());
        }

        OpalCastUdpMediaChannel.DecodedFrame receive() throws Exception {
            return OpalCastUdpMediaChannel.decodeFramePackets(Collections.singletonList(packet()),
                    Base64.getDecoder().decode(udp.getKeyBase64()));
        }

        long configure(int version) throws Exception {
            send(TYPE_VIDEO_CONFIG, 0, version);
            assertEquals(TYPE_VIDEO_CONFIG, reliable().type);
            Frame offer = reliable();
            assertEquals(TYPE_PONG, offer.type);
            assertEquals(UdpVideoLease.FENCE, offer.flags);
            return decodePingPong(offer.payload);
        }

        Frame reliable() throws Exception {
            byte[] wire = output.toByteArray();
            ByteArrayInputStream input = new ByteArrayInputStream(wire, read, wire.length - read);
            Frame frame = readFrame(input);
            assertNotNull(frame);
            read = wire.length - input.available();
            return frame;
        }

        void send(int type, int flags, int sample) throws Exception {
            CountDownLatch release = new CountDownLatch(1);
            session.enqueue(type, flags, now.get() * 1000, new byte[] { (byte) sample }, 1,
                    data -> release.countDown());
            assertTrue(release.await(2, TimeUnit.SECONDS));
        }

        void ping(int flags, long value) throws Exception {
            RemoteUplinkFrameDispatcher.dispatch(session, new Frame(TYPE_PING, flags, 0, encodePingPong(value)),
                    null, ignored -> {}, now::get);
        }

        @Override public void close() {
            session.close("test");
            socket.close();
        }
    }
}
