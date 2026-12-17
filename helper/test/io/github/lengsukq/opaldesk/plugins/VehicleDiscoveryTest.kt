package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class VehicleDiscoveryTest {
    @Test fun carlinkIncludesUnnamedServiceAdvertisements() {
        for (uuid in listOf("2abcc850-9935-4f8a-ba84-123456789100", "0000fcfb-0000-1000-8000-00805f9b34fb")) {
            assertEquals(Id.ICCOA, vehicleHint(true, null, listOf(UUID.fromString(uuid)), false))
        }
        assertEquals(Id.ICCOA, vehicleHint(true, "Car-Link 02", emptyList(), false))
    }

    @Test fun classicCarAudioAndAccessoryServicesAreHints() {
        assertEquals(Id.CARPLAY, vehicleHint(false, "Radio", emptyList(), true))
        assertEquals(Id.CARPLAY, vehicleHint(false, null,
            listOf(UUID.fromString("00000000-deca-fade-deca-deafdecacaff")), false))
        assertEquals(Id.CARPLAY, vehicleHint(false, "My CarPlay", emptyList(), false))
    }

    @Test fun unrelatedDevicesAndWrongTransportsStayQuiet() {
        assertNull(vehicleHint(false, "Headphones", emptyList(), false))
        assertNull(vehicleHint(true, "CarPlay", emptyList(), false))
        assertNull(vehicleHint(false, "ICCOA", emptyList(), false))
        assertNull(vehicleHint(true, null, emptyList(), false))
    }
}
