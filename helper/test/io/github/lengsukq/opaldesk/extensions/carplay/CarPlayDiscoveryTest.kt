package io.github.lengsukq.opaldesk.extensions.carplay

import org.junit.Assert.*
import org.junit.Test

class CarPlayDiscoveryTest {
    @Test fun recognizesClassicReceiverHints() {
        assertTrue(carPlayCandidate("carplay 02", false, emptyList()))
        assertTrue(carPlayCandidate(null, true, emptyList()))
        assertTrue(carPlayCandidate(null, false, listOf("00000000-deca-fade-deca-deafdecacaff")))
        assertTrue(carPlayCandidate(null, false, listOf("2d8d2466-e14d-451c-88bc-7301abea291a")))
    }

    @Test fun ignoresUnrelatedDevices() {
        assertFalse(carPlayCandidate("Headphones", false, emptyList()))
        assertFalse(carPlayCandidate(null, false, listOf("0000fcfb-0000-1000-8000-00805f9b34fb")))
    }
}
