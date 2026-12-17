package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.bar.BarIconStyle
import org.junit.Assert.*
import org.junit.Test

class WindowChromeStyleTest {
    @Test fun legacyProfileKeepsClassicAndUnknownValuesDoNotShowSetup() {
        val legacy = ProfileConfigStore.fromJson("""{"version":4,"profiles":[{"id":0,"name":"Legacy"}]}""")!!
        assertEquals(WindowChromeStyle.STANDARD, legacy.workingConfig.windowChromeStyle)
        assertEquals(WindowChromeStyle.STANDARD, WindowChromeStyle.fromSaved("FUTURE_STYLE"))
    }

    @Test fun newProfileChoiceRoundTripsAndDoesNotCopyToAnotherSlotOrSaveWorkingChanges() {
        val before = ProfileStoreState(loadRevision = 7).let {
            it.copy(workingConfig = it.workingConfig.copy(windowDpiScalePct = 160), hasUnsavedChanges = true)
        }
        val chosen = before.withSlotAppearance(0, 7, true) {
            WorkspaceSlotAppearance(WindowChromeStyle.MINIMAL, BarIconStyle.DUO, WorkspaceWallpaper.GLACIER)
        }!!
        assertEquals(WindowChromeStyle.MINIMAL, chosen.workingConfig.windowChromeStyle)
        assertEquals(160, chosen.workingConfig.windowDpiScalePct)
        assertEquals(100, chosen.slots[0].windowDpiScalePct)
        assertTrue(chosen.hasUnsavedChanges)
        assertNull(chosen.slots[1].windowChromeStyle)
        val disk = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(chosen))!!
        assertEquals(WindowChromeStyle.MINIMAL, disk.workingConfig.windowChromeStyle)
        assertEquals(BarIconStyle.DUO, disk.workingConfig.appearance.barIcons)
        assertEquals(WorkspaceWallpaper.GLACIER, disk.workingConfig.appearance.wallpaper)
        assertNull(disk.slots[1].windowChromeStyle)
        assertNull(disk.slots[1].appearance.barIcons)
        assertNull(disk.slots[1].appearance.wallpaper)
        val edited = chosen.withSlotAppearance(0, 7, false) { it.copy(wallpaper = WorkspaceWallpaper.SOLID) }!!
        assertEquals(WindowChromeStyle.MINIMAL, edited.workingConfig.windowChromeStyle)
        assertEquals(BarIconStyle.DUO, edited.workingConfig.appearance.barIcons)
        assertNull(chosen.withSlotAppearance(0, 7, true) { it.copy(windowChrome = WindowChromeStyle.STANDARD) })
    }

    @Test fun onlineWallpaperStoresOnlyCatalogIdAndRejectsEscapingCache() {
        val valid = WorkspaceSlotAppearance.fromSaved("MINIMAL", "DUO", "ONLINE", "many-glacier")
        assertEquals(WorkspaceWallpaper.ONLINE, valid.wallpaper)
        assertEquals("many-glacier", valid.onlineWallpaperId)
        val rows = ProfileConfigStore.defaultSlots().let { slots ->
            slots.map { if (it.id == 0) it.copy(appearance = valid) else it }
        }
        val restored = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(ProfileStoreState(slots = rows)))!!
        assertEquals(valid, restored.workingConfig.appearance)
        listOf("../escaped", "/tmp/image", "a".repeat(49), "bad.jpg", "Bad").forEach { id ->
            val rejected = WorkspaceSlotAppearance.fromSaved("MINIMAL", "DUO", "ONLINE", id)
            assertNull(rejected.wallpaper)
            assertNull(rejected.onlineWallpaperId)
        }
    }

    @Test fun staleEntryCannotOverwriteNewSlotAndSkipPersistsClassic() {
        val slots = ProfileConfigStore.defaultSlots()
        val before = ProfileStoreState(1, slots, slots[1], loadRevision = 8)
        assertNull(before.withSlotAppearance(0, 7, true) { it.copy(windowChrome = WindowChromeStyle.MINIMAL) })
        assertNull(before.withSlotAppearance(1, 7, true) { it.copy(windowChrome = WindowChromeStyle.MINIMAL) })
        val skipped = before.withSlotAppearance(1, 8, true) { it.copy(windowChrome = WindowChromeStyle.STANDARD) }!!
        val restored = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(skipped))!!
        assertEquals(WindowChromeStyle.STANDARD, restored.workingConfig.windowChromeStyle)
        assertNull(restored.slots[0].windowChromeStyle)
    }
}
