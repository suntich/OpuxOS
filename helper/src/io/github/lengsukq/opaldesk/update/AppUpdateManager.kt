package io.github.lengsukq.opaldesk.update

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * In-app updater backed by GitHub Releases API:
 * - Silent check once per process launch; automatic reminders honor a seven-day snooze
 * - Manual check from Settings or header badge
 * - HTTPS allowlist-verified streaming APK download with live progress & cancel support
 * - Fail-closed SHA-256 integrity verification (when GitHub release digest is present) +
 *   packageName validation before handing off to Android's system PackageInstaller via FileProvider.
 */
object AppUpdateManager {
    private const val TAG = "OpalAppUpdate"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 18_000
    private const val MAX_REDIRECTS = 5
    private const val MIN_VALID_APK_BYTES = 512L * 1024L

    sealed class UpdateState {
        data object Idle : UpdateState()
        data object Checking : UpdateState()
        data class UpToDate(val currentVersion: String, val checkedAtMs: Long) : UpdateState()
        data class UpdateAvailable(val release: AppUpdateLogic.ReleaseInfo) : UpdateState()
        data class Downloading(
            val release: AppUpdateLogic.ReleaseInfo,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : UpdateState()
        data class ReadyToInstall(
            val release: AppUpdateLogic.ReleaseInfo,
            val apkFilePath: String,
        ) : UpdateState()
        data class Error(
            val message: String,
            val release: AppUpdateLogic.ReleaseInfo? = null,
        ) : UpdateState()
    }

    private val _stateFlow = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val stateFlow: StateFlow<UpdateState> = _stateFlow.asStateFlow()
    private val _startupReminder = MutableStateFlow<String?>(null)
    val startupReminder: StateFlow<String?> = _startupReminder.asStateFlow()

    private val checkInFlight = AtomicBoolean(false)
    private val activeDownload = AtomicReference<UpdateDownloadCancellation?>(null)
    private val startupCheckScheduled = AtomicBoolean(false)

    internal const val CHANNEL_KEY = "app_update_channel"

    fun getUpdateChannel(ctx: Context): AppUpdateLogic.UpdateChannel {
        val prefs = AppPrefs.sharedPrefs(ctx)
        return prefs?.getString(CHANNEL_KEY, null)?.let {
            AppUpdateLogic.UpdateChannel.entries.firstOrNull { channel -> channel.name == it }
        } ?: AppUpdateLogic.defaultChannel(BuildConfig.OPAL_BUILD_BATCH)
    }

    fun switchUpdateChannel(ctx: Context, channel: AppUpdateLogic.UpdateChannel): Boolean {
        if (activeDownload.get() != null || checkInFlight.get()) return false
        AppPrefs.sharedPrefs(ctx)?.edit()?.putString(CHANNEL_KEY, channel.name)?.apply()
        _startupReminder.value = null
        AppPrefs.setUpdateReminderUntilMs(ctx, 0L)
        _stateFlow.value = UpdateState.Idle
        checkForUpdates(ctx, userInitiated = true)
        return true
    }

    fun getInstalledVersion(ctx: Context): String =
        AppUpdateLogic.installedVersion(getCurrentVersionName(ctx), BuildConfig.OPAL_BUILD_BATCH)

