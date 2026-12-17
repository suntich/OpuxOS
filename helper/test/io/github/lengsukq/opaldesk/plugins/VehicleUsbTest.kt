package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import org.junit.Assert.*
import org.junit.Test

class VehicleUsbTest {
    private val both = setOf(Id.ICCOA, Id.CARPLAY)

    @Test fun accessoryMustMatchBothFields() {
        assertTrue(carlinkAccessory("iccoa", "CarLink"))
        assertFalse(carlinkAccessory("ICCOA", "Audio"))
        assertFalse(carlinkAccessory(null, "CarLink"))
        assertFalse(carlinkAccessory("Other", "CarLink"))
    }

    @Test fun networkNeedsUsbTransportOrUsbEthernetInterface() {
        assertTrue(usbDataLink(true, false, null))
        assertTrue(usbDataLink(false, true, "rndis0"))
        assertFalse(usbDataLink(false, true, "eth0"))
        assertFalse(usbDataLink(false, false, "usb0"))
    }

    @Test fun neverGuessAnAccessoryOrLaunchAnAbsentPlugin() {
        assertNull(VehicleUsb(-1,-1,-1).candidate(both))
        assertNull(VehicleUsb(1,0,0).candidate(both))
        assertNull(VehicleUsb(2,2,0).candidate(both))
        assertNull(VehicleUsb(1,1,0).candidate(setOf(Id.CARPLAY)))
        assertEquals(Id.ICCOA, VehicleUsb(1,1,1).candidate(both))
        assertEquals(Id.CARPLAY, VehicleUsb(0,0,1).candidate(both))
    }
}
