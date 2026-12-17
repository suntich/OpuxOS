package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.SettingSearchTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingIdTest {
    @Test fun everySettingCanBeFoundInBothLanguagesWithoutChangingIdentity() {
        for (id in SettingId.entries) {
            for (zh in listOf(true, false)) {
                assertTrue(id.name, id in DexSettingsSearchIndex.search(id.title(zh), connected = true))
            }
            assertEquals(id.name, id.anchor, id.anchor.anchor)
        }
    }

    @Test fun renamedLabelsAndAliasesResolveToTheSameControl() {
        val search = DexSettingsSearchIndex
        assertEquals(SettingId.MOUSE_INPUT, search.search("鼠标兼容模式").single())
        assertEquals(SettingId.MOUSE_INPUT, search.search("Mouse Input Mode").single())
        assertEquals(SettingId.BAR_APPEARANCE, search.search("菜单栏 电池").single())
        assertEquals(SettingId.CUSTOM_WALLPAPER, search.search("video wallpaper").single().anchor)
        assertEquals(SettingId.IPV6, search.search("DDNS").single().anchor)
        assertEquals(DexSettingsCategory.INPUT_IME, search.search("启用多指手势").single().category)
    }

    @Test fun translatedMotionQueriesRouteToSpecificThemeControls() {
        val cases = mapOf(
            "窗口动画速度" to SettingId.CHROME_SPEED,
            "Animation SPEED" to SettingId.CHROME_SPEED,
            "收缩幅度" to SettingId.CHROME_SHRINK,
            "shrink on close" to SettingId.CHROME_SHRINK,
            "玻璃透明度" to SettingId.CHROME_GLASS,
            "glass transparency" to SettingId.CHROME_GLASS,
        )
        for ((query, id) in cases) {
            val result = DexSettingsSearchIndex.search(query).single()
            assertEquals(query, id, result)
            assertEquals(query, DexSettingsCategory.THEME, result.category)
        }
    }

    @Test fun aNewSelectionIsDistinctEvenIfLabelsAreIdentical() {
        val results = DexSettingsSearchIndex.search("主题与壁纸")
        assertEquals(setOf(DexSettingsCategory.THEME, DexSettingsCategory.APPEARANCE), results.map { it.category }.toSet())
        val first = SettingSearchTarget(results.first(), 1)
        assertNotEquals(first, SettingSearchTarget(results.last(), 1))
        assertNotEquals(first, first.copy(sequence = 2))
        assertEquals(first.id.anchor, results.last().anchor)
    }

    @Test fun hostPowerIsOnlyOfferedWhenItsRowExists() {
        val search = DexSettingsSearchIndex
        assertTrue(search.search("Host Screen Power", connected = false).isEmpty())
        assertEquals(SettingId.HOST_SCREEN_POWER, search.search("手机主屏电源", connected = true).single())
        assertTrue(search.search("  ").isEmpty())
    }
}
