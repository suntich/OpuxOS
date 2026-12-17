package io.github.lengsukq.opaldesk.download

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route
import io.github.lengsukq.opaldesk.guide.OpalGuidePolicy
import io.github.lengsukq.opaldesk.update.AppUpdateLogic
import java.net.CookieHandler
import java.net.CookieManager
import org.junit.Assert.*
import org.junit.Test

class GitHubDownloadRoutesTest {
    private val raw = "https://raw.githubusercontent.com/lengsukq/OpalDesk/"
    private val thumb = raw + "e".repeat(40) + "/thumbnails/swiftcurrent.jpg"
    private val apk = "https://github.com/lengsukq/OpalDesk/releases/download/v1.0.42/OpalDesk_v1.0.42.apk"
    private val beta = "https://github.com/Su163/OpalDesk/releases/download/beta-v1.0.43-r6/v1.0.43-r6-OpalDesk.apk"

    @Test fun oldSelectionsDoNotMoveAndGarbageDoesNotEnableMirrors() {
        assertEquals(Route.DIRECT, Route.fromIndex(0))
        assertEquals("gh-proxy.com", Route.fromIndex(1).host)
        assertEquals("ghfast.top", Route.fromIndex(2).host)
        for (route in Route.entries) assertEquals(route, Route.fromIndex(route.index))
        assertEquals(Route.DIRECT, Route.fromIndex(9999))
        assertEquals(Route.DIRECT, Route.fromIndex(-1))
        assertEquals(thumb, GitHubDownloadRoutes.wallpaperUrl(thumb, "https://evil.test/"))
        assertEquals(thumb, GitHubDownloadRoutes.wallpaperUrl(thumb, Route.PROXY_2.id))
    }

    @Test fun channelIdsDoNotDependOnTheDisplayedOrder() {
        assertEquals(Route.entries.toSet(), GitHubDownloadRoutes.updateRoutes.toSet())
        assertEquals(listOf(0, 3, 1), GitHubDownloadRoutes.wallpaperRoutes.map { it.index })
        assertFalse(GitHubDownloadRoutes.wallpaperRoutes.contains(Route.PROXY_2))
        val cast = apk.replace("OpalDesk_v", "OpalCast_v")
        assertTrue(GitHubDownloadRoutes.isReleaseHop(cast, cast, Route.DIRECT))
        assertFalse(GitHubDownloadRoutes.isReleaseHop(Route.PROXY_1.proxyPrefix + cast, cast, Route.DIRECT))
    }

    @Test fun onlyPinnedPublicJpegsUseTheChosenWallpaperRoute() {
        for (route in GitHubDownloadRoutes.wallpaperRoutes) {
            for (source in listOf(thumb, thumb.replace("thumbnails", "originals"))) {
                val result = GitHubDownloadRoutes.wallpaperUrl(source, route.id)
                assertEquals(route.proxyPrefix + source, result)
                val conn = GitHubDownloadRoutes.openPublic(result)
                try {
                    assertFalse(conn.instanceFollowRedirects)
                    assertFalse(conn.useCaches)
                    assertEquals("GET", conn.requestMethod)
                    assertFalse(conn.requestProperties.keys.any {
                        it.lowercase() in setOf("authorization", "proxy-authorization", "cookie", "referer")
                    })
                } finally { conn.disconnect() }
            }
            for (invalid in listOf(
                thumb.replace("https:", "http:"), thumb.replace("https://", "https://user:pass@"),
                thumb.replace(".com/", ".com:8443/"), thumb.replace(".com/", ".com.evil.test/"),
                thumb.replace("e".repeat(40), "main"), thumb.replace("OpalDesk", "Private"),
                thumb.replace("thumbnails", "../thumbnails"), thumb.replace("jpg", "html"),
                thumb.replace("swiftcurrent", "%2e%2e%2fprivate"), thumb + "?token=hidden",
                thumb + "#fragment", Route.PROXY_1.proxyPrefix + thumb, "https://gh.io/example",
            )) assertThrows(IllegalArgumentException::class.java) {
                GitHubDownloadRoutes.wallpaperUrl(invalid, route.id)
            }
        }
    }

    @Test fun appNeverForwardsCredentialsOrPrivateLocationsAndRejectsCrossMirrorRedirects() {
        val asset = "https://release-assets.githubusercontent.com/github-production-release-asset/123?sig=temporary"
        for (route in Route.entries) {
            for (original in listOf(apk, beta)) {
                val url = GitHubDownloadRoutes.apkUrl(original, route)
                assertEquals(route.proxyPrefix + original, url)
                assertTrue(GitHubDownloadRoutes.isReleaseHop(url, original, route))
                assertTrue(GitHubDownloadRoutes.isReleaseHop(asset, original, route))
                for (rejected in listOf(
                    original.replace("OpalDesk/", "Private/"), original + "?access_token=abc",
                    original + "#pass", original.replace("//github", "//p@github"),
                    original.replace("github.com", "github.com:8443"), "https://evil.test/asset",
                    "https://other.githubusercontent.com/path", "https://github.com/other/private",
                    Route.PROXY_1.proxyPrefix + asset, "https://api.github.com/repos/lengsukq/OpalDesk",
                )) {
                    assertFalse(GitHubDownloadRoutes.isReleaseHop(rejected, original, route))
                    assertThrows(IllegalArgumentException::class.java) { GitHubDownloadRoutes.apkUrl(rejected, route) }
                }
                for (other in Route.entries.filter { it != route && it != Route.DIRECT })
                    assertFalse(GitHubDownloadRoutes.isReleaseHop(GitHubDownloadRoutes.apkUrl(original, other), original, route))
            }
        }
    }

    @Test fun ambientCookiesAreNeverSentAndSignedRedirectIsNeverWrapped() {
        val before = CookieHandler.getDefault()
        try {
            CookieHandler.setDefault(CookieManager())
            assertThrows(IllegalStateException::class.java) {
                GitHubDownloadRoutes.openPublic(GitHubDownloadRoutes.wallpaperUrl(thumb, Route.PROXY_1.id))
            }
        } finally { CookieHandler.setDefault(before) }
        assertThrows(IllegalArgumentException::class.java) {
            GitHubDownloadRoutes.openPublic(Route.PROXY_1.proxyPrefix + "https://objects.githubusercontent.com/file?token=123")
        }
    }

    @Test fun officialDigestCannotBeReplacedOrOmitted() {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val trusted = digest.digest("official".toByteArray())
        val hex = trusted.joinToString("") { "%02x".format(it) }
        assertTrue(AppUpdateLogic.verifiedDigest(hex, trusted))
        assertFalse(AppUpdateLogic.verifiedDigest(hex, digest.digest("unexpected".toByteArray())))
        assertFalse(AppUpdateLogic.verifiedDigest(null, trusted))
        assertFalse(AppUpdateLogic.verifiedDigest("", trusted))
        assertFalse(AppUpdateLogic.verifiedDigest("00", byteArrayOf(0)))
    }

    @Test fun noAutomaticMirrorFallbackOrUserInfoOnReleaseHosts() {
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://private:secret@github.com/file"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://github.com:8844/file"))
        assertFalse(AppUpdateLogic.isAllowedReleaseUrl("https://anything.githubusercontent.com/file"))
        assertFalse(OpalGuidePolicy.isAllowedFetchUrl(Route.PROXY_1.proxyPrefix + "https://evil.test/file"))
        assertFalse(OpalGuidePolicy.isAllowedFetchUrl(GitHubDownloadRoutes.GUIDE_RAW + "?token=hidden"))
    }
}
