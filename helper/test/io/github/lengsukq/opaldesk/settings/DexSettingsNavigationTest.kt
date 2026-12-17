package io.github.lengsukq.opaldesk.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DexSettingsNavigationTest {
    @Test fun translatedTitlesRevealTheSameControlOnlyOnce() {
        for (id in SettingId.entries) {
            for (query in listOf(id.titleZh, id.titleEn)) {
                val hits = DexSettingsSearchIndex.destinations(query, connected = true)
                assertEquals(query, 1, hits.count { it.anchor == id.anchor })
                assertTrue(query, hits.all { it.category == it.anchor.category })
            }
        }
        assertEquals(
            listOf(SettingId.THEME_WALLPAPER),
            DexSettingsSearchIndex.destinations("主题与壁纸", connected = false),
        )
        assertTrue(DexSettingsSearchIndex.destinations("手机主屏电源", connected = false).isEmpty())
    }

    @Test fun searchAndPinsRespectFoldsWithoutChangingUnrelatedPanels() {
        val panels = DexSettingsDisclosures(isZh = true)
        for (id in SettingId.entries) {
            val parent = id.disclosureGroup ?: continue
            assertEquals(id.category, parent.category)
            assertEquals(parent, parent.disclosureGroup)
            panels.setExpanded(parent, false)
            assertFalse(panels.expanded(parent, initiallyExpanded = true))
            panels.reveal(id)
            assertTrue(panels.expanded(parent, initiallyExpanded = false))
            panels.setExpanded(parent, false)
        }
        panels.reveal(SettingId.DOCK_SETTINGS)
        assertTrue(panels.expanded(SettingId.BAR_LAYOUT, initiallyExpanded = false))
        assertFalse(panels.expanded(SettingId.BAR_APPEARANCE, initiallyExpanded = false))
        val fresh = DexSettingsDisclosures(isZh = false)
        assertFalse(fresh.expanded(SettingId.BAR_LAYOUT, initiallyExpanded = false))
        assertTrue(fresh.expanded(SettingId.STAGE_LAYOUT, initiallyExpanded = true))
    }

    @Test fun oldLabelsAndPinnedDestinationsFollowRelocatedSettings() {
        val expected = mapOf(
            "窗口输入注入后端" to SettingId.INPUT_BACKEND,
            "鼠标兼容模式" to SettingId.MOUSE_INPUT,
            "显示桌面设置图标" to SettingId.SETTINGS_ICON,
            "显示搜索图标" to SettingId.DOCK_SEARCH,
            "USB-C" to SettingId.WIRED_ROTATION,
            "伪息屏" to SettingId.BLACKOUT_MODE,
        )
        expected.forEach { (label, id) ->
            assertTrue(id in DexSettingsSearchIndex.destinations(label, connected = false))
        }
        val pinned = DexSettingsPersonalizationPolicy.decode(null, "BAR_LAYOUT,STAGE,MULTITASK,APPEARANCE_WALLPAPER")
        assertEquals(
            listOf(SettingId.BAR_LAYOUT, SettingId.STAGE, SettingId.MULTITASK, SettingId.THEME_WALLPAPER),
            pinned.shortcuts,
        )
        assertEquals(DexSettingsCategory.INPUT_IME, SettingId.INPUT_BACKEND.category)
        assertEquals(DexSettingsCategory.APPEARANCE, SettingId.SETTINGS_ICON.category)
        assertEquals(DexSettingsCategory.APPEARANCE, SettingId.KEEP_LAYOUT.category)
        assertEquals(DexSettingsCategory.APPEARANCE, SettingId.AUTO_DEX.category)
        assertTrue(SettingId.BAR_APPEARANCE in pinned.pin(SettingId.BAR_APPEARANCE).shortcuts)
    }
}
