package io.github.lengsukq.opaldesk.bar

import io.github.lengsukq.opaldesk.compositor.SystemTrayInfo
import io.github.lengsukq.opaldesk.settings.DexSettingsCategory
import io.github.lengsukq.opaldesk.settings.DexSettingsSearchIndex
import io.github.lengsukq.opaldesk.settings.SettingId
import org.junit.Assert.*
import org.junit.Test

class BarIconPreferencesTest {
    @Test fun newInstallAndOldSettingsKeepOriginalIconsAndBatteryPlacement() {
        assertEquals(TopBarAppearance(), TopBarAppearanceStore.restore(emptyMap<String, Any>()))
        for (display in BatteryDisplay.entries) {
            val appearance = TopBarAppearanceStore.restore(mapOf(
                "title" to "Work", "battery" to display.name, "clock" to "HOUR_12",
                "date" to false, "weekday" to false, "seconds" to true,
            ))
            assertEquals(TopBarAppearance("Work", display, ClockDisplay.HOUR_12, false, false, true), appearance)
        }
    }

    @Test fun eachPackAndOverrideRoundTripsWithoutMovingOtherControls() {
        for (preset in BarIconStyle.entries) {
            val base = BarIconPreferences(preset)
            for (item in BarIconPreferences.items(BarKind.TOP)) for (style in BarIconStyle.entries) {
                val changed = base.withStyle(BarKind.TOP, item.id, style)
                val restored = TopBarAppearanceStore.restore(mapOf(
                    "icon_styles" to changed.encode(), "battery" to BatteryDisplay.OUTSIDE.name,
                ))
                assertEquals(BatteryDisplay.OUTSIDE, restored.battery)
                assertEquals(changed, restored.icons)
                assertEquals(style, restored.icons.style(BarKind.TOP, item.id))
                assertEquals(preset, restored.icons.style(BarKind.DOCK, item.id))
                assertEquals(if (preset == style) 0 else 1, changed.customCount)
                assertEquals(base, changed.withStyle(BarKind.TOP, item.id, preset))
                assertEquals(changed, changed.withStyle(BarKind.TOP, item.id, style))
            }
        }
    }

    @Test fun differentBarsDoNotShareOverridesAndResetIsScoped() {
        val mixed = BarIconPreferences(BarIconStyle.ROUND)
            .withStyle(BarKind.TOP, "notification", BarIconStyle.DUO)
            .withStyle(BarKind.DOCK, "notification", BarIconStyle.CLASSIC)
            .withStyle(BarKind.TOP, "wifi", BarIconStyle.SOLID)
        val restored = BarIconPreferences.decode(mixed.encode())
        assertEquals(3, restored.customCount)
        assertEquals(BarIconStyle.DUO, restored.style(BarKind.TOP, "notification"))
        assertEquals(BarIconStyle.CLASSIC, restored.style(BarKind.DOCK, "notification"))
        val resetTop = restored.withStyle(BarKind.TOP, "notification", restored.preset)
        assertEquals(2, resetTop.customCount)
        assertEquals(BarIconStyle.CLASSIC, resetTop.style(BarKind.DOCK, "notification"))
        val before = TopBarAppearance("Developer", BatteryDisplay.INSIDE, ClockDisplay.HOUR_24, icons = mixed)
        val reset = before.copy(icons = BarIconPreferences())
        assertEquals(0, reset.icons.customCount)
        assertEquals(BarIconStyle.CLASSIC, reset.icons.preset)
        assertEquals(BatteryDisplay.INSIDE, reset.battery)
        assertEquals(ClockDisplay.HOUR_24, reset.clock)
        assertEquals("Developer", reset.title)
    }

