package io.github.lengsukq.opaldesk.settings

import org.junit.Assert.*
import org.junit.Test

class DexSettingsPersonalizationTest {
    @Test fun storedOrderUsesStableIdsAndAppendsMissingOrNewCategories() {
        val prefs = DexSettingsPersonalizationPolicy.decode(
            "WINDOWS,unknown,DOCK,WINDOWS", "WIFI,NOT_A_SETTING,DOCK_EDGE,WIFI,DOCK_RESET",
        )
        assertEquals(listOf(DexSettingsCategory.WINDOWS, DexSettingsCategory.DOCK), prefs.categories.take(2))
        assertEquals(DexSettingsCategory.entries.toSet(), prefs.categories.toSet())
        assertEquals(DexSettingsCategory.entries.size, prefs.categories.size)
        assertEquals(listOf(SettingId.WIFI, SettingId.DOCK_EDGE), prefs.shortcuts)
    }

    @Test fun defaultAndDeliberatelyEmptyQuickLinksStayDistinct() {
        assertEquals(DexSettingsPersonalization(), DexSettingsPersonalizationPolicy.decode(null, null))
        assertEquals(emptyList<SettingId>(), DexSettingsPersonalizationPolicy.decode(null, "").shortcuts)
        assertEquals(DexSettingsPersonalizationPolicy.defaultCategories,
            settingsNavigationGroups(DexSettingsCategory.entries, true).flatMap { it.second })
    }

    @Test fun aliasesDeduplicateAndUnsafeNonDestinationsCannotBePinned() {
        val prefs = DexSettingsPersonalization(shortcuts = emptyList())
            .pin(SettingId.APPEARANCE_WALLPAPER).pin(SettingId.THEME_WALLPAPER).pin(SettingId.DOCK_RESET)
        assertEquals(listOf(SettingId.THEME_WALLPAPER), prefs.shortcuts)
        assertTrue(prefs.unpin(SettingId.APPEARANCE_WALLPAPER).shortcuts.isEmpty())
    }

    @Test fun reorderingRespectsBoundsAndRoundTripsWithoutLocale() {
        val prefs = DexSettingsPersonalization().moveCategory(0, 1).moveShortcut(2, -1)
        assertEquals(DexSettingsCategory.THEME, prefs.categories.first())
        assertEquals(SettingId.KEY_BINDINGS, prefs.shortcuts[1])
        assertEquals(prefs, prefs.moveShortcut(0, -1).moveCategory(-1, 1))
        val decoded = DexSettingsPersonalizationPolicy.decode(
            prefs.categories.joinToString(",") { it.name }, prefs.shortcuts.joinToString(",") { it.name },
        )
        assertEquals(prefs, decoded)
        assertEquals(prefs.categories, settingsNavigationGroups(prefs.categories, false, true).single().second)
    }

    @Test fun addPickerSearchRespectsAvailabilityAndMaximum() {
        val prefs = DexSettingsPersonalization(shortcuts = emptyList())
        assertTrue(SettingId.HOST_SCREEN_POWER in DexSettingsPersonalizationPolicy.availableToPin(prefs, "screen power", true))
        assertTrue(DexSettingsPersonalizationPolicy.availableToPin(prefs, "screen power", false).isEmpty())
        val filled = DexSettingsPersonalizationPolicy.pinnable.fold(prefs) { acc, next -> acc.pin(next) }
        assertEquals(DexSettingsPersonalizationPolicy.MAX_SHORTCUTS, filled.shortcuts.size)
        val alreadyPinned = prefs.pin(SettingId.KEY_BINDINGS)
        assertTrue(SettingId.KEY_BINDINGS !in DexSettingsPersonalizationPolicy.availableToPin(alreadyPinned, "键鼠映射", true))
    }
    @Test fun dragTargetUsesVariableHeightCenterThresholdsAndClampsListEnds() {
        val centers = listOf(18f, 60f, 128f, 210f)
        assertEquals(1, DexSettingsDragPolicy.targetIndex(1, 65f, centers))
        assertEquals(3, DexSettingsDragPolicy.targetIndex(1, 300f, centers))
        assertEquals(0, DexSettingsDragPolicy.targetIndex(2, -50f, centers))
        assertNull(DexSettingsDragPolicy.targetIndex(1, Float.NaN, centers))
        assertNull(DexSettingsDragPolicy.targetIndex(1, 60f, listOf(30f, 20f)))
        val input = DexSettingsPersonalization()
        val moved = input.reorderCategories(0, 4)
        assertEquals(input.categories.first(), moved.categories[4])
        assertEquals(input.categories.drop(1).take(4), moved.categories.take(4))
        assertEquals(moved, moved.reorderCategories(4, 100))
    }

    @Test fun edgeScrollRespectsViewportAndDirection() {
        assertEquals(0f, DexSettingsDragPolicy.edgeScroll(100f, 0f, 200f, 40f, 10f), 0f)
        assertEquals(-5f, DexSettingsDragPolicy.edgeScroll(20f, 0f, 200f, 40f, 10f), .001f)
        assertEquals(5f, DexSettingsDragPolicy.edgeScroll(180f, 0f, 200f, 40f, 10f), .001f)
        assertEquals(0f, DexSettingsDragPolicy.edgeScroll(230f, 0f, 200f, 40f, 10f), 0f)
    }

}
