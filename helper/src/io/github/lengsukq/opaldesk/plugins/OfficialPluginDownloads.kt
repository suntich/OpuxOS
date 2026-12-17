package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import android.content.Context
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import java.io.File
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Fixed repository channel; downloaded bytes have no authority until daemon verification. */
internal object OfficialPluginDownloads {
    const val MOONLIGHT_URL =
        "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/moonlight/opaldesk-moonlight.oplugin"
    const val IPV6_URL =
        "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/ipv6/opaldesk-ipv6.oplugin"
    internal fun repositoryUrl(id: String): String {
        if (io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id.values().none { it.value == id }) {
            throw IOException("Unknown official plugin")
        }
        return "https://raw.githubusercontent.com/lengsukq/OpalDesk/main/plugins/dist/$id/opaldesk-$id.oplugin"
    }
    internal fun betaUrl(id: String): String {
        if (OfficialPluginCatalog.find(id) == null) throw IOException("Unknown official plugin")
        return "https://raw.githubusercontent.com/Su163/OpalDesk/plugin-beta/plugins/dist-beta/$id/opaldesk-$id.oplugin"
    }
    private val officialSources = OfficialPluginCatalog.entries.flatMap { plugin ->
        listOf(repositoryUrl(plugin.id), betaUrl(plugin.id), plugin.legacyReleaseUrl)
    }.flatMap { listOf(it, "$it.manifest") }.toSet()

    internal fun allowed(uri: URI): Boolean =
        uri.toString() in officialSources || GitHubDownloadRoutes.isAssetRedirect(uri)

    internal fun routedUrl(url: String, route: DownloadRoute): URI {
        if (url !in officialSources) throw IOException("Untrusted plugin source")
        return GitHubDownloadRoutes.pluginUrl(url, route)
    }

    internal fun allowedForRoute(uri: URI, route: DownloadRoute, original: String): Boolean {
        if (original !in officialSources) return false
        val source = URI(original)
        if (uri == source || uri == GitHubDownloadRoutes.pluginUrl(original, route)) return true
        // A raw manifest/payload is immutable for the request. Only legacy releases redirect to GitHub's CDN.
        return source.host == "github.com" && GitHubDownloadRoutes.isAssetRedirect(uri)
    }

    internal class NotPublished : IOException("not_published")

    enum class Channel(val track: UpdateChannel) {
        REPOSITORY(UpdateChannel.STABLE), LEGACY(UpdateChannel.STABLE), BETA(UpdateChannel.BETA),
    }
    data class PublishedManifest(val header: ByteArray, val channel: Channel)

    internal fun assetUrl(id: String, channel: Channel): String {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("Unknown official plugin")
        return when (channel) {
            Channel.REPOSITORY -> descriptor.releaseUrl
            Channel.LEGACY -> descriptor.legacyReleaseUrl
            Channel.BETA -> betaUrl(id)
        }
    }

    suspend fun download(ctx: Context, id: String, channel: Channel, route: DownloadRoute, progress: (Int?) -> Unit): File {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("Unknown official plugin")
        // Never switch sources after a signed manifest has been selected.
        return try {
            downloadFrom(ctx, id, assetUrl(id, channel), descriptor.maxDownloadBytes, route, progress)
        } catch (_: NotPublished) {
            throw IOException("release_changed")
        }
    }

    internal suspend fun lookup(id: String, track: UpdateChannel, fetch: suspend (Channel) -> ByteArray): PublishedManifest {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("Unknown official plugin")
        suspend fun from(channel: Channel) = PublishedManifest(fetch(channel), channel)
        if (track == UpdateChannel.BETA) return from(Channel.BETA)
        return try {
            from(Channel.REPOSITORY)
        } catch (missing: NotPublished) {
            if (descriptor.key.connector != null) throw missing
            from(Channel.LEGACY)
        }
    }

    suspend fun manifest(ctx: Context, id: String, route: DownloadRoute, track: UpdateChannel): PublishedManifest =
        lookup(id, track) { channel ->
            val file = downloadFrom(ctx, id, assetUrl(id, channel) + ".manifest", 2048L, route) {}
            try { file.readBytes() } finally { file.delete() }
        }

    private suspend fun downloadFrom(ctx: Context, id: String, url: String, maxBytes: Long, route: DownloadRoute, progress: (Int?) -> Unit): File {
        val file = File.createTempFile("$id-", ".oplugin", ctx.cacheDir)
        try {
            var uri = routedUrl(url, route)
            repeat(5) {
                currentCoroutineContext().ensureActive()
                if (!allowedForRoute(uri, route, url)) throw IOException("Untrusted plugin redirect")
                val conn = GitHubDownloadRoutes.openPublic(uri.toString())
                try {
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 15_000
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    val status = conn.responseCode
                    if (status in listOf(301, 302, 303, 307, 308)) {
                        val target = conn.getHeaderField("Location") ?: throw IOException("Missing redirect")
                        uri = uri.resolve(target)
                        return@repeat
                    }
                    if (status == 404) throw NotPublished()
                    if (status != 200) throw IOException("HTTP $status")
                    val size = conn.contentLengthLong
                    if (size > maxBytes || size == 0L) throw IOException("Invalid plugin size")
                    var count = 0L
                    conn.inputStream.use { input ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                count += n
                                if (count > maxBytes) throw IOException("Plugin too large")
                                output.write(buffer, 0, n)
                                progress(if (size > 0) ((count * 100 / size).toInt()).coerceIn(0, 100) else null)
                            }
                        }
                    }
                    if (count == 0L || (size > 0 && count != size)) throw IOException("Incomplete plugin")
                    return file
                } finally { conn.disconnect() }
            }
            throw IOException("Too many plugin redirects")
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }
}
