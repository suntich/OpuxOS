package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import java.io.ByteArrayOutputStream;
import org.junit.Test;
import static io.github.lengsukq.opaldesk.daemon.stream.RemoteSessionRegistry.Admission.*;
import static org.junit.Assert.*;

public class RemoteSessionStressTest {
    @Test public void repeatedReplacementRetainsAdmissionUntilSetupAndCleanupBothFinish() {
        RemoteSessionRegistry registry = new RemoteSessionRegistry();
        var hello = new OpalCastProtocol.HelloMsg(2, "test", "client", "h264", 1920, 1080, 240,
                60, 12000, OpalCastProtocol.DISPLAY_MODE_DEX, false, "", "");
        for (int i = 0; i < 100; i++) {
            var old = connect(registry, hello, null);
            var next = connect(registry, hello, old);
            old.close("replaced");
            registry.unregisterSession(old);
            registry.finishTransportCleanup(old.sessionId);
            assertSame(next, registry.getDesktopSession());
            next.close("disconnected");
            registry.unregisterSession(next);
            registry.finishOpalCastSetup(next.sessionId);
            assertEquals(0, registry.acquireProjectionLease());
            if (i % 2 == 0) {
                registry.finishOpalCastSetup(old.sessionId);
                assertEquals(0, registry.acquireProjectionLease());
                registry.finishTransportCleanup(next.sessionId);
            } else {
                registry.finishTransportCleanup(next.sessionId);
                assertEquals(0, registry.acquireProjectionLease());
                registry.finishOpalCastSetup(old.sessionId);
            }
            long token = registry.acquireProjectionLease();
            assertTrue(token > 0);
            assertTrue(registry.releaseProjectionLease(token));
        }
    }

    private ClientSession connect(RemoteSessionRegistry registry, OpalCastProtocol.HelloMsg hello,
            ClientSession expected) {
        var client = ClientSession.fromHello(registry.nextSessionId(), DisplaySink.SINK_REMOTE_WIFI,
                false, true, hello, "client", "test",
                () -> {}, OpalCastFrameTransport.raw(null, new ByteArrayOutputStream()), null);
        var outcome = registry.registerSession(client);
        assertEquals(ACCEPTED, outcome.admission);
        assertSame(expected, outcome.replacedSession);
        assertTrue(registry.beginOpalCastSetup(client.sessionId));
        return client;
    }
}
