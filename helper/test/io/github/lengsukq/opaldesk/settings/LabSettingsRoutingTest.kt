package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.prefs.DesktopAccent
import io.github.lengsukq.opaldesk.prefs.DesktopIconStyle
import io.github.lengsukq.opaldesk.prefs.DesktopThemeConfig
import io.github.lengsukq.opaldesk.prefs.withDefaultExternalNavigation
import io.github.lengsukq.opaldesk.search.ConsoleSearchCatalog
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys
import io.github.lengsukq.opaldesk.ui.ConsoleSettingsPage
import io.github.lengsukq.opaldesk.ui.LabEntry
import io.github.lengsukq.opaldesk.ui.withSettingsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LabSettingsRoutingTest {
    @Test fun allExperimentSearchAnchorsGoToTheSameHostPage() {
        for (entry in LabEntry.entries) {
            assertEquals(ConsoleSettingsPage.LABS, ConsoleSettingsPage.forSection(entry.consoleKey))
            val item = ConsoleSearchCatalog.buildSectionItems().single { it.sectionKey == entry.consoleKey }
            assertTrue(item.withSettingsDestination(false).subtitle.contains("Settings › Labs"))
        }
        assertEquals("tab2_usb_tether_beta", ConsoleSectionKeys.USB_TETHER_BETA)
    }

    @Test fun oldDexTermsResolveToTheirNewControlWithoutChangingStableSettings() {
        val routes = mapOf(
            "外接屏导航手势（Beta）" to SettingId.EXTERNAL_GESTURES,
            "原生外设路由（Beta）" to SettingId.PERIPHERAL_ROUTING,
            "Moonlight streaming" to SettingId.MOONLIGHT,
            "Receive with AV1 (Beta)" to SettingId.PREFER_AV1,
            "实验性 USB 网络共享" to SettingId.USB_TETHER,
        )
        for ((query, target) in routes) {
            assertEquals(query, target, DexSettingsSearchIndex.destinations(query, connected = false).single())
            assertEquals(DexSettingsCategory.LABS, target.category)
        }
        assertEquals(DexSettingsCategory.INPUT_IME, SettingId.GLOBAL_PERIPHERAL_BINDING.category)
        assertEquals(DexSettingsCategory.DISPLAY_CAST, SettingId.BITRATE.category)
        assertEquals(DexSettingsCategory.PLUGINS, SettingId.PLUGIN_CENTER.category)
    }

    @Test fun addingLabsMaintainsExistingDefaultGroupingAndUserOrder() {
        val defaults = DexSettingsPersonalizationPolicy.defaultCategories
        val prior = defaults.filterNot { it == DexSettingsCategory.LABS }
        val standard = DexSettingsPersonalizationPolicy.decode(prior.joinToString(","), "WIFI,DOCK_EDGE")
        assertEquals(defaults, standard.categories)
        assertEquals(listOf(SettingId.WIFI, SettingId.DOCK_EDGE), standard.shortcuts)
        val custom = prior.reversed()
        assertEquals(custom + DexSettingsCategory.LABS,
            DexSettingsPersonalizationPolicy.decode(custom.joinToString(","), null).categories)
    }

    @Test fun navigationResetDoesNotReplaceDesktopThemeOrStableGestures() {
        val base = DesktopThemeConfig(accent = DesktopAccent.GRAPHITE, iconStyle = DesktopIconStyle.MONOCHROME,
            localUiScale = 1.3f, desktopGestures = true)
        val optedIn = base.copy(externalNavigationGestures = true, externalNavigationEdgeDp = 21, externalFourFingerExit = true)
        assertEquals(base, optedIn.withDefaultExternalNavigation())
        assertEquals(base, base.withDefaultExternalNavigation())
    }
}
