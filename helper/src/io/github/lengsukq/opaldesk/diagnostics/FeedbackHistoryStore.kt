package io.github.lengsukq.opaldesk.diagnostics

import android.content.Context
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Host Compose adapter; shared Android storage and delivery live in FeedbackInbox. */
object FeedbackHistoryStore {
    private val records = MutableStateFlow<List<FeedbackRecord>>(emptyList())
    private val lastSync = MutableStateFlow(0L)
    val recordsFlow: StateFlow<List<FeedbackRecord>> = records.asStateFlow()
    val lastSyncAtMsFlow: StateFlow<Long> = lastSync.asStateFlow()
    private var observing = false

    @Synchronized
    fun init(ctx: Context) {
        if (observing) return
        val app = ctx.applicationContext
        FeedbackInbox.init(app, OpalSentry.resolvedStatusBaseUrl()) { AppPrefs.getOrCreateInstallationId(app) }
        FeedbackInbox.observe {
            records.value = it
            lastSync.value = it.maxOfOrNull { record -> record.lastCheckedAtMs } ?: 0L
        }
        observing = true
    }
}
