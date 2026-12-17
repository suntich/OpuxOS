package io.github.lengsukq.opaldesk.notifications

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotificationActionButton(
    val index: Int,
    val label: String,
)

data class RawNotificationAction(
    val label: String,
    val hasActionIntent: Boolean,
    val hasRemoteInputs: Boolean,
)

data class DesktopNotificationItem(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTimeMs: Long,
    val clearable: Boolean,
    val isOngoing: Boolean,
    val canReply: Boolean = false,
    val replyLabel: String = "",
    val otpCode: String = "",
    val actions: List<NotificationActionButton> = emptyList(),
) {
    fun formattedTime(): String {
        if (postTimeMs <= 0L) return ""
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(postTimeMs))
    }
}

/**
 * Pure JVM-testable selection policy for generic clickable non-reply notification actions
 * (caps at 3 buttons and excludes inline-reply / blank-label / non-clickable items).
 */
object OpalNotificationActionPolicy {
    const val MAX_ACTIONS = 3

    fun selectClickableNonReplyIndices(
        rawActions: List<RawNotificationAction>,
    ): List<Pair<Int, NotificationActionButton>> {
        if (rawActions.isEmpty()) return emptyList()
        val selected = ArrayList<Pair<Int, NotificationActionButton>>(MAX_ACTIONS)
        for (srcIdx in rawActions.indices) {
            if (selected.size >= MAX_ACTIONS) break
            val action = rawActions[srcIdx]
            val cleanLabel = action.label.trim()
            if (!action.hasActionIntent || action.hasRemoteInputs || cleanLabel.isEmpty()) continue
            val buttonIdx = selected.size
            selected.add(srcIdx to NotificationActionButton(index = buttonIdx, label = cleanLabel))
        }
        return selected
    }
}

/**
 * Pure JVM-testable filtering rules deciding which Android notifications belong in the OpalDesk
 * DeX Notification Center, live heads-up banners, and OPD1 v1.2 companion notification feed
 * (filtering out self-package, ongoing foreground services, group summaries, and empty placeholders).
 */
object OpalNotificationFilter {
    private const val SELF_PKG = "io.github.lengsukq.opaldesk"
    private val IGNORED_PACKAGES = setOf(
        SELF_PKG,
        "android",
        "com.android.systemui",
        "com.android.providers.downloads",
    )

    fun shouldInclude(
        packageName: String,
        title: String,
        text: String,
        isOngoing: Boolean,
        isGroupSummary: Boolean,
        isForegroundService: Boolean,
    ): Boolean {
        if (packageName.isBlank() || packageName in IGNORED_PACKAGES) return false
        if (isOngoing || isGroupSummary || isForegroundService) return false
        return title.isNotBlank() || text.isNotBlank()
    }
}

/**
 * Pure JVM-testable JSON serializer producing exact OPD1 v1.2 {@code 0x19 TYPE_NOTIFICATION_EVENT}
 * payloads for Binder TX 50 ({@code TX_SYNC_NOTIFICATIONS}) without depending on Android's org.json stubs.
 */
object OpalNotificationJsonCodec {
    fun encodeSnapshot(items: List<DesktopNotificationItem>): String =
        encodeEvent(action = "snapshot", items = items)

    fun encodePosted(item: DesktopNotificationItem): String =
        encodeEvent(action = "posted", items = listOf(item))

    fun encodeRemoved(key: String): String {
        val sb = StringBuilder(64)
        sb.append("{\"action\":\"removed\",\"key\":")
        appendJsonString(sb, key)
        sb.append('}')
        return sb.toString()
    }

