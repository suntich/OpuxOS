package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpalModalPortalPolicyTest {

    @Test
    fun `never uses native Dialog when compose portal is present or inside Presentation window context`() {
        assertFalse(
            OpalModalWindowPolicy.shouldRenderViaNativeDialog(
                hasComposePortal = true,
                isPresentationWindowContext = false,
            ),
        )
        assertFalse(
            OpalModalWindowPolicy.shouldRenderViaNativeDialog(
                hasComposePortal = true,
                isPresentationWindowContext = true,
            ),
        )
        assertFalse(
            OpalModalWindowPolicy.shouldRenderViaNativeDialog(
                hasComposePortal = false,
                isPresentationWindowContext = true,
            ),
        )
        assertTrue(
            OpalModalWindowPolicy.shouldRenderViaNativeDialog(
                hasComposePortal = false,
                isPresentationWindowContext = false,
            ),
        )
    }

    @Test
    fun `portal controller tracks LIFO modals respects dismissible and cleans up on remove`() {
        val controller = OpalModalPortalController()
        assertFalse(controller.hasOpenModal)
        assertFalse(controller.dismissTop())

        var firstDismissCount = 0
        var secondDismissCount = 0
        controller.upsert(
            modalKey = "report",
            dismissible = false,
            onDismissRequest = { firstDismissCount++ },
            content = {},
        )
        assertTrue(controller.hasOpenModal)
        // Non-dismissible modal still intercepts back (returns true) without firing callback
        assertTrue(controller.dismissTop())
        assertEquals(0, firstDismissCount)

        controller.upsert(
            modalKey = "binding",
            dismissible = true,
            onDismissRequest = { secondDismissCount++ },
            content = {},
        )
        assertEquals(2, controller.entries.size)
        assertTrue(controller.dismissTop())
        assertEquals(1, secondDismissCount)
        assertEquals(0, firstDismissCount)

        // Updating existing key preserves order without duplicating entries
        controller.upsert(
            modalKey = "report",
            dismissible = true,
            onDismissRequest = { firstDismissCount++ },
            content = {},
        )
        assertEquals(2, controller.entries.size)

        controller.remove("binding")
        assertTrue(controller.dismissTop())
        assertEquals(1, firstDismissCount)
        controller.remove("report")
        assertFalse(controller.hasOpenModal)
    }
}
