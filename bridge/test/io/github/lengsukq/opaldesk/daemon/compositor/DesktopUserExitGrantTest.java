package io.github.lengsukq.opaldesk.daemon.compositor;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class DesktopUserExitGrantTest {
    @Test
    public void onlyTheCurrentRendererCanNameItsDesktopOnRelease() {
        DesktopOwnership gate = new DesktopOwnership();
        Object owner = new Object();
        assertTrue(gate.reserveRemote(40));
        assertTrue(gate.reserveRemote(41, false)); // A simultaneous independent stream.
        assertTrue(gate.expectRemoteDisplay(40, 7));
        long token = gate.acquireRemoteRenderer(owner, 7);
        assertTrue(gate.rendererReady(owner, token));
        assertEquals(-1, gate.remoteDesktopSessionForExit(owner, token, 7));
        assertTrue(gate.releaseConfirmed(owner, token, () -> {
            assertEquals(-1, gate.remoteDesktopSessionForExit(new Object(), token, 7));
            assertEquals(-1, gate.remoteDesktopSessionForExit(owner, token, 8));
            assertEquals(40, gate.remoteDesktopSessionForExit(owner, token, 7));
        }));
        assertEquals(-1, gate.remoteDesktopSessionForExit(owner, token, 7));
        assertTrue(gate.isExpected(40, 0, 7));
    }

    @Test
    public void staleDisplayAndStaleGrantCannotCloseAReplacement() {
        DesktopOwnership gate = new DesktopOwnership();
        Object oldOwner = new Object();
        assertTrue(gate.reserveRemote(40));
        assertTrue(gate.expectRemoteDisplay(40, 7));
        long oldToken = gate.acquireRemoteRenderer(oldOwner, 7);
        gate.invalidateRemoteDisplay(40, 7);
        assertTrue(gate.releaseConfirmed(oldOwner, oldToken,
                () -> assertEquals(-1, gate.remoteDesktopSessionForExit(oldOwner, oldToken, 7))));
        gate.finishRemoteSetup(40);
        gate.finishRemoteDisconnect(40);
        assertTrue(gate.reserveRemote(41));
        assertTrue(gate.expectRemoteDisplay(41, 7));
        Object newOwner = new Object();
        long newToken = gate.acquireRemoteRenderer(newOwner, 7);
        AtomicInteger released = new AtomicInteger(0);
        assertTrue(gate.releaseConfirmed(oldOwner, oldToken, released::incrementAndGet));
        assertEquals(0, released.get());
        assertTrue(gate.releaseConfirmed(newOwner, newToken, () -> {
            assertEquals(-1, gate.remoteDesktopSessionForExit(oldOwner, oldToken, 7));
            assertEquals(41, gate.remoteDesktopSessionForExit(newOwner, newToken, 7));
        }));
    }

    @Test
    public void physicalStandaloneAndPluginRendererNeverResolveADesktopStream() {
        DesktopOwnership physical = new DesktopOwnership();
        Object physicalOwner = new Object();
        long reservation = physical.reservePhysicalLaunch(7);
        long physicalToken = physical.acquireHelper(physicalOwner, reservation, 7);
        assertTrue(physical.releaseConfirmed(physicalOwner, physicalToken,
                () -> assertEquals(-1, physical.remoteDesktopSessionForExit(physicalOwner, physicalToken, 7))));

        DesktopOwnership standalone = new DesktopOwnership();
        Object appOwner = new Object();
        assertTrue(standalone.reserveRemote(50, false));
        assertTrue(standalone.expectRemoteDisplay(50, 7));
        long appToken = standalone.acquireRemoteRenderer(appOwner, 7);
        assertTrue(standalone.releaseConfirmed(appOwner, appToken,
                () -> assertEquals(-1, standalone.remoteDesktopSessionForExit(appOwner, appToken, 7))));

        DesktopOwnership plugin = new DesktopOwnership();
        Object projectingOwner = new Object();
        long projectionToken = plugin.reserveProjection();
        assertTrue(plugin.expectProjectionDisplay(projectionToken, 7));
        long renderToken = plugin.acquireRemoteRenderer(projectingOwner, 7);
        assertTrue(plugin.releaseConfirmed(projectingOwner, renderToken,
                () -> assertEquals(-1, plugin.remoteDesktopSessionForExit(projectingOwner, renderToken, 7))));
    }
}
