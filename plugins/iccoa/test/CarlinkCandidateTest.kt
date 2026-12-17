package io.github.lengsukq.opaldesk.extensions.iccoa

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class CarlinkCandidateTest {
    @Test fun rejectsLookalikeServiceIds() {
        assertTrue(isCarlinkService(CARLINK_SERVICE))
        assertTrue(isCarlinkService(UUID.fromString("0000fcfb-0000-1000-8000-00805f9b34fb")))
        assertFalse(isCarlinkService(UUID.fromString("0000fcfb-0000-1000-8000-00805f9b34fa")))
    }

    @Test fun keepsNameOnlyCandidatesButLabelsServiceAnnouncementsWithoutFullAddress() {
        val id = "12:34:56:78:9A:BC"
        assertEquals("Auto · 9A:BC", carlinkLabel("Auto", id, false))
        assertEquals("ICCOA · Auto · 9A:BC", carlinkLabel("Auto", id, true))
        assertEquals("ICCOA · Carlink · 9A:BC", carlinkLabel(" ", id, true))
    }

    @Test fun aNameCannotSupplyTheServiceMarkerOrReorderTheAddress() {
        val label = carlinkLabel("ICCOA · A\nB\u202eC", "12:34:56:78:9A:BC", false)
        assertEquals("「ICCOA · ABC」 · 9A:BC", label)
        assertFalse(label.startsWith("ICCOA · "))
    }
}
