package io.github.lengsukq.opaldesk.download

import java.net.CookieHandler
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** Public, immutable request recipes. Never wrap an arbitrary URL or a GitHub redirect. */
object GitHubDownloadRoutes {
    const val DIRECT = "direct"
    const val GUIDE_RAW = "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/site/guide.json"
    const val GUIDE_PAGES = "https://lengsukq.github.io/OpalDesk/guide.json"

    // Index is persisted by older versions. Dropped/unknown values must not opt users into a mirror.
    enum class Route(val index: Int, val host: String) {
        DIRECT(0, "github.com"),
        PROXY_1(1, "gh-proxy.com"),
        PROXY_2(2, "ghfast.top"),
        GH_PROXY_ORG(3, "gh-proxy.org");

        val id: String get() = if (this == DIRECT) GitHubDownloadRoutes.DIRECT else host
        internal val proxyPrefix: String get() = if (this == DIRECT) "" else "https://$host/"

        companion object {
            fun fromIndex(index: Int): Route = entries.firstOrNull { it.index == index } ?: DIRECT
        }
    }

    // Raw + release support: https://gh-proxy.com/docs/quick-start/
    // Retain ghfast only as a legacy, explicit choice for updates/plugins. Never use it as a fallback.
    val wallpaperRoutes: List<Route> = listOf(Route.DIRECT, Route.GH_PROXY_ORG, Route.PROXY_1)
    val updateRoutes: List<Route> = wallpaperRoutes + Route.PROXY_2
    fun wallpaperRoute(id: String): Route = wallpaperRoutes.firstOrNull { it.id == id } ?: Route.DIRECT

    private val wallpaper = Regex(
        """https://raw\.githubusercontent\.com/lengsukq/OpalDesk/[0-9a-f]{40}/(?:thumbnails|originals)/[a-z0-9][a-z0-9_-]{0,95}\.jpg"""
    )
    private val apk = Regex(
        """https://github\.com/(?:lengsukq/OpalDesk/releases/download/v?\d+\.\d+\.\d+|Su163/OpalDesk/releases/download/beta-v\d+\.\d+\.\d+-r\d+)/[a-zA-Z0-9][a-zA-Z0-9_.-]{0,160}\.apk"""
    )
    private val plugin = Regex(
        """(?:https://raw\.githubusercontent\.com/(?:lengsukq/OpalDesk/main/plugins/dist|Su163/OpalDesk/plugin-beta/plugins/dist-beta)/|https://github\.com/lengsukq/OpalDesk/releases/download/plugins-)([a-z0-9_-]{1,48})/opaldesk-\1\.oplugin(?:\.manifest)?"""
    )
    private val assetHosts = setOf(
        "objects.githubusercontent.com", "release-assets.githubusercontent.com", "github-releases.githubusercontent.com",
    )

    fun wallpaperUrl(original: String, routeId: String): String {
        require(wallpaper.matches(original)) { "Invalid public wallpaper URL" }
        return wallpaperRoute(routeId).proxyPrefix + original
    }

    fun isApkSource(original: String): Boolean = apk.matches(original)

    fun apkUrl(original: String, route: Route): String {
        require(isApkSource(original)) { "Invalid public APK URL" }
        return route.proxyPrefix + original
    }

    fun isPluginSource(original: String): Boolean = plugin.matches(original)

    fun pluginUrl(original: String, route: Route): URI {
        require(isPluginSource(original)) { "Invalid public plugin URL" }
        return URI(route.proxyPrefix + original)
    }

    /** Only the explicitly chosen mirror may receive a request. Offline guide is the terminal fallback. */
    fun guideUrls(route: Route): List<String> = buildList {
        if (route != Route.DIRECT) add(route.proxyPrefix + GUIDE_RAW)
        add(GUIDE_PAGES)
        add(GUIDE_RAW)
    }

    fun isGuideUrl(url: String): Boolean =
        url == GUIDE_PAGES || Route.entries.any { url == it.proxyPrefix + GUIDE_RAW }

    // Signed query strings belong only to GitHub's own asset CDN, never a mirror.
    fun isAssetRedirect(uri: URI): Boolean =
        uri.scheme == "https" && uri.rawAuthority == uri.host && uri.host in assetHosts &&
            uri.rawFragment == null && uri.rawPath?.startsWith('/') == true

    fun isReleaseHop(target: String, original: String, route: Route): Boolean {
        if (!isApkSource(original)) return false
        return target == original || target == apkUrl(original, route) ||
            runCatching { isAssetRedirect(URI(target)) }.getOrDefault(false)
    }

    /** No app credentials, implicit cookies, shared cache, HTTP downgrade or automatic redirects. */
    fun openPublic(url: String): HttpsURLConnection {
        val uri = URI(url)
        val route = Route.entries.firstOrNull { it != Route.DIRECT && url.startsWith(it.proxyPrefix) }
        val origin = if (route == null) url else url.removePrefix(route.proxyPrefix)
        require(
            isApkSource(origin) || isPluginSource(origin) || isGuideUrl(url) ||
                (wallpaper.matches(origin) && (route == null || route in wallpaperRoutes)) ||
                (route == null && isAssetRedirect(uri))
        ) { "Unexpected GitHub download target" }
        check(CookieHandler.getDefault() == null) { "Public downloads do not use session cookies" }
        return (uri.toURL().openConnection() as HttpsURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            useCaches = false
        }
    }
}
