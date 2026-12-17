package io.github.lengsukq.opaldesk.plugins

import java.net.URI
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import org.junit.Assert.*
import org.junit.Test

class OfficialPluginDownloadsTest {
    @Test fun mirrorsWrapOnlyValidatedOfficialSourcesAndRejectForeignRedirects() {
        for (id in listOf("moonlight", "ipv6", "carplay", "iccoa", "airplay")) {
            for (suffix in listOf("", ".manifest")) {
                val source = OfficialPluginDownloads.repositoryUrl(id) + suffix
                for (route in DownloadRoute.entries) {
                    val uri = OfficialPluginDownloads.routedUrl(source, route)
                    assertEquals(route.proxyPrefix + source, uri.toString())
                    assertTrue(OfficialPluginDownloads.allowedForRoute(uri, route, source))
                    assertFalse(OfficialPluginDownloads.allowedForRoute(URI("https://evil.test/file"), route, source))
                    assertFalse(OfficialPluginDownloads.allowedForRoute(URI("https://ghfast.top/https://evil.test/file"), route, source))
                    assertThrows(java.io.IOException::class.java) {
                        OfficialPluginDownloads.routedUrl("https://raw.githubusercontent.com/other/repo/main/file", route)
                    }
                }
            }
        }
        val source = OfficialPluginDownloads.MOONLIGHT_URL
        val proxy = OfficialPluginDownloads.routedUrl(source, DownloadRoute.PROXY_1)
        assertFalse(OfficialPluginDownloads.allowedForRoute(proxy, DownloadRoute.PROXY_2, source))
        assertFalse(OfficialPluginDownloads.allowedForRoute(proxy, DownloadRoute.DIRECT, source))
    }

    @Test fun onlyListedLegacyPluginsCanReachSignedAssetRedirects() {
        val legacy = OfficialPluginDownloads.assetUrl("ipv6", OfficialPluginDownloads.Channel.LEGACY)
        val asset = URI("https://release-assets.githubusercontent.com/file?signature=temporary")
        for (route in DownloadRoute.entries) {
            assertTrue(OfficialPluginDownloads.allowedForRoute(asset, route, legacy))
            assertFalse(OfficialPluginDownloads.allowedForRoute(asset, route, OfficialPluginDownloads.IPV6_URL))
            assertFalse(OfficialPluginDownloads.allowedForRoute(URI(legacy + "?token=x"), route, legacy))
            for (bad in listOf(legacy.replace("ipv6", "unknown"), asset.toString(), legacy + "?token=x")) {
                assertThrows(java.io.IOException::class.java) { OfficialPluginDownloads.routedUrl(bad, route) }
            }
        }
    }

    @Test fun allRegisteredPluginsShareTheSameRepositoryChannel() {
        for (id in listOf("moonlight", "ipv6", "carplay", "iccoa", "airplay")) {
            val url = OfficialPluginDownloads.assetUrl(id, OfficialPluginDownloads.Channel.REPOSITORY)
            assertEquals("https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/$id/opaldesk-$id.oplugin", url)
            assertTrue(OfficialPluginDownloads.allowed(URI(url)))
            assertTrue(OfficialPluginDownloads.allowed(URI(url + ".manifest")))
        }
    }
    @Test fun packagePathIsBoundToSelectedManifestChannel() {
        assertEquals(OfficialPluginDownloads.MOONLIGHT_URL,
            OfficialPluginDownloads.assetUrl("moonlight", OfficialPluginDownloads.Channel.REPOSITORY))
        assertEquals("https://github.com/lengsukq/OpalDesk/releases/download/plugins-moonlight/opaldesk-moonlight.oplugin",
            OfficialPluginDownloads.assetUrl("moonlight", OfficialPluginDownloads.Channel.LEGACY))
        assertThrows(java.io.IOException::class.java) {
            OfficialPluginDownloads.assetUrl("unknown", OfficialPluginDownloads.Channel.REPOSITORY)
        }
    }
    @Test fun allowsOnlyHttpsOfficialDownloadHosts() {
        assertTrue(OfficialPluginDownloads.allowed(URI(OfficialPluginDownloads.MOONLIGHT_URL)))
        assertTrue(OfficialPluginDownloads.allowed(URI(OfficialPluginDownloads.IPV6_URL + ".manifest")))
        assertTrue(OfficialPluginDownloads.allowed(URI("https://release-assets.githubusercontent.com/file?token=a")))
        listOf("http://github.com/file", "https://github.com.evil.test/file",
            "https://github.com@evil.test/file", "https://user@github.com/file",
            "https://github.com:8080/file", "https://raw.githubusercontent.com/file",
            OfficialPluginDownloads.MOONLIGHT_URL + "?ref=other",
            OfficialPluginDownloads.MOONLIGHT_URL.replace("lengsukq", "other"),
            OfficialPluginDownloads.MOONLIGHT_URL.replace("/main/", "/other/"),
            "https://github.com/file#fragment").forEach {
            assertFalse(it, OfficialPluginDownloads.allowed(URI(it)))
        }
    }
}
