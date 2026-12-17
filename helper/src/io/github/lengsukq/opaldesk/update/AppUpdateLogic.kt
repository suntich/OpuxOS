package io.github.lengsukq.opaldesk.update

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import java.net.URI
import java.util.Locale

/**
 * Pure-JVM testable release metadata, semantic version comparison, GitHub Releases JSON parsing,
 * and strict HTTPS host allowlist for OpalDesk in-app updates.
 */
object AppUpdateLogic {
    const val REPO_OWNER = "lengsukq"
    const val REPO_NAME = "OpalDesk"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val LATEST_RELEASE_WEB_URL =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val ALL_RELEASES_WEB_URL =
        "https://github.com/$REPO_OWNER/$REPO_NAME/releases"

    enum class UpdateChannel(val apiUrl: String, val releasesUrl: String) {
        STABLE(LATEST_RELEASE_API_URL, ALL_RELEASES_WEB_URL),
        BETA("https://api.github.com/repos/Su163/OpalDesk/releases?per_page=30",
            "https://github.com/Su163/OpalDesk/releases");
    }

    fun installedVersion(version: String, batch: String): String =
        if (batch.matches(Regex("r[0-9]+", RegexOption.IGNORE_CASE)))
            "${normalizeVersion(version)}-${batch.lowercase(Locale.US)}" else normalizeVersion(version)

    fun defaultChannel(batch: String): UpdateChannel =
        if (batch.matches(Regex("r[0-9]+", RegexOption.IGNORE_CASE))) UpdateChannel.BETA else UpdateChannel.STABLE

    const val REMINDER_SNOOZE_MS = 7L * 24 * 60 * 60 * 1000

    fun reminderSnoozeUntil(nowMs: Long): Long = nowMs + REMINDER_SNOOZE_MS

