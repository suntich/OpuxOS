package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;
import io.github.lengsukq.opaldesk.input.MouseCrossing;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class MouseCrossingLeaseTest {
    private final NativeMouse nativeMouse = new NativeMouse();
    private ExternalMouseRouter router;

    private static final class NativeMouse extends ExternalMouseEventSynthesizer {
        final Map<String, String> targets = new LinkedHashMap<>();
        boolean wired = true;
        boolean verify = true;
        boolean reject = false;

        NativeMouse() { super(null); }
        @Override boolean isReady() { return true; }
        @Override String getDisplayUniqueId(int id) { return "local:" + id; }
        @Override int getDisplayPhysicalPort(int id) { return id; }
        @Override int detectHardwareInputFlags() { return 0; }
        @Override boolean supportsDescriptorAssociation() { return true; }
        @Override boolean onlyWiredMonitor(int external) { return wired && external == 5; }
        @Override boolean confirmsMouse(int id, String key, int display) {
            return verify && id == 7 && key.equals("selected") && getDisplayUniqueId(display).equals(targets.get(key));
        }
        @Override CandidateScanResult scanCandidateDevices() {
            Map<String, CandidateDevice> devices = new LinkedHashMap<>();
            for (String key : new String[] {"selected", "other"}) {
                devices.put(key, new CandidateDevice("Mouse", key, "usb:" + key,
                        MouseRoutingPolicy.SOURCE_MOUSE, 0, true, true, false));
            }
            return new CandidateScanResult(devices, true);
        }
        @Override int bindSingle(String key, String location, String uid, int port) {
            if (reject) return 0;
            targets.put(key, uid);
            return 1;
        }
        @Override void unbindSingle(BoundMouse mouse) { targets.remove(mouse.descriptor); }
    }

    @Before public void connectPhysicalDesktop() throws Exception {
        File dir = Files.createTempDirectory("opal-crossing").toFile();
        router = new ExternalMouseRouter(null, new DaemonConfig(new File(dir, "v2.conf")), null, nativeMouse);
        assertEquals(2, router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_EXTERNAL, 5));
    }

    private int cross(int source) {
        return router.crossMouse(5, 7, "selected", source, false);
    }

    @Test public void bothDirectionsPreserveManualModeAndLeaveOtherMouseAlone() {
        assertEquals(5, cross(MouseCrossing.VERIFY));
        assertEquals(0, cross(5));
        assertEquals(0, cross(MouseCrossing.VERIFY));
        router.refreshPeripheralOwnership();
        assertEquals("local:0", nativeMouse.targets.get("selected"));
        assertEquals("local:5", nativeMouse.targets.get("other"));
        assertEquals(BridgeProtocol.MOUSE_TARGET_EXTERNAL, router.getEffectiveMouseTargetMode());
        assertEquals(5, cross(0));
        assertEquals(5, cross(MouseCrossing.VERIFY));
        assertFalse(router.crossing.owns(7, "selected"));
    }

    @Test public void userCancellationAndShutdownRestoreOrReleaseNativeAssociation() {
        assertEquals(0, cross(5));
        assertEquals(-1, cross(MouseCrossing.CLEAR));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        assertEquals(0, cross(5));
        router.releaseToLocal();
        assertFalse(router.crossing.owns(7, "selected"));
        assertEquals(-1, cross(0));
        assertTrue(nativeMouse.targets.isEmpty());
    }

    @Test public void manualPhoneTargetSurvivesCrossingAndDisplayLoss() {
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5);
        assertEquals(0, cross(MouseCrossing.VERIFY));
        assertEquals(5, cross(0));
        assertEquals("local:0", nativeMouse.targets.get("other"));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        nativeMouse.wired = false;
        assertEquals(-1, cross(MouseCrossing.VERIFY));
        assertEquals("local:0", nativeMouse.targets.get("selected"));
        assertEquals(BridgeProtocol.MOUSE_TARGET_LOCAL, router.getEffectiveMouseTargetMode());
    }

    @Test public void staleDeviceUnsupportedDisplayAndCastCannotRedirect() {
        assertEquals(-1, router.crossMouse(5, 8, "selected", 5, false));
        assertEquals(-1, router.crossMouse(5, 7, "unbound", 5, false));
        assertEquals(-1, router.crossMouse(6, 7, "selected", 5, false));
        assertEquals(-1, router.crossMouse(5, 7, "selected", 5, true));
        assertEquals(-1, cross(0));
        nativeMouse.wired = false;
        assertEquals(-1, cross(5));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
    }

    @Test public void controllerMustReadBackNativeDestinationAndRestoreOnFailure() {
        assertEquals(0, cross(5));
        nativeMouse.verify = false;
        assertEquals(-1, cross(MouseCrossing.VERIFY));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        nativeMouse.verify = true;
        nativeMouse.reject = true;
        assertEquals(-1, cross(5));
        assertEquals("local:5", nativeMouse.targets.get("selected"));
    }

    @Test public void higherPriorityRoutesAlwaysWin() {
        router.protectedDescriptor = key -> key.equals("selected");
        assertEquals(-1, cross(5));
        router.protectedDescriptor = key -> false;
        router.globalRoutingActive = () -> true;
        assertEquals(-1, cross(5));
        router.globalRoutingActive = () -> false;
        assertEquals(0, cross(5));
        router.setRemoteDesktopActive(true);
        assertFalse(router.crossing.owns(7, "selected"));
        assertEquals(-1, cross(0));
        router.setRemoteDesktopActive(false);
        assertEquals("local:5", nativeMouse.targets.get("selected"));
        router.setMouseTarget(BridgeProtocol.MOUSE_TARGET_LOCAL, 5, false);
        assertEquals(-1, cross(0));
    }

    @Test public void dedicatedPeripheralExcludesCombinedAndAbsoluteInputs() {
        int mouse = MouseRoutingPolicy.SOURCE_MOUSE;
        assertTrue(MouseCrossing.dedicated("USB Mouse", mouse, 0, false, true));
        assertFalse(MouseCrossing.dedicated("BT Mouse", mouse, 2, false, true));
        assertFalse(MouseCrossing.dedicated("Mouse", mouse, 0, true, true));
        assertFalse(MouseCrossing.dedicated("Mouse", mouse, 0, false, false));
        assertFalse(MouseCrossing.dedicated("Xiaomi Focus Pen Mouse", mouse, 0, false, true));
        for (int source : new int[] {0x100008, 0x1002, 0x4002, 0x401, 0x1000010}) {
            assertFalse(MouseCrossing.dedicated("USB Mouse", mouse | source, 0, false, true));
        }
    }
}
