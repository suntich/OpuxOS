package io.github.lengsukq.opaldesk.diagnostics

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/** A best-effort network-only job, registered only while this installation awaits a reply. */
class FeedbackReplyJobService : JobService() {
    private var running: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = params
        FeedbackInbox.refresh { result ->
            if (running === params) {
                running = null
                jobFinished(params, !result.success)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running = null
        return true
    }

    companion object {
        private const val JOB_ID = 0x46_42_01
        private const val PERIOD_MS = 30 * 60 * 1000L

        internal fun schedule(context: Context, watching: List<FeedbackRecord>) {
            try {
                val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                val existing = scheduler.allPendingJobs.firstOrNull { it.id == JOB_ID }
                if (watching.isEmpty()) {
                    if (existing != null) scheduler.cancel(JOB_ID)
                    return
                }
                val period = if (watching.any { !it.status.isTerminal }) PERIOD_MS else FeedbackHistoryLogic.CLOSED_INTERVAL_MS
                if (existing?.intervalMillis == period) return
                val component = ComponentName(context, FeedbackReplyJobService::class.java)
                val job = JobInfo.Builder(JOB_ID, component).setPersisted(true)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(period).build()
                if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                    Log.w("FeedbackInbox", "Background sync unavailable; using foreground checks")
                }
            } catch (e: Exception) {
                Log.w("FeedbackInbox", "Cannot schedule background sync: ${e.javaClass.simpleName}")
            }
        }
    }
}