    fun getCurrentVersionName(ctx: Context): String {
        return try {
            val pm = ctx.packageManager
            val pi = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ctx.packageName, 0)
            }
            pi.versionName?.trim().takeUnless { it.isNullOrEmpty() } ?: "1.0.3"
        } catch (_: Throwable) {
            "1.0.3"
        }
    }

    /**
     * Runs at most once per process launch when auto-check is enabled.
     * Never surfaces network errors to the user on silent startup checks.
     */
    fun maybeSilentCheckOnStartup(ctx: Context) {
        val appCtx = ctx.applicationContext
        if (!AppPrefs.isAutoCheckUpdateEnabled(appCtx)) return
        if (!startupCheckScheduled.compareAndSet(false, true)) return
        checkForUpdates(appCtx, userInitiated = false, startup = true)
    }

    fun checkForUpdates(
        ctx: Context,
        userInitiated: Boolean,
        bypassIgnoredTag: Boolean = false,
        startup: Boolean = false,
    ) {
        val appCtx = ctx.applicationContext
        if (activeDownload.get() != null) return
        if (!checkInFlight.compareAndSet(false, true)) return
        val prevState = _stateFlow.value
        if (userInitiated || bypassIgnoredTag || prevState is UpdateState.Idle || prevState is UpdateState.Error) {
            _stateFlow.value = UpdateState.Checking
        }

        Thread({
            try {
                cleanupStaleCachedApks(appCtx)
                val currentVersion = getInstalledVersion(appCtx)
                val channel = getUpdateChannel(appCtx)
                val latest = fetchLatestRelease(currentVersion, channel)
                val now = System.currentTimeMillis()
                AppPrefs.setLastUpdateCheckMs(appCtx, now)

                if (latest == null) {
                    _stateFlow.value = if (userInitiated) {
                        UpdateState.Error("未找到当前更新通道的可用发布信息，请稍后再试")
                    } else {
                        prevState
                    }
                    return@Thread
                }

                if (AppUpdateLogic.isNewerVersion(currentVersion, latest.versionName)) {
                    // Reuse an already downloaded & verified APK if present in cache
                    val cachedFile = resolveCachedApkFile(appCtx, latest)
                    if (cachedFile != null && verifyApkFile(appCtx, cachedFile, latest) == null) {
                        _stateFlow.value = UpdateState.ReadyToInstall(latest, cachedFile.absolutePath)
                    } else {
                        _stateFlow.value = UpdateState.UpdateAvailable(latest)
                    }
                    if (startup && AppPrefs.isAutoCheckUpdateEnabled(appCtx) &&
                        !AppUpdateLogic.isReminderSnoozed(now, AppPrefs.getUpdateReminderUntilMs(appCtx))) {
                        _startupReminder.value = latest.tagName
                    }
                } else {
                    _startupReminder.value = null
                    _stateFlow.value = UpdateState.UpToDate(currentVersion, now)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Update check failed: ${t.message}")
                _stateFlow.value = if (userInitiated) {
                    UpdateState.Error("检查更新失败：${friendlyNetworkError(t)}")
                } else {
                    prevState
                }
            } finally {
                checkInFlight.set(false)
            }
        }, "OpalUpdateCheck").start()
    }

    fun startDownload(ctx: Context, release: AppUpdateLogic.ReleaseInfo) {
        val appCtx = ctx.applicationContext
        if (!GitHubDownloadRoutes.isApkSource(release.apkDownloadUrl)) {
            _stateFlow.value = UpdateState.Error("该版本未提供有效的安装包下载链接，请前往 GitHub 页面下载", release)
            return
        }
        val route = DownloadRoute.fromIndex(AppPrefs.getUpdateDownloadRoute(appCtx))
        if (route != DownloadRoute.DIRECT && release.apkSha256.isNullOrBlank()) {
            _stateFlow.value = UpdateState.Error("GitHub 未提供校验值，请切换直连下载", release)
            return
        }
        val effectiveUrl = AppUpdateLogic.buildDownloadUrl(release.apkDownloadUrl, route)
        val cancellation = UpdateDownloadCancellation()
        if (!activeDownload.compareAndSet(null, cancellation)) return
        _stateFlow.value = UpdateState.Downloading(release, 0L, release.apkSizeBytes)

        Thread({
            val updatesDir = File(appCtx.cacheDir, "updates").apply { mkdirs() }
            val safeName = "${release.tagName}_${release.apkAssetName.ifBlank { "OpalDesk.apk" }}"
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val finalFile = File(updatesDir, safeName)
            val partFile = File(updatesDir, "$safeName.part")

            var conn: HttpURLConnection? = null
            try {
                if (partFile.exists()) partFile.delete()
                conn = openValidatedHttpsGet(
                    urlStr = effectiveUrl,
                    accept = "application/octet-stream",
                    userAgent = "OpalDesk/${getCurrentVersionName(appCtx)}",
                    originalApk = release.apkDownloadUrl,
                    route = route,
                    cancellation = cancellation,
                )
                val code = conn.responseCode
                if (code != 200) throw IllegalStateException("HTTP $code")
                val limit = release.apkSizeBytes.takeIf { it > 0 } ?: (256L * 1024 * 1024)
                if (conn.contentLengthLong > limit) throw IllegalStateException("安装包超过发布大小")
                val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastEmitMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            cancellation.checkActive()
                            val read = input.read(buf)
                            cancellation.checkActive()
                            if (read < 0) break
                            if (read == 0) continue
                            if (read > limit - downloaded) throw IllegalStateException("安装包超过发布大小")
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 120L || (contentLength > 0L && downloaded >= contentLength)) {
                                lastEmitMs = now
                                _stateFlow.value = UpdateState.Downloading(release, downloaded, contentLength)
                            }
                        }
                        output.flush()
                    }
                }

                cancellation.checkActive()
                // Verify SHA-256 if GitHub API supplied one
                if (!release.apkSha256.isNullOrBlank()) {
                    if (!AppUpdateLogic.verifiedDigest(release.apkSha256, digest.digest())) {
                        partFile.delete()
                        _stateFlow.value = UpdateState.Error("安装包 SHA-256 校验未通过，请重新下载", release)
                        return@Thread
                    }
                }

                // Verify minimum size & packageName integrity
                val validationError = verifyApkFile(appCtx, partFile, release)
                cancellation.checkActive()
                if (validationError != null) {
                    partFile.delete()
                    _stateFlow.value = UpdateState.Error(validationError, release)
                    return@Thread
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                _stateFlow.value = UpdateState.ReadyToInstall(release, finalFile.absolutePath)
            } catch (_: InterruptedException) {
                partFile.delete()
                _stateFlow.value = UpdateState.UpdateAvailable(release)
            } catch (t: Throwable) {
                partFile.delete()
                Log.w(TAG, "APK download failed: ${t.message}")
                _stateFlow.value = if (cancellation.isCancelled) UpdateState.UpdateAvailable(release)
                    else UpdateState.Error("下载失败：${friendlyNetworkError(t)}", release)
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
                activeDownload.compareAndSet(cancellation, null)
            }
        }, "OpalUpdateDownload").start()
    }

    fun cancelDownload() {
        activeDownload.get()?.cancel()
    }

    fun consumeStartupReminder(tagName: String): Boolean =
        _startupReminder.compareAndSet(tagName, null)

    fun snoozeReminder(ctx: Context) {
        AppPrefs.setUpdateReminderUntilMs(ctx.applicationContext,
            AppUpdateLogic.reminderSnoozeUntil(System.currentTimeMillis()))
        _startupReminder.value = null
    }

    /**
     * Launches Android's system PackageInstaller for the downloaded APK, requesting
     * "Install unknown apps" permission first when not yet granted.
     */
    fun installDownloadedApk(ctx: Context, apkPath: String): Boolean {
        val file = File(apkPath)
        if (!file.isFile || file.length() < MIN_VALID_APK_BYTES) {
            Toast.makeText(ctx, "安装包文件不存在或已失效，请重新下载", Toast.LENGTH_SHORT).show()
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(
                ctx,
                "请先开启「允许安装来自此来源的应用」，返回后再点「立即安装」",
                Toast.LENGTH_LONG,
            ).show()
            try {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(permIntent)
            } catch (_: Throwable) {
            }
            return false
        }
        return try {
            val contentUri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                file,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(installIntent)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to launch PackageInstaller", t)
            Toast.makeText(ctx, "无法调起系统安装器：${t.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
            false
        }
    }

    fun openReleaseInBrowser(ctx: Context, url: String = AppUpdateLogic.ALL_RELEASES_WEB_URL) {
        val safeUrl = if (AppUpdateLogic.isAllowedReleaseUrl(url)) url else AppUpdateLogic.ALL_RELEASES_WEB_URL
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Throwable) {
            Toast.makeText(ctx, "未找到可用浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchLatestRelease(currentVersion: String, channel: AppUpdateLogic.UpdateChannel): AppUpdateLogic.ReleaseInfo? {
        val userAgent = "OpalDesk/$currentVersion"
        var conn: HttpURLConnection? = null
        try {
            conn = openValidatedHttpsGet(
                urlStr = channel.apiUrl,
                accept = "application/vnd.github+json",
                userAgent = userAgent,
            )
            val code = conn.responseCode
            if (code in 200..299) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return if (channel == AppUpdateLogic.UpdateChannel.BETA) AppUpdateLogic.parseBetaReleaseList(body) else AppUpdateLogic.parseLatestReleaseJson(body)
            }
            if (code == 403 || code == 429) {
                return if (channel == AppUpdateLogic.UpdateChannel.STABLE) fetchLatestReleaseViaWebRedirect(userAgent) else null
            }
            if (code == 404) return null
            throw IllegalStateException("GitHub API HTTP $code")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun fetchLatestReleaseViaWebRedirect(userAgent: String): AppUpdateLogic.ReleaseInfo? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(AppUpdateLogic.LATEST_RELEASE_WEB_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", userAgent)
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location").orEmpty()
                return AppUpdateLogic.buildFallbackReleaseFromTagRedirect(loc)
            }
            return null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun openValidatedHttpsGet(
        urlStr: String,
        accept: String,
        userAgent: String,
        originalApk: String? = null,
        route: DownloadRoute = DownloadRoute.DIRECT,
        cancellation: UpdateDownloadCancellation? = null,
    ): HttpURLConnection {
        var current = urlStr
        for (hop in 0..MAX_REDIRECTS) {
            cancellation?.checkActive()
            val conn = if (originalApk != null) {
                if (!GitHubDownloadRoutes.isReleaseHop(current, originalApk, route)) {
                    throw SecurityException("Unexpected APK redirect")
                }
                GitHubDownloadRoutes.openPublic(current)
            } else {
                // Release metadata, including the trusted digest, never traverses a mirror.
                if (current != urlStr || AppUpdateLogic.UpdateChannel.entries.none { it.apiUrl == current }) {
                    throw SecurityException("Unexpected release API redirect")
                }
                URL(current).openConnection() as HttpURLConnection
            }
            conn.apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", userAgent)
            }
            val code = try {
                cancellation?.attach(conn)
                conn.responseCode.also { cancellation?.checkActive() }
            } catch (t: Throwable) {
                runCatching { conn.disconnect() }
                throw t
            }
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (location.isBlank()) throw IllegalStateException("Empty redirect location")
                current = URL(URL(current), location).toString()
                continue
            }
            return conn
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun resolveCachedApkFile(ctx: Context, release: AppUpdateLogic.ReleaseInfo): File? {
        val updatesDir = File(ctx.cacheDir, "updates")
        if (!updatesDir.isDirectory) return null
        val safeName = "${release.tagName}_${release.apkAssetName.ifBlank { "OpalDesk.apk" }}"
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val file = File(updatesDir, safeName)
        return if (file.isFile) file else null
    }

    private fun verifyApkFile(
        ctx: Context,
        file: File,
        release: AppUpdateLogic.ReleaseInfo,
    ): String? {
        if (!file.isFile || file.length() < MIN_VALID_APK_BYTES) {
            return "安装包下载不完整，请重试"
        }
        if (release.apkSizeBytes > 0L && file.length() != release.apkSizeBytes) {
            return "安装包大小校验异常，请重试"
        }
        if (!release.apkSha256.isNullOrBlank()) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            if (!AppUpdateLogic.verifiedDigest(release.apkSha256, digest.digest())) {
                return "安装包 SHA-256 校验未通过，请重新下载"
            }
        }
        val info = try {
            val pm = ctx.packageManager
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            }
        } catch (_: Throwable) {
            null
        } ?: return "安装包解析失败，文件可能已损坏"
        if (info.packageName != ctx.packageName) {
            return "安装包包名不匹配（${info.packageName}），已阻止安装"
        }
        return null
    }

    private fun cleanupStaleCachedApks(ctx: Context) {
        try {
            val updatesDir = File(ctx.cacheDir, "updates")
            if (!updatesDir.isDirectory) return
            val cur = getInstalledVersion(ctx)
            updatesDir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".part")) {
                    f.delete()
                } else if (f.name.endsWith(".apk")) {
                    val m = Regex("v(\\d+\\.\\d+(?:\\.\\d+)?)").find(f.name)
                    val ver = m?.groupValues?.getOrNull(1)
                    if (ver != null && !AppUpdateLogic.isNewerVersion(cur, ver)) {
                        f.delete()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun friendlyNetworkError(t: Throwable): String {
        val raw = t.message.orEmpty()
        return when {
            t is java.net.UnknownHostException -> "无法解析服务器域名，可切换下方代理线路后重试"
            t is java.net.SocketTimeoutException -> "连接超时，可切换下载线路或用浏览器下载"
            t is SecurityException -> "下载链接安全校验未通过"
            raw.isNotBlank() -> raw.take(80)
            else -> "网络连接异常"
        }
    }
}