    private fun encodeEvent(action: String, items: List<DesktopNotificationItem>): String {
        val sb = StringBuilder(128 + items.size * 160)
        sb.append("{\"action\":")
        appendJsonString(sb, action)
        sb.append(",\"items\":[")
        items.forEachIndexed { idx, item ->
            if (idx > 0) sb.append(',')
            sb.append("{\"key\":")
            appendJsonString(sb, item.key)
            sb.append(",\"pkg\":")
            appendJsonString(sb, item.packageName)
            sb.append(",\"appLabel\":")
            appendJsonString(sb, item.appLabel)
            sb.append(",\"title\":")
            appendJsonString(sb, item.title)
            sb.append(",\"text\":")
            appendJsonString(sb, item.text)
            sb.append(",\"postTimeMs\":").append(item.postTimeMs.coerceAtLeast(0L))
            sb.append(",\"clearable\":").append(item.clearable)
            sb.append(",\"canReply\":").append(item.canReply)
            sb.append(",\"replyLabel\":")
            appendJsonString(sb, item.replyLabel)
            sb.append(",\"otpCode\":")
            appendJsonString(sb, item.otpCode)
            sb.append(",\"actions\":[")
            item.actions.forEachIndexed { actionIdx, button ->
                if (actionIdx > 0) sb.append(',')
                sb.append("{\"index\":").append(button.index.coerceAtLeast(0))
                sb.append(",\"label\":")
                appendJsonString(sb, button.label)
                sb.append('}')
            }
            sb.append("]}")
        }
        sb.append("]}")
        return sb.toString()
    }

    internal fun appendJsonString(out: StringBuilder, value: String) {
        out.append('"')
        for (i in value.indices) {
            val c = value[i]
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (c.code < 0x20) {
                    out.append(String.format(Locale.US, "\\u%04x", c.code))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }
}

/**
 * In-process reactive store bridging [OpalNotificationListenerService], the DeX desktop UI,
 * and the shell daemon companion channel (Binder TX 50 / `notificationAction` callback).
 */
object OpalNotificationStore {
    private val _notificationsFlow = MutableStateFlow<List<DesktopNotificationItem>>(emptyList())
    val notificationsFlow: StateFlow<List<DesktopNotificationItem>> = _notificationsFlow.asStateFlow()

    private val _bannerFlow = MutableStateFlow<DesktopNotificationItem?>(null)
    val bannerFlow: StateFlow<DesktopNotificationItem?> = _bannerFlow.asStateFlow()

    private val _listenerConnectedFlow = MutableStateFlow(false)
    val listenerConnectedFlow: StateFlow<Boolean> = _listenerConnectedFlow.asStateFlow()

    private val _accessGrantedFlow = MutableStateFlow(false)
    val accessGrantedFlow: StateFlow<Boolean> = _accessGrantedFlow.asStateFlow()

    private val _connectionStateFlow = MutableStateFlow(NotificationConnectionState.NOT_GRANTED)
    val connectionStateFlow: StateFlow<NotificationConnectionState> = _connectionStateFlow.asStateFlow()

    private val _doNotDisturbFlow = MutableStateFlow(false)
    val doNotDisturbFlow: StateFlow<Boolean> = _doNotDisturbFlow.asStateFlow()

    @Volatile private var recovery: NotificationListenerRecovery<OpalNotificationListenerService>? = null
    private val activeService get() = recovery?.service

    @Synchronized
    private fun controller(ctx: Context): NotificationListenerRecovery<OpalNotificationListenerService> {
        recovery?.let { return it }
        val app = ctx.applicationContext
        val engine = NotificationListenerRecovery<OpalNotificationListenerService>(RecoveryHost(app))
        recovery = engine
        // One process-scoped observer, never an Activity. Android also calls onListenerDisconnected.
        runCatching {
            app.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(LISTENER_SETTING), false,
                object : ContentObserver(BridgeClient.mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        BridgeClient.companionSyncExec.execute { engine.refresh() }
                    }
                },
            )
        }.onFailure { OpalLogStore.w("Notifications", "grant_observer_unavailable type=${it.javaClass.simpleName}") }
        return engine
    }

    private const val LISTENER_SETTING = "enabled_notification_listeners"

