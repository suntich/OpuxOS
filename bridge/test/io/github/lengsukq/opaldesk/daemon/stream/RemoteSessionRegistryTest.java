package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

import static io.github.lengsukq.opaldesk.daemon.stream.RemoteSessionRegistry.Admission.*;
import static org.junit.Assert.*;

public class RemoteSessionRegistryTest {
    private final RemoteSessionRegistry registry = new RemoteSessionRegistry();

    private static OpalCastProtocol.HelloMsg hello(String role, int user) {
        return new OpalCastProtocol.HelloMsg(OpalCastProtocol.PROTOCOL_VERSION, "Test", "id", "h264",
                1920, 1080, 240, 60, 12000, 0, true, "", "", "wifi_tls", role,
                "com.example", "", "macos", false, user);
    }

    private ClientSession client(OpalCastProtocol.HelloMsg hello, String clientId) {
        return ClientSession.fromHello(registry.nextSessionId(), DisplaySink.SINK_REMOTE_WIFI,
                false, true, hello, clientId, "Test", () -> {},
                OpalCastFrameTransport.raw(null, new ByteArrayOutputStream()), null);
    }

    private ClientSession app(int user) {
        return client(hello(OpalCastProtocol.SESSION_ROLE_STANDALONE_APP, user), "id");
    }

    private void accept(ClientSession current, ClientSession replaced) {
        assertEquals(ACCEPTED, registry.preflight(current));
        var outcome = registry.registerSession(current);
        assertEquals(ACCEPTED, outcome.admission);
        assertSame(replaced, outcome.replacedSession);
    }

    @Test public void fullPoolReplacesOnlyTheSameProfileEvenWhenClientChanges() {
        ClientSession main = app(0);
        ClientSession clone = app(10);
        assertEquals("com.example", main.appKey);
        assertEquals("com.example#u10", clone.appKey);
        accept(main, null);
        accept(clone, null);
        ClientSession late = app(99);
        assertEquals(ACCEPTED, registry.preflight(late));
        accept(app(11), null);
        assertEquals(STANDALONE_FULL, registry.registerSession(late).admission);
        assertNull(registry.getSession(late.sessionId));
        assertEquals(STANDALONE_FULL, registry.preflight(late));
        ClientSession reconnect = client(hello(OpalCastProtocol.SESSION_ROLE_STANDALONE_APP, 10), "other");
        accept(reconnect, clone);
        registry.unregisterSession(clone);
        assertSame(main, registry.getSession(main.sessionId));
        assertSame(reconnect, registry.getSession(reconnect.sessionId));
        assertEquals(RemoteStreamServer.MAX_STANDALONE_SESSIONS, registry.getStandaloneSessionCount());
    }

    @Test public void sameProfileReloadWaitsForActualOldDisplayCleanupNotJustTransportRemoval() throws Exception {
        ClientSession prior = app(10);
        ClientSession otherProfile = app(99);
        accept(prior, null);
        accept(otherProfile, null);
        prior.close("network dropped");
        registry.unregisterSession(prior);
        ClientSession replacement = app(10);
        accept(replacement, null);
        assertFalse(registry.awaitStandalonePredecessor(replacement, 0));
        assertTrue(registry.awaitStandalonePredecessor(otherProfile, 0));

        var entered = new java.util.concurrent.CountDownLatch(1);
        var answer = new java.util.concurrent.FutureTask<Boolean>(() -> {
            entered.countDown();
            return registry.awaitStandalonePredecessor(replacement, 1000);
        });
        new Thread(answer).start();
        assertTrue(entered.await(1, java.util.concurrent.TimeUnit.SECONDS));
        registry.finishTransportCleanup(prior.sessionId);
        assertTrue(answer.get(1, java.util.concurrent.TimeUnit.SECONDS));
    }

    @Test public void supersededStandaloneWaiterCannotStartAfterOlderCleanup() {
        ClientSession old = app(10);
        ClientSession middle = app(10);
        ClientSession winner = app(10);
        accept(old, null);
        accept(middle, old);
        accept(winner, middle);
        registry.finishTransportCleanup(old.sessionId);
        assertFalse(registry.awaitStandalonePredecessor(middle, 0));
        assertFalse(registry.awaitStandalonePredecessor(winner, 0));
        registry.finishTransportCleanup(middle.sessionId);
        assertTrue(registry.awaitStandalonePredecessor(winner, 0));
    }

    @Test public void delayedHandshakeCannotReplaceANewerOwnerOfTheSameSlot() {
        for (String role : new String[] {OpalCastProtocol.SESSION_ROLE_DESKTOP,
                OpalCastProtocol.SESSION_ROLE_STANDALONE_APP, OpalCastProtocol.SESSION_ROLE_COMPANION}) {
            ClientSession delayed = client(hello(role, 10), "same");
            assertEquals(ACCEPTED, registry.preflight(delayed));
            ClientSession newer = client(hello(role, 10), "same");
            accept(newer, null);
            var outcome = registry.reserveSession(delayed);
            assertEquals(SUPERSEDED, outcome.admission);
            assertNull(outcome.replacedSession);
            assertSame(newer, registry.getSession(newer.sessionId));
            assertFalse(newer.isClosed());
        }
    }