    @Test fun invalidSettingsNeverDiscardUnrelatedFieldsOrCustomIcons() {
        val corrupted = """{"preset":"NEW_STYLE","items":{"TOP:wifi":"DUO","DOCK:search":"ROUND",
            "TOP:notification":"bad","TOP:app:example":"SOLID","TOP:clock":"DUO","TOP:screen":42}}"""
        val restored = TopBarAppearanceStore.restore(mapOf(
            "icon_styles" to corrupted, "clock" to 45, "battery" to "ICON", "title" to "Work", "seconds" to true,
        ))
        assertEquals(ClockDisplay.LEGACY, restored.clock)
        assertEquals("Work", restored.title)
        assertTrue(restored.showSeconds)
        assertEquals(BatteryDisplay.ICON, restored.battery)
        assertEquals(BarIconStyle.CLASSIC, restored.icons.preset)
        assertEquals(2, restored.icons.customCount)
        assertEquals(BarIconStyle.DUO, restored.icons.style(BarKind.TOP, "wifi"))
        assertEquals(BarIconStyle.ROUND, restored.icons.style(BarKind.DOCK, "search"))
        assertEquals(BarIconStyle.CLASSIC, restored.icons.style(BarKind.TOP, "notification"))
        for (value in listOf("broken", "", "[]", "{}", null, 10)) {
            val result = TopBarAppearanceStore.restore(mapOf("icon_styles" to value, "battery" to "OUTSIDE"))
            assertEquals(TopBarAppearance(battery = BatteryDisplay.OUTSIDE), result)
        }
    }

    @Test fun onlyRealGlyphsAreCustomizable() {
        val ids = BarIconPreferences.items(BarKind.TOP).map { it.id }
        assertEquals(setOf("wifi", "notification", "battery", "apps", "expose", "tile", "fullscreen",
            "search", "screen", "trackpad", "control"), ids.toSet())
        assertTrue(BarIconPreferences.items(BarKind.WINDOW).isEmpty())
        val base = BarIconPreferences()
        for (id in listOf("clock", "dpi", "slot", "title", "brand", "app:other")) {
            assertEquals(base, base.withStyle(BarKind.TOP, id, BarIconStyle.SOLID))
        }
        assertEquals(base, base.withStyle(BarKind.WINDOW, "fullscreen", BarIconStyle.DUO))
    }

    @Test fun connectivityDoesNotInventAnRssiReading() {
        val radio = SystemTrayInfo(wifiEnabled = true)
        assertEquals(TrayLink.HIDDEN, TrayNetworkMark.from(SystemTrayInfo()).link)
        assertEquals(TrayLink.DISCONNECTED, TrayNetworkMark.from(radio.copy(wifiSignalLevel = 3)).link)
        assertEquals(TrayLink.ETHERNET, TrayNetworkMark.from(radio.copy(ethernetConnected = true)).link)
        val connected = radio.copy(wifiConnected = true, ethernetConnected = true)
        for (strength in -2..5) {
            val mark = TrayNetworkMark.from(connected.copy(wifiSignalLevel = strength))
            assertEquals(TrayLink.WIFI, mark.link)
            assertEquals(strength.takeIf { it in 0..3 }, mark.strength)
            assertTrue(mark.description(true).contains("Wi-Fi"))
        }
    }

    @Test fun chargeAndUnknownLevelDoNotMasqueradeAsALowBattery() {
        for (level in -1..101) for (charging in listOf(false, true)) {
            val reading = BatteryReading.from(level, charging)
            assertEquals(level in 0..15 && !charging, reading.low)
            assertEquals(if (level in 0..100) "$level%" else "—", reading.outside)
            assertEquals(if (level in 0..100) level.toString() else "—", reading.inside)
            assertEquals(charging, reading.description(true).contains("充电"))
            assertEquals(charging, reading.description(false).contains("charging"))
        }
    }

    @Test fun appearanceCanBeFoundFromBothLocalesInExistingSettings() {
        for (query in listOf("图标风格", "WiFi", "菜单栏 电池", "icon style", "battery", "顶栏 通知")) {
            val results = DexSettingsSearchIndex.search(query)
            assertTrue(query, results.contains(SettingId.BAR_APPEARANCE))
            assertEquals(DexSettingsCategory.DOCK, SettingId.BAR_APPEARANCE.category)
        }
    }
}
