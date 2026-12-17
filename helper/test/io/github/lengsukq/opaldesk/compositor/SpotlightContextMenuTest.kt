package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

class SpotlightContextMenuTest {
    @Test fun openingAndDismissingMenuKeepsSearchOpen() {
        val ui = WorkspaceUiState(0L)
        ui.showSpotlight = true
        ui.openSpotlightAppMenu("example.app", null, Offset(20f, 30f))
        assertTrue(ui.showSpotlight)
        assertEquals("example.app", ui.contextMenuTarget?.first)
        assertTrue(ui.dismissAnyOpenOverlay())
        assertNull(ui.contextMenuTarget)
        assertTrue(ui.showSpotlight)
        ui.dismissSpotlightLayer()
        assertFalse(ui.showSpotlight)
    }

    @Test fun staleContextRequestDoesNotReopenSearch() {
        val ui = WorkspaceUiState(0L)
        ui.openSpotlightAppMenu("example.app", null, Offset.Zero)
        assertNull(ui.contextMenuTarget)
        assertFalse(ui.showSpotlight)
    }
}
