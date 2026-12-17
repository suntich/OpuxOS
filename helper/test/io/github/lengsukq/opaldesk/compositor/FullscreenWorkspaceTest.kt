package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullscreenWorkspaceTest {
    @Test fun settingsRetainedButHiddenUntilExitOrExplicitReopen() {
        val ui = WorkspaceUiState(0L)
        ui.openDexSettings()
        assertTrue(ui.hasAnyOpenOverlay())
        assertFalse(ui.canPresentSettings(12)) // Before the first fullscreen SideEffect.
        ui.onFullscreenOwnerChanged(12)
        assertTrue(ui.dexSettingsRunning)
        assertFalse(ui.dexSettingsFocused)
        assertFalse(ui.canPresentSettings())
        assertFalse(ui.hasAnyOpenOverlay())

        ui.openDexSettings()
        ui.onFullscreenOwnerChanged(12)
        assertTrue(ui.canPresentSettings())
        assertTrue(ui.dexSettingsFocused)
        ui.onFullscreenOwnerChanged(13)
        assertFalse(ui.canPresentSettings())

        ui.onFullscreenOwnerChanged(null)
        assertTrue(ui.canPresentSettings())
        assertFalse(ui.dexSettingsFocused)
        assertTrue(ui.hasAnyOpenOverlay())
    }
}