    @Test public void usbReverseAndStandaloneCannotCompeteDuringTheAuthWriteInEitherOrder() {
        ClientSession reverse = ClientSession.fromHello(registry.nextSessionId(), DisplaySink.SINK_REMOTE_USB,
                false, true, hello(OpalCastProtocol.SESSION_ROLE_DESKTOP, 0), "usb", "USB", () -> {},
                OpalCastFrameTransport.raw(null, new ByteArrayOutputStream()), null);
        ClientSession standalone = app(10);
        assertEquals(ACCEPTED, registry.reserveSession(reverse).admission);
        assertEquals(USB_BUSY, registry.reserveSession(standalone).admission);
        assertEquals(ACCEPTED, registry.preflight(client(hello(OpalCastProtocol.SESSION_ROLE_COMPANION, 0), "side")));
        assertEquals(ACCEPTED, registry.preflight(client(hello(OpalCastProtocol.SESSION_ROLE_APP_CATALOG, 0), "list")));
        registry.cancelReservation(reverse);
        assertEquals(ACCEPTED, registry.reserveSession(standalone).admission);
        assertEquals(USB_BUSY, registry.reserveSession(reverse).admission);
        registry.cancelReservation(standalone);
        accept(reverse, null);
    }

    @Test public void pendingReconnectRetainsOneSlotEvenWhenItsPredecessorLeaves() {
        ClientSession previous = app(10);
        accept(app(0), null);
        accept(previous, null);
        accept(app(11), null);
        ClientSession pending = app(10);
        assertSame(previous, registry.reserveSession(pending).replacedSession);
        registry.unregisterSession(previous);
        assertEquals(CONNECTING, registry.preflight(app(10)));
        assertEquals(STANDALONE_FULL, registry.preflight(app(99)));
        registry.cancelReservation(pending);
        accept(app(99), null);
    }

    @Test public void catalogReservationDoesNotBlockExclusiveProjectionButAStreamingReservationDoes() {
        ClientSession catalog = client(hello(OpalCastProtocol.SESSION_ROLE_APP_CATALOG, 0), "catalog");
        ClientSession pending = app(0);
        assertEquals(ACCEPTED, registry.reserveSession(catalog).admission);
        assertEquals(ACCEPTED, registry.reserveSession(pending).admission);
        assertEquals(0, registry.acquireProjectionLease());
        registry.cancelReservation(pending);
        long lease = registry.acquireProjectionLease();
        assertTrue(lease > 0);
        assertTrue(registry.commitSession(catalog));
        assertEquals(PROJECTION_BUSY, registry.preflight(app(0)));
        registry.unregisterSession(catalog);
        assertTrue(registry.releaseProjectionLease(lease));
    }

    @Test public void companionLimitAllowsOnlyMatchingClientToReplace() {
        var request = hello(OpalCastProtocol.SESSION_ROLE_COMPANION, 0);
        ClientSession first = client(request, "first");
        accept(first, null);
        accept(client(request, "second"), null);
        ClientSession extra = client(request, "third");
        assertEquals(COMPANION_FULL, registry.preflight(extra));
        assertEquals(COMPANION_FULL, registry.registerSession(extra).admission);
        accept(client(request, "first"), first);
    }

    @Test public void projectionAcquiredAfterPreflightRejectsBeforeSuccessReply() {
        ClientSession current = app(10);
        assertEquals(ACCEPTED, registry.preflight(current));
        long lease = registry.acquireProjectionLease();
        assertTrue(lease > 0);
        assertEquals(PROJECTION_BUSY, registry.registerSession(current).admission);
        assertNull(registry.getSession(current.sessionId));
        assertTrue(registry.releaseProjectionLease(lease));
        accept(current, null);
    }

    @Test public void serverReportsFinalRejectionAndCleansUpFailedSuccessWrite() {
        RemoteStreamServer server = new RemoteStreamServer(null, null, null, "test");
        long lease = server.acquireProjectionLease();
        assertTrue(lease > 0);
        var request = hello(OpalCastProtocol.SESSION_ROLE_STANDALONE_APP, 10);
        ClientSession rejected = client(request, "id");
        AtomicReference<RemoteSessionRegistry.Admission> reply = new AtomicReference<>();
        server.runAuthenticatedSession(rejected, request, null, reply::set);
        assertEquals(PROJECTION_BUSY, reply.get());
        assertEquals("Another projection is in use", rejected.closeReason);
        assertTrue(server.releaseProjectionLease(lease));

        ClientSession failed = client(request, "id");
        server.runAuthenticatedSession(failed, request, null, admission -> {
            reply.set(admission);
            throw new IOException("disconnected");
        });
        assertEquals(ACCEPTED, reply.get());
        assertTrue(failed.isClosed());
        assertEquals(0, server.getStandaloneSessionCount());
        assertTrue(server.acquireProjectionLease() > lease);
    }
}
