package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import android.content.SharedPreferences
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.CastAndCompanionPrefs
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route as DownloadRoute
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import io.github.lengsukq.opaldesk.update.AppUpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

internal data class PluginFeed(val track: UpdateChannel, val route: DownloadRoute) {
    companion object {
        fun resolve(app: UpdateChannel, saved: String?, route: DownloadRoute): PluginFeed {
            val selected = when {
                app != UpdateChannel.BETA -> UpdateChannel.STABLE
                saved == null -> UpdateChannel.BETA
                saved == UpdateChannel.BETA.name -> UpdateChannel.BETA
                else -> UpdateChannel.STABLE
            }
            return PluginFeed(selected, route)
        }
    }
}

/** A new owner is created even for an A → B → A switch. Old work can never publish to it. */
internal class PluginBrowseSession(val allowBeta: Boolean, val feed: PluginFeed) {
    private val locks = OfficialPluginCatalog.entries.associate { it.id to Mutex() }
    fun lockFor(id: String) = locks.getValue(id)
    val reminderLock = Mutex()
    var lastReminderCheck = -1L
}

internal data class PluginDirectory(
    val session: PluginBrowseSession,
    val releases: Map<String, OfficialPluginRelease>,
)

internal class PluginReleaseCache {
    private val entries = mutableMapOf<PluginFeed, Map<String, OfficialPluginRelease>>()
    private val current = MutableStateFlow(
        PluginDirectory(PluginBrowseSession(false, PluginFeed(UpdateChannel.STABLE, DownloadRoute.DIRECT)), emptyMap()),
    )
    val state = current.asStateFlow()

    @Synchronized
    fun select(app: UpdateChannel, saved: String?, route: DownloadRoute): PluginBrowseSession {
        val feed = PluginFeed.resolve(app, saved, route)
        val allowBeta = app == UpdateChannel.BETA
        val previous = current.value.session
        if (previous.allowBeta == allowBeta && previous.feed == feed) return previous
        val session = PluginBrowseSession(allowBeta, feed)
        current.value = PluginDirectory(session, entries[feed].orEmpty())
        return session
    }

    @Synchronized
    fun publish(session: PluginBrowseSession, id: String, release: OfficialPluginRelease): Boolean {
        if (session !== current.value.session || release.route != session.feed.route) return false
        if (release.channel != null && release.channel.track != session.feed.track) return false
        val next = current.value.releases + (id to release)
        entries[session.feed] = next
        current.value = PluginDirectory(session, next)
        return true
    }
}

/** Shared by the phone and DeX. Stable app mode masks, but never rewrites, the beta preference. */
internal object PluginChannels {
    private const val PREFERENCE = "official_plugin_channel"
    private val cache = PluginReleaseCache()
    private var observed: SharedPreferences? = null
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    @Synchronized
    fun current(ctx: Context): PluginBrowseSession {
        val app = ctx.applicationContext
        val prefs = AppPrefs.sharedPrefs(app)
        if (prefs != null && observed !== prefs) {
            listener?.let { observed?.unregisterOnSharedPreferenceChangeListener(it) }
            observed = prefs
            listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key == PREFERENCE || key == AppUpdateManager.CHANNEL_KEY ||
                    key == CastAndCompanionPrefs.KEY_UPDATE_DOWNLOAD_ROUTE) current(app)
            }.also { prefs.registerOnSharedPreferenceChangeListener(it) }
        }
        return cache.select(AppUpdateManager.getUpdateChannel(app), prefs?.getString(PREFERENCE, null),
            DownloadRoute.fromIndex(AppPrefs.getUpdateDownloadRoute(app)))
    }

    fun observe(ctx: Context) = cache.state.also { current(ctx) }

    fun choose(ctx: Context, channel: UpdateChannel) {
        if (!current(ctx).allowBeta || OfficialPluginUpdateChecker.activeOperation.value != null) return
        AppPrefs.sharedPrefs(ctx)?.edit()?.putString(PREFERENCE, channel.name)?.apply()
        current(ctx)
    }

    fun active(ctx: Context, session: PluginBrowseSession) = current(ctx) === session

    fun published(session: PluginBrowseSession, id: String) =
        cache.state.value.takeIf { it.session === session }?.releases?.get(id)

    fun publish(session: PluginBrowseSession, id: String, release: OfficialPluginRelease) =
        cache.publish(session, id, release)
}
