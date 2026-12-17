package io.github.lengsukq.opaldesk.cast

import io.github.lengsukq.opaldesk.net.CastDesktopEnd
import io.github.lengsukq.opaldesk.window.CastFullscreenActions
import io.github.lengsukq.opaldesk.window.CastToolbarVisibility
import io.github.lengsukq.opaldesk.window.castFullscreenActions
import io.github.lengsukq.opaldesk.window.castToolbarVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastReceiverControlsTest {
    @Test fun hiddenSettingRemovesBothVariantsUntilRecovery() {
        assertEquals(CastToolbarVisibility.HIDDEN, castToolbarVisibility(false, true, false))
        assertEquals(CastToolbarVisibility.HIDDEN, castToolbarVisibility(false, false, false))
        assertEquals(CastToolbarVisibility.COLLAPSED, castToolbarVisibility(false, false, true))
        assertEquals(CastToolbarVisibility.EXPANDED, castToolbarVisibility(false, true, true))
    }

    @Test fun enabledSettingPreservesExistingToolbarStates() {
        assertEquals(CastToolbarVisibility.COLLAPSED, castToolbarVisibility(true, false, false))
        assertEquals(CastToolbarVisibility.EXPANDED, castToolbarVisibility(true, true, false))
    }

    @Test fun hiddenFullscreenExitsAreIndependent() {
        val hidden = CastToolbarVisibility.HIDDEN
        assertEquals(CastFullscreenActions(true, true), castFullscreenActions(hidden, true, true, true))
        assertEquals(CastFullscreenActions(false, true), castFullscreenActions(hidden, true, false, true))
        assertEquals(CastFullscreenActions(true, false), castFullscreenActions(hidden, true, true, false))
        assertEquals(CastFullscreenActions(false, false), castFullscreenActions(hidden, false, true, true))
        assertEquals(CastFullscreenActions(false, false),
            castFullscreenActions(CastToolbarVisibility.EXPANDED, true, true, true))
    }

    @Test fun normalEndRequiresApprovedCurrentDesktopStream() {
        val desktop = CastDesktopEnd(true, DEX)
        assertFalse(desktop.acceptState(DEX, END))
        desktop.authorize()
        assertFalse(desktop.acceptState(DEX, "unknown_reason"))
        assertTrue(desktop.acceptState(DEX, END))
        val standalone = CastDesktopEnd(false, DEX)
        standalone.authorize()
        assertFalse(standalone.acceptState(DEX, END))
    }

    @Test fun terminalSnapshotMustExplicitlyNameDexAndDoesNotDependOnOldMode() {
        val desktop = CastDesktopEnd(true, DEX)
        desktop.authorize()
        assertFalse(desktop.acceptState(null, END))
        assertFalse(desktop.acceptState(MIRROR, END))
        assertFalse(desktop.acceptState(MIRROR, ""))
        assertTrue(desktop.acceptState(DEX, END))
    }

    private companion object {
        const val DEX = 0
        const val MIRROR = 1
        const val END = "dex_user_exit"
    }
}
