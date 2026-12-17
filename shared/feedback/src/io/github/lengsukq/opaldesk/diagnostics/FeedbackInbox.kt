package io.github.lengsukq.opaldesk.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

data class FeedbackRefreshOutcome(
    val success: Boolean,
    val updatedCount: Int = 0,
    val skippedByThrottle: Boolean = false,
    val message: String = "",
)

/**
 * Application-owned, process-local inbox. The single state queue orders disk restoration,
 * updates, delivery receipts and read acknowledgements. Network calls never block that queue.
 */
object FeedbackInbox {
    private const val TAG = "FeedbackInbox"
    private val state = Executors.newSingleThreadExecutor()
    private val network = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(List<FeedbackRecord>) -> Unit>()
    private lateinit var app: Context
    private lateinit var file: AtomicFile
    private lateinit var installationId: () -> String
    private var endpoint = ""
    private var loaded = false
    private var active = false
    private var lastAttempt = 0L
    private var records = emptyList<FeedbackRecord>()

    @Synchronized
    fun init(context: Context, baseUrl: String, installation: () -> String) {
        if (::app.isInitialized) return
        app = context.applicationContext
        file = AtomicFile(File(app.filesDir, "feedback_history_v1.json"))
        endpoint = baseUrl
        installationId = installation
        state.execute {
            records = try {
                FeedbackStatusParser.parseRecordsJson(file.readFully().toString(Charsets.UTF_8))
            } catch (_: FileNotFoundException) {
                emptyList()
            } catch (e: Exception) {
                Log.w(TAG, "Cannot read feedback history: ${e.javaClass.simpleName}")
                emptyList()
            }
            loaded = true
            publish()
            reconcile()
        }
    }

    /** Observers run on the main thread, only after the initial durable snapshot is available. */
    fun observe(observer: (List<FeedbackRecord>) -> Unit): () -> Unit {
        listeners.add(observer)
        state.execute { if (loaded) publish(listOf(observer)) }
        return { listeners.remove(observer) }
    }

    fun recordSubmitted(
        eventId: String, shortCode: String, problemDescription: String, reportedVersion: String,
        kind: FeedbackKind, createdAtMs: Long = System.currentTimeMillis(),
    ) = state.execute {
        save(FeedbackHistoryLogic.recordSubmitted(
            records, eventId, shortCode, problemDescription, reportedVersion, createdAtMs, kind,
        ))
    }

    fun recordLookup(item: FeedbackRemoteItem, checkedAt: Long) = state.execute {
        save(FeedbackHistoryLogic.upsertLookedUpRecord(records, item, checkedAt))
    }

    fun remove(eventId: String) = state.execute { save(records.filterNot { it.eventId == eventId }) }

    fun markRead(displayed: FeedbackRecord) = state.execute {
        save(FeedbackHistoryLogic.markReplyRead(records, displayed))
    }

    fun refresh(force: Boolean = false, complete: (FeedbackRefreshOutcome) -> Unit = {}) {
        state.execute {
            reconcile()
            val now = System.currentTimeMillis()
            val recent = now - lastAttempt in 0 until FeedbackHistoryLogic.AUTO_REFRESH_INTERVAL_MS
            if (!force && (recent || !FeedbackHistoryLogic.shouldAutoRefresh(records, now))) {
                main.post { complete(FeedbackRefreshOutcome(true, skippedByThrottle = true)) }
                return@execute
            }
            if (endpoint.isBlank()) {
                main.post { complete(FeedbackRefreshOutcome(false, message = "当前构建未配置状态查询服务")) }
                return@execute
            }
            // Coalesce concurrent foreground, manual and JobScheduler requests.
            waiters.add(complete)
            if (active) {
                manualPending = manualPending || force
                return@execute
            }
            startRequest(force)
        }
    }

    private val waiters = mutableListOf<(FeedbackRefreshOutcome) -> Unit>()
    private var manualPending = false

    private fun startRequest(force: Boolean) {
        val snapshot = records
        active = true
        lastAttempt = System.currentTimeMillis()
        network.execute {
            val response = try {
                FeedbackSync.fetch(endpoint, snapshot, force, installationId)
            } catch (e: Exception) {
                Log.w(TAG, "Status check failed: ${e.javaClass.simpleName}")
                FeedbackSync.Response(error = "状态同步失败，请稍后重试")
            }
            state.execute {
                save(response.applyTo(records, System.currentTimeMillis()))
                if (manualPending && !force) {
                    manualPending = false
                    startRequest(true)
                } else {
                    val callbacks = waiters.toList()
                    waiters.clear()
                    active = false
                    manualPending = false
                    main.post { callbacks.forEach { it(response.outcome) } }
                }
            }
        }
    }

    private fun save(next: List<FeedbackRecord>) {
        if (next == records) return
        val previous = records
        records = next
        persist()
        previous.filter { old -> old.replyUnread && next.none { it.eventId == old.eventId && it.replyUnread } }
            .forEach { FeedbackAlerts.cancel(app, it.eventId) }
        publish()
        reconcile()
    }

    private fun reconcile() {
        val delivered = FeedbackHistoryLogic.deliverPending(records) { FeedbackAlerts.post(app, it) }
        if (records != delivered) {
            records = delivered
            persist()
        }
        val now = System.currentTimeMillis()
        val watching = if (endpoint.isNotBlank()) records.filter { it.watching(now) } else emptyList()
        FeedbackReplyJobService.schedule(app, watching)
    }

    private fun publish(targets: Collection<(List<FeedbackRecord>) -> Unit> = listeners.toList()) {
        val snapshot = records
        main.post { targets.forEach { if (it in listeners) it(snapshot) } }
    }

    private fun persist() {
        try {
            val stream = file.startWrite()
            try {
                stream.write(FeedbackStatusParser.serializeRecordsJson(records).toByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot save feedback history: ${e.javaClass.simpleName}")
        }
    }
}
