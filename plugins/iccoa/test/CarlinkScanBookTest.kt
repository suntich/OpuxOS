package io.github.lengsukq.opaldesk.extensions.iccoa

import org.junit.Assert.*
import org.junit.Test

class CarlinkScanBookTest {
    private val id = "00:11:22:33:44:55"

    @Test fun lateNameAndLateServiceProduceTheSameReceiver() {
        val nameFirst = CarlinkScanBook()
        assertNull(nameFirst.update(id, "", false))
        assertEquals("Unit · 44:55", nameFirst.update(id, "Unit", false))
        val complete = nameFirst.update(id, null, true)
        assertEquals("ICCOA · Unit · 44:55", complete)
        val serviceFirst = CarlinkScanBook()
        assertNotNull(serviceFirst.update(id, null, true))
        assertEquals(complete, serviceFirst.update(id, "Unit", false))
        assertNull(serviceFirst.update(id, null, false))
        assertNull(serviceFirst.update(id, "Unit", true))
    }

    @Test fun parkingLotRetainsSpaceForReceiversAndPromotions() {
        val book = CarlinkScanBook()
        repeat(MAX_GENERIC_CANDIDATES) { assertNotNull(book.update(it.toString(), "Device", false)) }
        assertNull(book.update(id, "Device", false))
        for (n in MAX_GENERIC_CANDIDATES until MAX_CANDIDATES) {
            assertNotNull(book.update(n.toString(), null, true))
        }
        assertNull(book.update(id, null, true))
        assertTrue(book.update("0", null, true)!!.startsWith("ICCOA · Device"))
    }
}
