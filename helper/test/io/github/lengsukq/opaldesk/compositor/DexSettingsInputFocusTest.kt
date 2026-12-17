package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DexSettingsInputFocusTest {
    private class HostFocus : FocusManager {
        var clears = 0
        override fun clearFocus(force: Boolean) {
            assertTrue(force)
            clears++
        }
        override fun moveFocus(focusDirection: FocusDirection) = false
    }

    @Test fun appDownReleasesSearchBeforeNextPhysicalKeyWithoutClosingSettings() {
        val ui = WorkspaceUiState(0L)
        val host = HostFocus()
        ui.openDexSettings()
        ui.onDexSettingsGroupFocus(host, true)
        fun canForward() = WorkstationKeyDispatcher.shouldForwardKeyEventToFocusedWindow(
            action = KeyEvent.ACTION_DOWN, flags = 0, keyCode = KeyEvent.KEYCODE_A, metaState = 0,
            forwardImeSwitch = false, localComposeTextFieldFocused = host.clears == 0,
        )
        assertFalse(canForward())
        // The same synchronous handoff is used by app content, title bars, Dock and backdrop.
        ui.dexSettingsFocused = false
        assertTrue(canForward())
        assertTrue(ui.showDexSettings)
        assertFalse(ui.localOverlayNeedsFocus(false))
        ui.dexSettingsFocused = false
        assertEquals(1, host.clears)
    }

    @Test fun leavingSettingsDoesNotClearAnotherEditorsFocus() {
        val ui = WorkspaceUiState(0L)
        val host = HostFocus()
        ui.openDexSettings()
        ui.onDexSettingsGroupFocus(host, true)
        ui.dexSettingsFocused = true
        assertEquals(0, host.clears)
        ui.onDexSettingsGroupFocus(host, false)
        ui.dexSettingsFocused = false
        assertEquals(0, host.clears)
    }

    @Test fun staleHostDisposalCannotRemoveCurrentOwnerAndReopenDoesNotInheritIt() {
        val ui = WorkspaceUiState(0L)
        val oldHost = HostFocus()
        val newHost = HostFocus()
        ui.openDexSettings()
        ui.onDexSettingsGroupFocus(oldHost, true)
        ui.onDexSettingsGroupFocus(newHost, true)
        ui.onDexSettingsGroupFocus(oldHost, false)
        ui.minimizeDexSettings(ui.dexSettingsInitialCategory)
        ui.openDexSettings()
        ui.closeDexSettings()
        assertEquals(0, oldHost.clears)
        assertEquals(1, newHost.clears)
    }
}
