package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightExtension;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightSession;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionCapabilities;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import io.github.lengsukq.opaldesk.extensions.moonlight.MoonlightExtensionImpl;
import java.lang.reflect.Proxy;
import java.net.Inet4Address;
import java.net.InetAddress;
import org.junit.Test;
import static org.junit.Assert.*;

public class MoonlightProjectionTest {
    @Test public void failedOpenDrainsRealPluginSessionAndReleasesNeutralLeaseOnce() throws Exception {
        MoonlightExtension plugin = new MoonlightExtensionImpl();
        var registry = new ProjectionSessions();
        var resource = new Lease();
        var loopback = (Inet4Address) InetAddress.getByName("127.0.0.1");
        var capabilities = (ProjectionCapabilities) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ProjectionCapabilities.class}, (proxy, method, args) -> {
                    if ("maxBitrateKbps".equals(method.getName())) return 0;
                    if ("hevc".equals(method.getName())) return false;
                    throw new AssertionError(method);
                });
        MoonlightSession session = plugin.createProjectionSession("client", resource, null,
                loopback, loopback, new byte[16], 1, 128000, capabilities, ended -> {
                    assertEquals(1, resource.closes);
                    assertTrue(registry.ended("moonlight", ended));
                });
        assertSame(resource.geometry, session.projectionGeometry());
        // Invalid negotiation limits fail before socket or JNI startup.
        assertThrows(IllegalArgumentException.class, () -> registry.launch("moonlight",
                () -> resource, lease -> session, MoonlightSession::open));
        assertTrue(session.awaitDrained(0));
        assertFalse(registry.active());
        session.close();
        assertEquals(1, resource.closes);
    }

    private static final class Lease implements ProjectionResources {
        final Geometry geometry = new Geometry(8, 1920, 1080, 160, 60);
        int closes;
        public Geometry geometry() { return geometry; }
        public void close() { closes++; }
        public boolean prepare(VideoProfile profile, VideoListener listener) { throw new AssertionError(); }
        public boolean isReady() { throw new AssertionError(); }
        public int displayId() { throw new AssertionError(); }
        public int width() { throw new AssertionError(); }
        public int height() { throw new AssertionError(); }
        public int currentBitrate() { throw new AssertionError(); }
        public void reduceBitrate() { throw new AssertionError(); }
        public void recoverBitrate() { throw new AssertionError(); }
        public void requestIdr() { throw new AssertionError(); }
        public PcmCapture createPcmCapture(PcmListener listener) { throw new AssertionError(); }
        public boolean injectInput(android.view.InputEvent event) { throw new AssertionError(); }
        public boolean injectMotion(android.view.MotionEvent event) { throw new AssertionError(); }
        public boolean injectKey(int action, int code, int meta, boolean held) { throw new AssertionError(); }
        public boolean injectKey(int action, int code, int meta, boolean held, int repeat) { throw new AssertionError(); }
        public boolean commitText(String text) { throw new AssertionError(); }
    }
}
