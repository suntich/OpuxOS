package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.OfficialPluginState
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginStatus
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.settings.DexSettingsCategory
import io.github.lengsukq.opaldesk.settings.filterDexSettingsCategories
import org.junit.Assert.*
import org.junit.Test

class OfficialPluginCatalogTest {
    @Test fun idsAndVersionStateAreIndependent() {
        val moon = requireNotNull(OfficialPluginCatalog.find("moonlight"))
        val ipv6 = requireNotNull(OfficialPluginCatalog.find("ipv6"))
        assertEquals(Id.values().toSet(), OfficialPluginCatalog.entries.map { it.key }.toSet())
        assertEquals(listOf("carplay", "iccoa", "airplay"), OfficialPluginCatalog.entries.filter { it.localOnly }.map { it.id })
        val state = OfficialPluginState(mapOf(
            Id.IPV6 to OfficialPluginStatus(2000000, true, false, false),
            Id.MOONLIGHT to OfficialPluginStatus(1000000, true, false, false),
        ))
        assertFalse(requireNotNull(OfficialPluginCatalog.find("carplay")).supported(state))
        assertEquals(1000000L, moon.version(state))
        assertEquals(2000000L, ipv6.version(state))
        assertTrue(moon.supported(state))
        assertNull(OfficialPluginCatalog.find("../other"))
        assertEquals(OfficialPluginDownloads.MOONLIGHT_URL, moon.releaseUrl)
        assertEquals(OfficialPluginDownloads.IPV6_URL, ipv6.releaseUrl)
        assertTrue(filterDexSettingsCategories("moonlight").contains(DexSettingsCategory.PLUGINS))
    }
}
