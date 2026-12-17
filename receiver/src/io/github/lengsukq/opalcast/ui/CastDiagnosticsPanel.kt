package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.BuildConfig
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.diagnostics.ReceiverFeedback
import io.github.lengsukq.opaldesk.diagnostics.FeedbackInbox
import io.github.lengsukq.opaldesk.diagnostics.FeedbackKind
import io.github.lengsukq.opaldesk.diagnostics.FeedbackRecord
import io.github.lengsukq.opaldesk.diagnostics.FeedbackReplyDetailActivity
import io.github.lengsukq.opaldesk.diagnostics.showDeveloperReply

/** Receiver diagnostics use a compact console hierarchy with bounded log viewport and spaced controls. */
internal fun buildCastDiagnosticsPanel(activity: Activity, pal: OpalCastPalette): LinearLayout {
    val zh = activity.resources.configuration.locale.language == "zh"
    fun tr(cn: String, en: String) = if (zh) cn else en
    fun dp(n: Int) = OpalCastTheme.dp(activity, n)
    fun label(value: String, size: Float = 12.5f) = TextView(activity).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(pal.inkSecondary)
    }
    fun LinearLayout.addBlock(view: View, space: Int = 10) {
        addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(space)
        })
    }
    fun copy(value: String) {
        (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.setPrimaryClip(ClipData.newPlainText("OpalCast", value))
        Toast.makeText(activity, tr("已复制", "Copied"), Toast.LENGTH_SHORT).show()
    }
    fun action(title: String, primary: Boolean = false, solid: Boolean = false, callback: () -> Unit) =
        OpalCastTheme.buildPillButton(
            activity,
            title,
            when {
                solid -> pal.accent
                primary -> pal.accentSoft
                else -> pal.chipBg
            },
            when {
                solid -> Color.WHITE
                primary -> pal.accent
                else -> pal.inkPrimary
            },
            when {
                solid -> Color.TRANSPARENT
                primary -> pal.accentBorder
                else -> pal.border
            },
            bold = primary || solid,
            onClick = callback,
        )

    val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun appendCard(view: View, top: Int = 12) {
        root.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
        })
    }

    // ---- 1. Feedback Overview Card ----
    val buildLabel = listOf("OpalCast ${BuildConfig.VERSION_NAME}", BuildConfig.OPAL_BUILD_BATCH)
        .filter { it.isNotBlank() }.joinToString(" · ")
    val quotaBadge = OpalCastTheme.buildBadge(
        activity,
        activity.getString(R.string.feedback_quota, ReceiverFeedback.remaining(activity)),
        pal.accentSoft,
        pal.accent,
        pal.accentBorder,
    )
    val overview = buildCastSectionCard(
        activity,
        pal,
        tr("帮助我们改进 OpalCast", "Help improve OpalCast"),
        buildLabel,
    ) { headerRow ->
        headerRow.addView(quotaBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
    }.apply {
        background = OpalCastTheme.floatingBarSurface(activity, pal, 24)
    }

    // ---- 2. Live Diagnostic Logs Card (Auto-loaded, bounded console viewport) ----
    val countBadge = OpalCastTheme.buildBadge(
        activity,
        tr("读取中…", "Loading…"),
        pal.chipBg,
        pal.inkSecondary,
        pal.border,
    ).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val live = buildCastSectionCard(
        activity,
        pal,
        tr("实时诊断日志", "Diagnostic logs"),
        tr("仅显示本应用经过脱敏的近期日志", "Recent sanitized logs from this app only"),
    ) { headerRow ->
        headerRow.addView(countBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
    }

    var entries = emptyList<String>()
    var refreshed = false
    var loading = false
    val search = OpalCastDialog.styledInput(activity, pal, tr("筛选日志关键词…", "Filter logs…"))
    val terminalBg = if (pal.isDark) 0xA6080B12.toInt() else 0xD9EDF2F8.toInt()
    val output = TextView(activity).apply {
        setTextIsSelectable(true)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setTextColor(pal.inkPrimary)
        setLineSpacing(dp(3).toFloat(), 1f)
        setPadding(dp(12), dp(12), dp(12), dp(12))
    }
    val logViewport = object : ScrollView(activity) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = MeasureSpec.makeMeasureSpec(dp(300), MeasureSpec.AT_MOST)
            super.onMeasure(widthMeasureSpec, capped)
        }
    }.apply {
        isVerticalScrollBarEnabled = true
        minimumHeight = dp(120)
        background = OpalCastTheme.roundedDrawable(activity, terminalBg, 16, pal.border, 0.9f)
        setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                v.parent?.requestDisallowInterceptTouchEvent(true)
            } else if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        addView(output, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun renderLogs() {
        val query = search.text.toString().trim()
        val matched = if (query.isBlank()) entries else entries.filter { it.contains(query, ignoreCase = true) }
        countBadge.text = when {
            loading -> tr("读取中…", "Loading…")
            !refreshed -> tr("未加载", "Idle")
            query.isBlank() -> tr("${entries.size} 条", "${entries.size} lines")
            else -> "${matched.size}/${entries.size}"
        }
        val emptyState = !refreshed || entries.isEmpty() || matched.isEmpty()
        output.typeface = if (emptyState) Typeface.DEFAULT else Typeface.MONOSPACE
        output.setTextColor(if (emptyState) pal.inkMuted else pal.inkPrimary)
        output.gravity = if (emptyState) Gravity.CENTER else Gravity.START
        output.minHeight = if (emptyState) dp(120) else 0
        output.text = when {
            loading && !refreshed -> tr("正在读取近期日志…", "Reading recent logs…")
            !refreshed -> tr("点击刷新加载日志", "Tap refresh to load logs")
            entries.isEmpty() -> tr("暂无可显示的日志", "No logs available")
            matched.isEmpty() -> tr("未找到匹配“$query”的日志", "No logs matching \"$query\"")
            else -> matched.asReversed().joinToString("\n")
        }
    }

    fun loadLogs() {
        if (loading) return
        loading = true
        renderLogs()
        ReceiverFeedback.refreshLogs { lines ->
            if (!activity.isFinishing && !activity.isDestroyed) {
                entries = lines
                refreshed = true
                loading = false
                renderLogs()
            }
        }
    }

    fun report() = "OpalCast ${BuildConfig.VERSION_NAME} ${BuildConfig.OPAL_BUILD_BATCH}\n" + entries.joinToString("\n")
    val refreshBtn = action(tr("刷新日志", "Refresh"), primary = true) { loadLogs() }
    val copyBtn = action(tr("复制", "Copy")) { copy(report()) }
    val shareBtn = action(tr("分享", "Share")) {
        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, report())
        }, tr("分享诊断日志", "Share diagnostic logs")))
    }
    live.addBlock(OpalCastTheme.buildActionStrip(activity, refreshBtn, copyBtn, shareBtn), 10)
    live.addBlock(search, 10)
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = renderLogs()
        override fun afterTextChanged(s: Editable?) = Unit
    })
    live.addBlock(logViewport, 10)
    live.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (!refreshed && !loading) loadLogs()
        }
        override fun onViewDetachedFromWindow(v: View) = Unit
    })
    renderLogs()

    // ---- 3. Feedback Tracking Card ----
    val history = buildCastSectionCard(
        activity,
        pal,
        tr("反馈追踪", "Feedback tracking"),
        tr("通过反馈码查询处理状态及开发者回复", "Check status and developer replies by feedback code"),
    )
    val historyList = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val code = OpalCastDialog.styledInput(activity, pal, tr("输入 8 位反馈码", "8-character code"))
    val status = label("", 13f).apply {
        visibility = View.GONE
        setLinkTextColor(pal.accent)
        setLineSpacing(dp(3).toFloat(), 1f)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.9f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
    }
    var localRecords = emptyList<FeedbackRecord>()

    fun lookup(value: String) {
        if (value.isBlank()) return
        status.visibility = View.VISIBLE
        status.text = tr("查询中…", "Checking…")
        fun display(item: ReceiverFeedback.FeedbackStatus?) {
            if (activity.isDestroyed || activity.isFinishing) return
            if (item == null) {
                status.text = tr("未找到记录或查询失败", "Not found or unavailable")
            } else {
                val state = when (item.status) {
                    "open" -> tr("排查中", "Investigating")
                    "fixed_pending_release" -> tr("已修复 · 待发布", "Fixed · awaiting release")
                    "fixed_in_version" -> tr("已修复", "Fixed")
                    "resolved" -> tr("已处理", "Resolved")
                    "ignored" -> tr("已归档", "Archived")
                    else -> tr("状态未知", "Unknown status")
                }
                val header = listOf("#$value", state, item.fixedVersion).filter { it.isNotBlank() }.joinToString("\n")
                if (item.reply.isBlank()) status.text = header else status.showDeveloperReply(item.reply, "$header\n")
            }
        }
        val local = localRecords.firstOrNull { it.owned && it.shortCode.equals(value.removePrefix("#"), true) }
        if (local == null) {
            ReceiverFeedback.lookup(value, ::display)
        } else {
            FeedbackInbox.refresh(force = true) { result ->
                val fresh = localRecords.firstOrNull { it.eventId == local.eventId }
                display(fresh?.takeIf { result.success && it.lastCheckedAtMs > local.lastCheckedAtMs }?.let {
                    ReceiverFeedback.FeedbackStatus(it.status.wireValue, it.fixedVersion, it.replyNote)
                })
            }
        }
    }

    fun refreshHistory() {
        quotaBadge.text = activity.getString(R.string.feedback_quota, ReceiverFeedback.remaining(activity))
        historyList.removeAllViews()
        val records = ReceiverFeedback.history(activity)
        if (records.isEmpty()) {
            historyList.addView(label(tr("暂无反馈记录", "No feedback yet"), 12.5f).apply {
                gravity = Gravity.CENTER
                setTextColor(pal.inkMuted)
                setPadding(dp(12), dp(16), dp(12), dp(16))
                background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.8f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return
        }
        records.forEachIndexed { idx, record ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = OpalCastTheme.roundedDrawable(activity, pal.inputBg, 16, pal.border, 0.8f)
            }
            val topRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(label("#$record", 14f).apply {
                typeface = Typeface.MONOSPACE
                setTextColor(pal.inkPrimary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val local = localRecords.firstOrNull { it.owned && it.shortCode == record && it.replyNote.isNotBlank() }
            if (local != null) {
                topRow.addView(OpalCastTheme.buildBadge(
                    activity,
                    if (local.replyUnread) tr("新回复", "New reply") else tr("已回复", "Replied"),
                    if (local.replyUnread) pal.accentSoft else pal.emeraldSoft,
                    if (local.replyUnread) pal.accent else pal.emerald,
                    if (local.replyUnread) pal.accentBorder else Color.TRANSPARENT,
                ))
            }
            row.addView(topRow)
            val actions = mutableListOf<View>()
            if (local != null) {
                val title = if (local.replyUnread) tr("查看新回复", "View reply") else tr("查看回复", "Reply")
                actions.add(action(title, primary = local.replyUnread) {
                    activity.startActivity(FeedbackReplyDetailActivity.intent(activity, local))
                })
            }
            actions.add(action(tr("查询状态", "Check")) { lookup(record) })
            actions.add(action(tr("复制编号", "Copy")) { copy(record) })
            row.addBlock(OpalCastTheme.buildActionStrip(activity, *actions.toTypedArray()), 8)
            historyList.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) topMargin = dp(8)
            })
        }
    }

    overview.addBlock(OpalCastTheme.buildActionStrip(
        activity,
        action(activity.getString(R.string.feedback_bug), solid = true) { showReceiverFeedback(activity, FeedbackKind.BUG, ::refreshHistory) },
        action(activity.getString(R.string.feedback_feature)) { showReceiverFeedback(activity, FeedbackKind.FEATURE, ::refreshHistory) },
    ), 12)

    history.observeFeedback { records ->
        localRecords = records
        refreshHistory()
    }
    if (android.os.Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) {
        history.addBlock(action(tr("开启回复通知", "Enable reply notifications"), primary = true) {
            activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4120)
        }, 10)
    }

    val lookupRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    lookupRow.addView(code, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = dp(8)
    })
    lookupRow.addView(action(tr("查询", "Find"), primary = true) { lookup(code.text.toString().trim()) })
    history.addBlock(lookupRow, 10)
    history.addBlock(status, 10)
    history.addBlock(historyList, 10)
    refreshHistory()

    appendCard(live, 10)
    appendCard(overview, 12)
    appendCard(history, 12)
    return root
}

