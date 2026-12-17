package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.plugins.OfficialPluginDownloads.Channel
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel.BETA
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel.STABLE
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PluginChannelsTest {
    private val direct = DownloadRoute.DIRECT
    private val cache = PluginReleaseCache()
    private fun release(channel: Channel, version: Long, route: DownloadRoute = direct) =
        OfficialPluginRelease(version, byteArrayOf(1, 2, 3), 0, channel, route)

    @Test fun stableAppNeverExposesBetaAndBetaAppRespectsExplicitChoice() {
        assertEquals(STABLE, PluginFeed.resolve(STABLE, BETA.name, direct).track)
        assertEquals(BETA, PluginFeed.resolve(BETA, null, direct).track)
        assertEquals(STABLE, PluginFeed.resolve(BETA, STABLE.name, direct).track)
        assertEquals(STABLE, PluginFeed.resolve(BETA, "unknown", direct).track)
        val stable = cache.select(STABLE, BETA.name, direct)
        assertFalse(stable.allowBeta)
        assertTrue(cache.select(BETA, STABLE.name, direct).allowBeta)
        assertNotSame(stable, cache.state.value.session)
    }

    @Test fun channelAndRouteChangesRetireOldWritersEvenAfterSwitchingBack() {
        val a = cache.select(BETA, null, direct)
        assertTrue(cache.publish(a, "moonlight", release(Channel.BETA, 5)))
        val b = cache.select(BETA, STABLE.name, direct)
        assertTrue(cache.state.value.releases.isEmpty())
        assertFalse(cache.publish(b, "moonlight", release(Channel.BETA, 6)))
        assertTrue(cache.publish(b, "moonlight", release(Channel.REPOSITORY, 4)))
        val next = cache.select(BETA, null, direct)
        assertFalse(cache.publish(a, "moonlight", release(Channel.BETA, 7)))
        assertEquals(5L, cache.state.value.releases["moonlight"]?.version)
        assertFalse(cache.publish(next, "moonlight", release(Channel.BETA, 8, DownloadRoute.PROXY_1)))
        cache.select(BETA, null, DownloadRoute.PROXY_1)
        assertTrue(cache.state.value.releases.isEmpty())
        assertFalse(cache.publish(next, "moonlight", release(Channel.BETA, 9)))
        cache.select(STABLE, BETA.name, direct)
        assertEquals(4L, cache.state.value.releases["moonlight"]?.version)
    }

    @Test fun manifestAndPayloadStayOnTheirExactChannelAcrossAllDownloadRoutes() {
        for (plugin in OfficialPluginCatalog.entries) {
            val id = plugin.id
            val base = "https://raw.githubusercontent.com/Su163/OpalDesk/plugin-beta/plugins/dist-beta"
            val beta = OfficialPluginDownloads.assetUrl(id, Channel.BETA)
            val stable = OfficialPluginDownloads.assetUrl(id, Channel.REPOSITORY)
            assertEquals("$base/$id/opaldesk-$id.oplugin", beta)
            for (route in DownloadRoute.entries) {
                for (suffix in listOf("", ".manifest")) {
                    val source = beta + suffix
                    val routed = OfficialPluginDownloads.routedUrl(source, route)
                    assertTrue(OfficialPluginDownloads.allowedForRoute(routed, route, source))
                    assertFalse(OfficialPluginDownloads.allowedForRoute(URI(stable + suffix), route, source))
                    assertFalse(OfficialPluginDownloads.allowedForRoute(URI(source), route, stable + suffix))
                    assertFalse(OfficialPluginDownloads.allowedForRoute(URI("$source?redirect=1"), route, source))
                    assertFalse(OfficialPluginDownloads.allowedForRoute(
                        URI("https://github.com/Su163/OpalDesk/releases"), route, source))
                }
            }
            assertFalse(OfficialPluginDownloads.allowed(URI(beta.replace("/plugin-beta/", "/main/"))))
        }
    }

    @Test fun betaEmptyAndErrorNeverFallThroughToStableOrLegacy() {
        for (error in listOf(OfficialPluginDownloads.NotPublished(), IOException("HTTP 503"))) {
            val attempted = mutableListOf<Channel>()
            val thrown = assertThrows(IOException::class.java) {
                runBlocking {
                    OfficialPluginDownloads.lookup("moonlight", BETA) { attempted += it; throw error }
                }
            }
            assertSame(error, thrown)
            assertEquals(listOf(Channel.BETA), attempted)
        }
    }

    @Test fun missingStableMetadataRetainsOnlyItsOriginalLegacyRoute() {
        val result = runBlocking {
            OfficialPluginDownloads.lookup("ipv6", STABLE) {
                if (it == Channel.REPOSITORY) throw OfficialPluginDownloads.NotPublished()
                byteArrayOf(1)
            }
        }
        assertEquals(Channel.LEGACY, result.channel)
        assertEquals(STABLE, result.channel.track)
    }

    @Test fun manualPackagesCannotCrossChannelOrBypassTheHostApiRange() {
        fun fixture(magic: String, api: Int) = ByteArrayOutputStream().also { stream ->
            DataOutputStream(stream).use { out ->
                fun field(value: String) { out.writeByte(value.length); out.writeBytes(value) }
                out.writeBytes(magic)
                field("moonlight")
                out.writeLong(1000004)
                out.writeInt(api)
                field("arm64-v8a")
                out.writeLong(64)
                field("0".repeat(64))
                out.writeShort(70)
                out.write(ByteArray(70))
            }
        }.toByteArray()
        val beta = fixture("OPB1", 4)
        assertArrayEquals(beta, OfficialPluginImport.header(beta.inputStream(), "moonlight", BETA))
        assertThrows(OfficialPluginImport.ChannelMismatch::class.java) {
            OfficialPluginImport.header(beta.inputStream(), "moonlight", STABLE)
        }
        assertThrows(OfficialPluginImport.ChannelMismatch::class.java) {
            OfficialPluginImport.header(fixture("OPL1", 4).inputStream(), "moonlight", BETA)
        }
        for (api in listOf(3, 5)) {
            assertThrows(OfficialPluginImport.UnsupportedApi::class.java) {
                OfficialPluginImport.header(fixture("OPB1", api).inputStream(), "moonlight", BETA)
            }
        }
    }

    @Test fun channelRemindersNeverSuppressEachOtherAndDowngradesAreNotUpdates() {
        val key = OfficialPluginUpdateChecker.reminderKey("ipv6", STABLE)
        assertEquals("ipv6", key)
        assertNotEquals(key, OfficialPluginUpdateChecker.reminderKey("ipv6", BETA))
        assertFalse(OfficialPluginVersion.hasUpdate(1000004, 1000003))
        assertFalse(OfficialPluginVersion.hasUpdate(1000004, 1000004))
        assertTrue(OfficialPluginVersion.hasUpdate(1000004, 1000005))
    }
}