    private class RecoveryHost(private val app: Context) : NotificationListenerRecovery.Host {
        private val component = ComponentName(app, OpalNotificationListenerService::class.java)
        private var queued: Runnable? = null
        override fun nowMs() = SystemClock.elapsedRealtime()
        override fun hasGrant() = isAccessGranted(app)
        override fun schedule(task: Runnable, delayMs: Long): Boolean {
            val dispatch = Runnable { BridgeClient.companionSyncExec.execute(task) }
            queued = dispatch
            return BridgeClient.mainHandler.postDelayed(dispatch, delayMs)
        }

        override fun cancel(task: Runnable) {
            queued?.let { BridgeClient.mainHandler.removeCallbacks(it) }
            queued = null
        }

        override fun request(attempt: Int) {
            runCatching { NotificationListenerService.requestRebind(component) }
                .onSuccess { OpalLogStore.i("Notifications", "listener_rebind_requested attempt=$attempt") }
                .onFailure { OpalLogStore.w("Notifications", "listener_rebind_failed attempt=$attempt type=${it.javaClass.simpleName}") }
        }

        override fun timedOut(attempt: Int) {
            OpalLogStore.w("Notifications", "listener_connect_timeout attempt=$attempt")
        }

        override fun stateChanged(state: NotificationConnectionState) {
            val old = _connectionStateFlow.value
            if (old == state) return
            _listenerConnectedFlow.value = state == NotificationConnectionState.CONNECTED
            _accessGrantedFlow.value = state != NotificationConnectionState.NOT_GRANTED
            _connectionStateFlow.value = state
            OpalLogStore.i("Notifications", "listener_state from=$old to=$state")
            if (old == NotificationConnectionState.CONNECTED || state == NotificationConnectionState.NOT_GRANTED) {
                _bannerFlow.value = null
                updateAll(emptyList())
                OpalMediaSessionMonitor.stop()
                OpalCallControlBridge.clearCallNotifications(app)
            }
        }
    }

    fun bindService(service: OpalNotificationListenerService): Boolean {
        if (!controller(service).connected(service)) return false
        OpalLogStore.i("Notifications", "listener_connected")
        return true
    }

    fun accepts(service: OpalNotificationListenerService) = activeService === service

    fun publishIfCurrent(service: OpalNotificationListenerService, action: () -> Unit): Boolean =
        recovery?.publishIfCurrent(service, action) == true

    fun unbindService(service: OpalNotificationListenerService, reason: String) {
        if (recovery?.disconnected(service) == true) {
            OpalLogStore.i("Notifications", "listener_disconnected reason=$reason")
        }
    }

    fun retryConnection(ctx: Context) {
        val app = ctx.applicationContext
        BridgeClient.companionSyncExec.execute { controller(app).refresh(manual = true) }
    }

    internal fun desktopReady(ctx: Context, owner: Any, isCurrent: () -> Boolean) {
        val app = ctx.applicationContext
        BridgeClient.companionSyncExec.execute {
            if (isCurrent()) controller(app).refresh(desktopOwner = owner)
        }
    }

    fun updateAll(items: List<DesktopNotificationItem>) {
        val sorted = items.sortedByDescending { it.postTimeMs }.take(40)
        _notificationsFlow.value = sorted
        val curBanner = _bannerFlow.value
        if (curBanner != null && sorted.none { it.key == curBanner.key }) {
            _bannerFlow.value = null
        }
        syncJsonToDaemonSafe(OpalNotificationJsonCodec.encodeSnapshot(sorted))
    }

    fun onPosted(item: DesktopNotificationItem, showBanner: Boolean) {
        val next = (_notificationsFlow.value.filterNot { it.key == item.key } + item)
            .sortedByDescending { it.postTimeMs }
            .take(40)
        _notificationsFlow.value = next
        if (showBanner && !_doNotDisturbFlow.value) {
            _bannerFlow.value = item
        }
        syncJsonToDaemonSafe(OpalNotificationJsonCodec.encodePosted(item))
    }

    fun setDoNotDisturb(enabled: Boolean) {
        _doNotDisturbFlow.value = enabled
        if (enabled) {
            _bannerFlow.value = null
        }
    }

