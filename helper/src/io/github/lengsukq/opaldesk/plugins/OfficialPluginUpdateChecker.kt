package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import android.os.SystemClock
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.officialPluginState
import io.github.lengsukq.opaldesk.verifyOfficialPluginManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class OfficialPluginRelease(val version: Long, private val signedHeader: ByteArray?, val checkedAt: Long,
    val channel: OfficialPluginDownloads.Channel? = null, val route: DownloadRoute = DownloadRoute.DIRECT) {
    fun header(): ByteArray? = signedHeader?.copyOf()
}

/** Shared version discovery and operation ownership for both settings surfaces. */
internal object OfficialPluginUpdateChecker {
    private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L
    private const val RETRY_INTERVAL_MS = 60_000L
    private val operationLock = Mutex()
    private val active = MutableStateFlow<String?>(null)
    val activeOperation = active.asStateFlow()

    fun tryBeginOperation(id: String): Boolean {
        if (!operationLock.tryLock()) return false
        active.value = id
        return true
    }

    fun endOperation() {
        active.value = null
        operationLock.unlock()
    }

    suspend fun check(ctx: Context, session: PluginBrowseSession, id: String, force: Boolean = false): Long =
        session.lockFor(id).withLock {
            if (!PluginChannels.active(ctx, session)) return@withLock OfficialPluginVersion.UNKNOWN
            val now = SystemClock.elapsedRealtime()
            val previous = PluginChannels.published(session, id)
            val interval = if (previous != null && previous.version < 0) RETRY_INTERVAL_MS else CHECK_INTERVAL_MS
            if (!force && previous != null && now - previous.checkedAt < interval) return@withLock previous.version
            val latest = withContext(Dispatchers.IO) { fetch(ctx, id, session.feed, now) }
            currentCoroutineContext().ensureActive()
            if (PluginChannels.active(ctx, session) && PluginChannels.publish(session, id, latest)) latest.version
            else OfficialPluginVersion.UNKNOWN
        }

    private suspend fun fetch(ctx: Context, id: String, feed: PluginFeed, now: Long): OfficialPluginRelease {
        fun failed(code: Long) = OfficialPluginRelease(code, null, now, route = feed.route)
        val manifest = try {
            OfficialPluginDownloads.manifest(ctx, id, feed.route, feed.track)
        } catch (e: CancellationException) { throw e }
        catch (_: OfficialPluginDownloads.NotPublished) { return failed(OfficialPluginVersion.NOT_PUBLISHED) }
        catch (_: Exception) { return failed(OfficialPluginVersion.UNKNOWN) }
        return try {
            // A proxy can return an unrelated, validly signed file. Require both its
            // selected signing domain and the daemon's independent verification.
            if (manifest.channel.track != feed.track) return failed(OfficialPluginVersion.UNVERIFIED)
            val raw = manifest.header
            val header = OfficialPluginImport.header(raw.inputStream(), id, feed.track)
            if (!raw.contentEquals(header)) return failed(OfficialPluginVersion.UNVERIFIED)
            val version = BridgeClient.verifyOfficialPluginManifest(id, header)
            if (version in 1..OfficialPluginVersion.MAX_CODE) {
                OfficialPluginRelease(version, header, now, manifest.channel, feed.route)
            } else failed(OfficialPluginVersion.UNVERIFIED)
        } catch (e: CancellationException) { throw e }
        catch (_: OfficialPluginImport.UnsupportedApi) { failed(OfficialPluginVersion.INCOMPATIBLE) }
        catch (_: Exception) { failed(OfficialPluginVersion.UNVERIFIED) }
    }

    internal fun reminderKey(id: String, track: UpdateChannel) = if (track == UpdateChannel.STABLE) id else "beta:$id"

    /** Read-only reminders; a later channel choice cancels the whole previous batch. */
    suspend fun automaticReminder(ctx: Context, session: PluginBrowseSession): List<String> =
        session.reminderLock.withLock {
            val now = SystemClock.elapsedRealtime()
            if (session.lastReminderCheck >= 0 && now - session.lastReminderCheck < CHECK_INTERVAL_MS) {
                return@withLock emptyList()
            }
            val state = withContext(Dispatchers.IO) { BridgeClient.officialPluginState() }
            val installed = OfficialPluginCatalog.entries.filter { it.supported(state) && it.version(state) > 0 }
            if (installed.isEmpty()) return@withLock emptyList()
            val prefs = ctx.getSharedPreferences("official_plugin_update_reminders", Context.MODE_PRIVATE)
            val updates = mutableListOf<String>()
            val editor = prefs.edit()
            val zh = ctx.resources.configuration.locales[0].language == "zh"
            var failed = false
            for (descriptor in installed) {
                if (!PluginChannels.active(ctx, session)) return@withLock emptyList()
                val id = descriptor.id
                val latest = check(ctx, session, id)
                if (latest < 0L) failed = true
                val key = reminderKey(id, session.feed.track)
                if (OfficialPluginVersion.hasUpdate(descriptor.version(state), latest) && prefs.getLong(key, 0L) < latest) {
                    val suffix = if (session.feed.track != UpdateChannel.BETA) "" else if (zh) " 测试版" else " Beta"
                    updates.add(descriptor.title(zh) + " " + OfficialPluginVersion.name(latest) + suffix)
                    editor.putLong(key, latest)
                }
            }
            currentCoroutineContext().ensureActive()
            if (!PluginChannels.active(ctx, session)) return@withLock emptyList()
            if (updates.isNotEmpty()) editor.apply()
            session.lastReminderCheck = if (failed) -1L else now
            updates
        }
}
