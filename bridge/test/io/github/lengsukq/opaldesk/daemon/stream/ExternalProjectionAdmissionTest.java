package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership;
import io.github.lengsukq.opaldesk.daemon.stream.ProjectionSessionGate;
import org.junit.Test;

import static org.junit.Assert.*;

/** Exercises the existing shared host primitives before adding another projection protocol. */
public class ExternalProjectionAdmissionTest {
    @Test public void activeDesktopBlocksOtherProjection() {
        DesktopOwnership ownership = new DesktopOwnership();
        assertTrue(ownership.reserveRemote(11));
        assertEquals(0L, ownership.reserveProjection());
        ownership.finishRemoteSetup(11);
        assertEquals(0L, ownership.reserveProjection());
        ownership.finishRemoteDisconnect(11);
        long lease = ownership.reserveProjection();
        assertTrue(lease > 0);
        assertFalse(ownership.reserveRemote(12));
        assertFalse(ownership.mayLaunchPhysical());
        ownership.releaseProjection(lease);
        assertTrue(ownership.mayLaunchPhysical());
    }

    @Test public void transportReservationFailureRollsBackDesktopReservation() {
        DesktopOwnership ownership = new DesktopOwnership();
        RemoteSessionRegistry registry = new RemoteSessionRegistry();
        long existing = registry.acquireProjectionLease();
        assertTrue(existing > 0);
        long desktop = ownership.reserveProjection();
        assertTrue(desktop > 0);
        assertEquals(0L, registry.acquireProjectionLease());
        // Same rollback order as reserveProjectionDesktop().
        ownership.releaseProjection(desktop);
        assertTrue(ownership.mayLaunchPhysical());
        assertTrue(registry.releaseProjectionLease(existing));
    }

    @Test public void staleCleanupCannotReleaseNewOwnership() {
        DesktopOwnership ownership = new DesktopOwnership();
        RemoteSessionRegistry registry = new RemoteSessionRegistry();
        long firstDesktop = ownership.reserveProjection();
        long firstTransport = registry.acquireProjectionLease();
        assertTrue(firstDesktop > 0 && firstTransport > 0);
        assertTrue(registry.releaseProjectionLease(firstTransport));
        ownership.releaseProjection(firstDesktop);
        long nextDesktop = ownership.reserveProjection();
        long nextTransport = registry.acquireProjectionLease();
        assertTrue(nextDesktop > 0 && nextTransport > 0);
        assertNotEquals(firstDesktop, nextDesktop);
        assertNotEquals(firstTransport, nextTransport);
        assertFalse(registry.releaseProjectionLease(firstTransport));
        ownership.releaseProjection(firstDesktop);
        assertEquals(0L, registry.acquireProjectionLease());
        assertFalse(ownership.mayLaunchPhysical());
        assertFalse(ownership.expectProjectionDisplay(firstDesktop, 7));
        assertTrue(ownership.expectProjectionDisplay(nextDesktop, 7));
        assertTrue(registry.releaseProjectionLease(nextTransport));
        ownership.releaseProjection(nextDesktop);
        assertTrue(ownership.mayLaunchPhysical());
    }

    @Test public void drainingRevokesInputBeforeHostLeasesAreReleased() {
        DesktopOwnership ownership = new DesktopOwnership();
        RemoteSessionRegistry registry = new RemoteSessionRegistry();
        ProjectionSessionGate gate = new ProjectionSessionGate();
        long desktop = ownership.reserveProjection();
        long transport = registry.acquireProjectionLease();
        assertTrue(desktop > 0 && transport > 0);
        gate.setEnabled(true);
        long session = gate.begin();
        assertTrue(session > 0);
        assertTrue(ownership.expectProjectionDisplay(desktop, 7));
        assertTrue(gate.attachDisplay(session, 7));
        assertTrue(gate.acceptsInput(session, 7));
        assertTrue(gate.beginDrain(session));
        assertFalse(gate.acceptsInput(session, 7));
        assertEquals(0L, registry.acquireProjectionLease());
        assertFalse(ownership.reserveRemote(14));
        assertTrue(gate.finishDrain(session));
        assertTrue(registry.releaseProjectionLease(transport));
        ownership.releaseProjection(desktop);
        assertTrue(ownership.reserveRemote(14));
        assertFalse(gate.acceptsInput(session, 7));
    }
}