    fun toggleDoNotDisturb(): Boolean {
        val next = !_doNotDisturbFlow.value
        setDoNotDisturb(next)
        return next
    }

    fun onRemoved(key: String) {
        _notificationsFlow.value = _notificationsFlow.value.filterNot { it.key == key }
        if (_bannerFlow.value?.key == key) {
            _bannerFlow.value = null
        }
        if (key.isNotEmpty()) {
            syncJsonToDaemonSafe(OpalNotificationJsonCodec.encodeRemoved(key))
        }
    }

    fun dismissBanner(key: String? = null) {
        if (key == null || _bannerFlow.value?.key == key) {
            _bannerFlow.value = null
        }
    }

    fun cancelNotification(key: String) {
        onRemoved(key)
        activeService?.cancelNotificationSafely(key)
    }

    fun clearAllNotifications() {
        val keys = _notificationsFlow.value.filter { it.clearable }.map { it.key }
        val remaining = _notificationsFlow.value.filterNot { it.clearable }
        _notificationsFlow.value = remaining
        _bannerFlow.value = null
        activeService?.cancelNotificationsSafely(keys)
        syncJsonToDaemonSafe(OpalNotificationJsonCodec.encodeSnapshot(remaining))
    }

    fun replyToNotification(key: String, replyText: String): Boolean {
        if (key.isBlank() || replyText.isBlank()) return false
        return activeService?.replyToNotificationSafely(key, replyText) == true
    }

    fun invokeAction(key: String, actionIndex: Int): Boolean {
        if (key.isBlank() || actionIndex < 0) return false
        return activeService?.invokeNotificationActionSafely(key, actionIndex) == true
    }

    fun toBridgeJson(items: List<DesktopNotificationItem> = _notificationsFlow.value): String =
        OpalNotificationJsonCodec.encodeSnapshot(items)

    fun requestSync() {
        val svc = activeService
        if (svc != null) {
            svc.syncActiveNotifications()
        } else {
            pushSnapshotToDaemon()
        }
    }

    fun pushSnapshotToDaemon() {
        val source = activeService
        if (source == null) syncJsonToDaemonSafe(toBridgeJson(emptyList()))
        else publishIfCurrent(source) { syncJsonToDaemonSafe(toBridgeJson()) }
    }

    /**
     * Dispatches a remote notification command originating from the daemon
     * (`BridgeProvider.call("notificationAction")`, backed by OPD1 v1.2/v1.3 `0x31`).
     */
    fun handleRemoteAction(op: String, key: String, replyText: String, actionIndex: Int = -1): Boolean {
        return when (op.trim().lowercase(Locale.ROOT)) {
            "sync" -> {
                requestSync()
                true
            }
            "dismiss" -> if (key.isNotEmpty()) {
                cancelNotification(key)
                true
            } else {
                false
            }
            "clear_all" -> {
                clearAllNotifications()
                true
            }
            "reply" -> if (key.isNotEmpty() && replyText.isNotBlank()) {
                replyToNotification(key, replyText)
            } else {
                false
            }
            "invoke_action" -> invokeAction(key, actionIndex)
            else -> false
        }
    }

    private fun syncJsonToDaemonSafe(json: String) {
        runCatching {
            if (BridgeClient.isBinderAliveFast()) {
                val source = activeService
                BridgeClient.syncNotificationsAsync(json) { activeService === source }
            }
        }
    }

    fun refreshAccessState(ctx: Context): Boolean = controller(ctx).refresh()

    private fun isAccessGranted(ctx: Context): Boolean {
        val cn = ComponentName(ctx.applicationContext, OpalNotificationListenerService::class.java)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        // A negative framework result overrides both a stale bound service and Secure settings.
        runCatching { nm?.isNotificationListenerAccessGranted(cn) }.getOrNull()?.let { return it }
        val enabled = runCatching {
            Settings.Secure.getString(ctx.contentResolver, LISTENER_SETTING)
        }.getOrNull().orEmpty()
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == cn }
    }

    fun openNotificationAccessSettings(ctx: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { ctx.startActivity(intent) }
    }
}