    fun isReminderSnoozed(nowMs: Long, untilMs: Long): Boolean =
        untilMs > nowMs && untilMs - nowMs <= REMINDER_SNOOZE_MS

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val title: String,
        val body: String,
        val publishedDate: String,
        val htmlUrl: String,
        val apkAssetName: String,
        val apkDownloadUrl: String,
        val apkSizeBytes: Long,
        val apkSha256: String?,
    )

    fun normalizeVersion(raw: String): String = SemanticVersions.normalizeVersion(raw)

    fun compareVersions(a: String, b: String): Int = SemanticVersions.compareVersions(a, b)

    fun isNewerVersion(currentVersion: String, candidateVersion: String): Boolean =
        SemanticVersions.isNewerVersion(currentVersion, candidateVersion)

    fun buildDownloadUrl(rawGithubUrl: String, route: DownloadRoute): String =
        GitHubDownloadRoutes.apkUrl(rawGithubUrl, route)

    fun isAllowedReleaseUrl(url: String): Boolean {
        if (url.length !in 1..8192) return false
        if (UpdateChannel.entries.any { channel ->
                url == channel.apiUrl || url == channel.releasesUrl || url == channel.releasesUrl + "/latest" ||
                    (url.startsWith(channel.releasesUrl + "/tag/") &&
                        url.substringAfter("/tag/").matches(Regex("[a-zA-Z0-9._-]{1,96}")))
            }) return true
        return GitHubDownloadRoutes.isApkSource(url) ||
            runCatching { GitHubDownloadRoutes.isAssetRedirect(URI(url)) }.getOrDefault(false)
    }

    fun verifiedDigest(expected: String?, actual: ByteArray): Boolean =
        !expected.isNullOrBlank() && expected.length == 64 && actual.size == 32 &&
            expected.equals(actual.joinToString("") { "%02x".format(it) }, ignoreCase = true)

    /**
     * Parses a GitHub `GET /repos/{owner}/{repo}/releases/latest` JSON payload using a pure-Kotlin
     * parser so unit tests run deterministically on JVM without Android `org.json` stubs.
     */
    fun parseLatestReleaseJson(json: String): ReleaseInfo? {
        val root = JsonLite.parse(json) as? Map<*, *> ?: return null
        return parseRelease(root, UpdateChannel.STABLE)
    }

    fun parseBetaReleaseList(json: String): ReleaseInfo? {
        val releases = JsonLite.parse(json) as? List<*> ?: return null
        return releases.mapNotNull { (it as? Map<*, *>)?.let { root -> parseRelease(root, UpdateChannel.BETA) } }
            .filter { it.apkDownloadUrl.isNotBlank() }
            .maxWithOrNull { a, b -> compareVersions(a.versionName, b.versionName) }
    }

    private fun parseRelease(root: Map<*, *>, channel: UpdateChannel): ReleaseInfo? {
        if (root["draft"] == true) return null
        val tagName = (root["tag_name"] as? String)?.trim().orEmpty()
        if (channel == UpdateChannel.BETA) {
            if (root["prerelease"] != true || !tagName.matches(Regex("beta-v[0-9]+\\.[0-9]+\\.[0-9]+-r[0-9]+"))) return null
        } else if (root["prerelease"] == true || !tagName.matches(Regex("v?[0-9]+\\.[0-9]+\\.[0-9]+"))) return null
        val versionName = normalizeVersion(tagName)
        val title = (root["name"] as? String)?.trim().orEmpty().ifBlank { "OpalDesk $tagName" }
        val rawBody = (root["body"] as? String).orEmpty()
        val publishedRaw = (root["published_at"] as? String).orEmpty()
        val publishedDate = publishedRaw.take(10).takeIf { it.length == 10 && it[4] == '-' } ?: ""
        val htmlUrl = (root["html_url"] as? String)?.trim().orEmpty()
            .takeIf { isAllowedReleaseUrl(it) }
            ?: "${channel.releasesUrl}/tag/$tagName"

        val assets = root["assets"] as? List<*> ?: emptyList<Any>()
        val selectedAsset = selectBestApkAsset(assets, channel, tagName)
        val assetName = selectedAsset?.name.orEmpty()
        val assetUrl = selectedAsset?.downloadUrl.orEmpty()
        val assetSize = selectedAsset?.sizeBytes ?: 0L
        val assetSha256 = selectedAsset?.sha256

        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            title = title,
            body = cleanReleaseNotes(rawBody),
            publishedDate = publishedDate,
            htmlUrl = htmlUrl,
            apkAssetName = assetName,
            apkDownloadUrl = assetUrl,
            apkSizeBytes = assetSize,
            apkSha256 = assetSha256,
        )
    }

    /**
     * Fallback builder when GitHub REST API is rate-limited (HTTP 403/429) and only the redirect
     * target of `/releases/latest` -> `/releases/tag/<tag>` is available.
     */
    fun buildFallbackReleaseFromTagRedirect(locationUrl: String): ReleaseInfo? {
        if (!isAllowedReleaseUrl(locationUrl) || !locationUrl.startsWith("$ALL_RELEASES_WEB_URL/tag/")) return null
        val marker = "/releases/tag/"
        val idx = locationUrl.indexOf(marker)
        if (idx < 0) return null
        val tag = locationUrl.substring(idx + marker.length)
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        if (!tag.matches(Regex("""v?\d+\.\d+\.\d+"""))) return null
        val ver = normalizeVersion(tag)
        val apkName = "OpalDesk_$tag.apk"
        val apkUrl = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/download/$tag/$apkName"
        return ReleaseInfo(
            tagName = tag,
            versionName = ver,
            title = "OpalDesk $tag",
            body = "点击「下载并安装」获取最新版本，或前往 GitHub 查看完整更新日志。",
            publishedDate = "",
            htmlUrl = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/tag/$tag",
            apkAssetName = apkName,
            apkDownloadUrl = apkUrl,
            apkSizeBytes = 0L,
            apkSha256 = null,
        )
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun cleanReleaseNotes(raw: String, maxChars: Int = 1800): String {
        if (raw.isBlank()) return "包含体验优化与稳定性修复。"
        val cleaned = raw
            .replace("\r\n", "\n")
            .lines()
            .map { line ->
                line.trimEnd()
                    .replace(Regex("^#{1,6}\\s+"), "")
                    .replace("**", "")
                    .replace("__", "")
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return if (cleaned.length > maxChars) cleaned.take(maxChars).trimEnd() + "…" else cleaned
    }

    private data class ApkAssetCandidate(
        val name: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val sha256: String?,
        val priority: Int,
    )

    private fun selectBestApkAsset(assets: List<*>, channel: UpdateChannel, tagName: String): ApkAssetCandidate? {
        val candidates = ArrayList<ApkAssetCandidate>()
        for (item in assets) {
            val map = item as? Map<*, *> ?: continue
            val name = (map["name"] as? String)?.trim().orEmpty()
            val url = (map["browser_download_url"] as? String)?.trim().orEmpty()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!GitHubDownloadRoutes.isApkSource(url) || url != "${channel.releasesUrl}/download/$tagName/$name") continue
            val lower = name.lowercase(Locale.US)
            val hostAsset = lower.startsWith("opaldesk") ||
                (channel == UpdateChannel.BETA && lower == "v${normalizeVersion(tagName)}-opaldesk.apk".lowercase(Locale.US))
            if (!hostAsset || lower.contains("unsigned") || lower.contains("debug")) continue
            val size = (map["size"] as? Number)?.toLong() ?: 0L
            val rawDigest = (map["digest"] as? String)?.trim().orEmpty()
            val sha256 = if (rawDigest.startsWith("sha256:", ignoreCase = true)) {
                rawDigest.substring(7).trim().lowercase(Locale.US)
                    .takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
            } else {
                null
            }
            val priority = when {
                lower.startsWith("opaldesk") -> 0
                else -> 1
            }
            candidates.add(ApkAssetCandidate(name, url, size, sha256, priority))
        }
        return candidates.minByOrNull { it.priority }
    }

    internal val JsonLite = io.github.lengsukq.opaldesk.update.JsonLite
}
