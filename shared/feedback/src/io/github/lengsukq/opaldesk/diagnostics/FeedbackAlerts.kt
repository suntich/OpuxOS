package io.github.lengsukq.opaldesk.diagnostics

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

@Suppress("DEPRECATION")
internal fun Context.localized(zh: String, en: String) =
    if (resources.configuration.locale.language == "zh") zh else en

/** Keep feedback content, logs and identifiers out of notification text and the lock screen. */
internal object FeedbackAlerts {
    private const val CHANNEL = "feedback_replies"
    private const val ID = 4120
    private fun tag(eventId: String) = "feedback:$eventId"

    @Suppress("DEPRECATION")
    fun post(app: Context, record: FeedbackRecord): ReplyDelivery {
        if (!record.owned || record.replyNote.isBlank()) return ReplyDelivery.IN_APP_ONLY
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return ReplyDelivery.IN_APP_ONLY
        return try {
            val manager = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return ReplyDelivery.RETRY
            if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) return ReplyDelivery.IN_APP_ONLY
            val title = app.localized("反馈有新回复", "New feedback reply")
            val builder = if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel(
                    CHANNEL, app.localized("反馈回复", "Feedback replies"), NotificationManager.IMPORTANCE_DEFAULT,
                ))
                if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return ReplyDelivery.IN_APP_ONLY
                Notification.Builder(app, CHANNEL)
            } else Notification.Builder(app)
            val intent = FeedbackReplyDetailActivity.intent(app, record)
            val immutable = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
            val open = PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or immutable)
            val notice = builder.setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(app.localized("点按查看原反馈和开发者回复", "Tap to view your report and the developer’s reply"))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            manager.notify(tag(record.eventId), ID, notice)
            ReplyDelivery.POSTED
        } catch (e: Exception) {
            Log.w("FeedbackAlerts", "Notification unavailable: ${e.javaClass.simpleName}")
            ReplyDelivery.RETRY
        }
    }

    fun cancel(app: Context, eventId: String) {
        runCatching {
            (app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(tag(eventId), ID)
        }.onFailure { Log.w("FeedbackAlerts", "Cannot dismiss notification: ${it.javaClass.simpleName}") }
    }
}

/** Non-exported target shared by the inbox and system notification; never renders intent-provided text. */
class FeedbackReplyDetailActivity : Activity() {
    companion object {
        fun intent(context: Context, record: FeedbackRecord) =
            Intent(context, FeedbackReplyDetailActivity::class.java)
                .setData(Uri.Builder().scheme("feedback").authority(context.packageName).appendPath(record.eventId).build())
    }

    private var stopObserving: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val id = FeedbackHistoryLogic.normalizeEventId(intent.data?.lastPathSegment)
        if (id.isEmpty()) return finish()
        stopObserving = FeedbackInbox.observe { records ->
            stopObserving?.invoke()
            val record = records.firstOrNull { it.owned && it.eventId == id && it.replyNote.isNotBlank() }
            if (record == null) {
                finish()
            } else {
                showReply(record)
                if (record.replyUnread) FeedbackInbox.markRead(record)
            }
        }
    }

    private fun showReply(record: FeedbackRecord) {
        title = localized("反馈详情", "Feedback details") + " · #" + record.shortCode
        val spacing = (20 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(spacing, spacing / 2, spacing, spacing)
        }
        fun line(value: String, size: Float) = content.addView(TextView(this).apply {
            text = value
            textSize = size
            setTextIsSelectable(true)
            setPadding(0, 0, 0, spacing / 2)
        })
        line(record.summary, 16f)
        if (record.fixedVersion.isNotBlank()) line(localized("修复版本", "Fixed in") + " " + record.fixedVersion, 13f)
        line(localized("开发者回复", "Developer reply"), 13f)
        content.addView(TextView(this).apply {
            textSize = 16f
            setPadding(0, 0, 0, spacing / 2)
            showDeveloperReply(record.replyNote)
        })
        content.addView(Button(this).apply {
            text = localized("完成", "Done")
            setOnClickListener { finish() }
        })
        setContentView(ScrollView(this).apply { addView(content) })
    }

    override fun onDestroy() {
        stopObserving?.invoke()
        super.onDestroy()
    }
}
