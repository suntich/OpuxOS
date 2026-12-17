package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.prefs.HomeWorkspaceLaunchModes
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostWorkspaceEntryPolicyTest {
    @Test fun homeTilesChooseEachModeWithoutWritingAnySlotDefault() {
        val expected = listOf(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.STAGE, WorkspaceLaunchMode.MULTITASK)
        val entries = HostWorkspaceEntry.entries
        val home = HomeWorkspaceLaunchModes()
        assertEquals(expected, entries.map { it.mode })
        assertEquals(3, entries.map { it.launchGlyph }.distinct().size)
        for (slotDefault in expected) {
            entries.forEach { entry ->
                home.choose(1, entry.mode)
                assertEquals(entry.mode, home.selected(1))
                assertEquals(entry.mode, WorkspaceLaunchMode.resolve(home.selected(1), slotDefault, false))
                assertEquals(slotDefault, WorkspaceLaunchMode.resolve(home.selected(2), slotDefault, false))
            }
            home.choose(1, null)
            assertNull(home.selected(1))
            assertEquals(slotDefault, WorkspaceLaunchMode.resolve(home.selected(1), slotDefault, false))
        }
    }

    @Test fun keepThreeEqualTargetsOnPhonesAndReserveCopySpaceOnWideScreens() {
        for (available in listOf(204f, 242f, 304f, 360f, 520f, 640f, 1024f)) {
            for (scale in listOf(1f, 1.4f, 2f)) {
                val row = hostWorkspaceRowWidth(available, scale)
                assertTrue((row - 16f) / 3 >= 48f)
                if (!hostHeroSideBySide(available, scale)) assertEquals(available, row, .001f)
                else assertTrue(available - row - 24f >= 200f * scale)
            }
        }
    }

    @Test fun selectorUsesTheReadyLocalEntryGate() {
        assertTrue(hostCanChooseWorkspaceMode(HostSessionStage.READY, true))
        for (stage in HostSessionStage.entries) {
            assertFalse(hostCanChooseWorkspaceMode(stage, false))
            if (stage != HostSessionStage.READY) assertFalse(hostCanChooseWorkspaceMode(stage, true))
        }
    }
}