private fun View.observeFeedback(observer: (List<FeedbackRecord>) -> Unit) {
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        private var stop: (() -> Unit)? = null

        override fun onViewAttachedToWindow(view: View) {
            stop = FeedbackInbox.observe(observer)
        }

        override fun onViewDetachedFromWindow(view: View) {
            stop?.invoke()
            stop = null
        }
    })
}

internal fun buildFeedbackUnreadBanner(activity: Activity, pal: OpalCastPalette): TextView {
    val zh = activity.resources.configuration.locale.language == "zh"
    return TextView(activity).apply {
        val pad = OpalCastTheme.dp(activity, 14)
        setPadding(pad, pad, pad, pad)
        setTextColor(pal.accent)
        background = OpalCastTheme.roundedDrawable(activity, pal.accentSoft, 16, pal.border, 0.8f)
        visibility = View.GONE
        observeFeedback { records ->
            val unread = records.filter { it.owned && it.replyUnread }
            val next = unread.firstOrNull()
            visibility = if (next == null) View.GONE else View.VISIBLE
            if (next != null) {
                text = if (zh) "反馈有新回复（${unread.size}） · 查看详情" else "Unread feedback replies: ${unread.size} · View"
                setOnClickListener { activity.startActivity(FeedbackReplyDetailActivity.intent(activity, next)) }
            }
        }
    }
}
