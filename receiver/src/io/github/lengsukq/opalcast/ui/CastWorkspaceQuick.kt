package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.widget.EditText
import android.text.Editable
import android.text.TextWatcher
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.net.sendWorkspaceQuick
import org.json.JSONObject
import java.util.UUID

internal class CastWorkspaceQuick(private val activity: Activity, private val send: (JSONObject) -> Boolean) {
    private enum class Operation(val wire: String) {
        SNAPSHOT("snapshot"), LAUNCH("launch"), FOCUS("focus"), GROUP("switch_group"), RESTORE("restore_layout")
    }

    private companion object {
        const val REPLY_TIMEOUT_MS = 15_000L
        const val MAX_ROWS = 100
        const val QUICK_APP_COUNT = 6
        const val SEARCH_RESULT_COUNT = 12
    }

    private val main = Handler(Looper.getMainLooper())
    private var panel: Dialog? = null
    private var confirmation: OpalCastDialog? = null
    private var available = false
    private var header = ""
    private var snapshot: JSONObject? = null
    private var awaiting: String? = null
    private var awaitingSnapshot = false
    private var status: Int? = null
    private var content: LinearLayout? = null
    private val timeout = Runnable {
        awaiting = null
        snapshot = null
        status = R.string.quick_timeout
        render()
    }

    fun show(peerName: String) {
        if (!available || panel != null) return
        header = peerName
        val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val dialog = Dialog(activity)
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            addView(layout)
        }
        content = layout
        panel = dialog
        scroll.background = OpalCastTheme.floatingBarSurface(activity, OpalCastTheme.resolve(activity), radiusDp = 28)
        dialog.setContentView(scroll)
        dialog.setOnDismissListener {
            panel = null
            content = null
            clear()
        }
        dialog.show()
        val width = activity.resources.displayMetrics.widthPixels
        val height = activity.resources.displayMetrics.heightPixels
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(if (width < dp(600)) Gravity.BOTTOM else Gravity.CENTER)
            setLayout(minOf(width - dp(24), dp(480)), minOf((height * .7).toInt(), dp(560)))
        }
        request(Operation.SNAPSHOT)
    }

    fun receive(enabled: Boolean, reply: JSONObject?) {
        if (!enabled) { reset(); return }
        available = true
        val requestId = awaiting ?: return
        if (reply == null || reply.optString("requestId") != requestId) return
        val wasSnapshotRequest = awaitingSnapshot
        clearPending()
        snapshot = reply.optJSONObject("snapshot")
        status = when (reply.optString("status")) {
            "ok" -> if (wasSnapshotRequest) null else R.string.quick_ok
            "partial" -> R.string.quick_partial
            "busy" -> R.string.quick_busy
            "stale" -> R.string.quick_stale
            "unsupported" -> R.string.quick_unsupported
            else -> R.string.quick_failed
        }
        render()
    }

    fun reset() {
        available = false
        confirmation?.dismiss()
        panel?.dismiss()
        clear()
    }

    private fun clear() {
        clearPending()
        snapshot = null
        status = null
    }

    private fun clearPending() {
        awaiting = null
        awaitingSnapshot = false
        main.removeCallbacks(timeout)
    }

    private fun request(op: Operation, id: String = "") {
        if (!available || panel == null || awaiting != null) return
        val scope = snapshot?.optString("scope").orEmpty()
        if (op != Operation.SNAPSHOT && (scope.isEmpty() || id.isEmpty())) return
        val requestId = UUID.randomUUID().toString()
        val payload = JSONObject().put("action", "workspace_quick").put("requestId", requestId).put("op", op.wire)
        if (op != Operation.SNAPSHOT) payload.put("id", id).put("scope", scope)
        if (op == Operation.RESTORE) payload.put("confirmed", true)
        if (send(payload)) {
            awaiting = requestId
            awaitingSnapshot = op == Operation.SNAPSHOT
            status = R.string.quick_loading
            main.postDelayed(timeout, REPLY_TIMEOUT_MS)
        } else status = R.string.quick_failed
        render()
    }

    private fun render() {
        val target = content ?: return
        target.removeAllViews()
        target.setPadding(dp(16), dp(12), dp(16), dp(20))
        val palette = OpalCastTheme.resolve(activity)
        target.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(activity.packString(R.string.quick_title), 19f).apply {
                setTextColor(palette.inkPrimary)
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val refresh = OpalCastTheme.buildIconButton(activity, palette, OpalCastTheme.CastIcon.REFRESH,
                activity.packString(R.string.common_refresh), sizeDp = 48) { request(Operation.SNAPSHOT) }
            refresh.isEnabled = awaiting == null
            addView(refresh, dp(48), dp(48))
        })
        val mode = snapshot?.optString("mode")
        val modeLabel = when (mode) {
            "stage" -> R.string.quick_mode_stage
            "multitask" -> R.string.quick_mode_multitask
            "dex" -> R.string.quick_mode_dex
            else -> null
        }?.let(activity::getString)
        target.addView(text(listOfNotNull(header, modeLabel, snapshot?.optString("slotLabel"))
            .filter(String::isNotBlank).joinToString(" · "), 13f))
        status?.let { target.addView(text(activity.getString(it), 13f)) }
        if (awaiting != null) return
        val state = snapshot ?: return
        if (listOf("windows", "apps", "groups", "layouts").none { (state.optJSONArray(it)?.length() ?: 0) > 0 }) {
            target.addView(text(activity.packString(R.string.quick_empty), 13f))
            return
        }
        addSection(target, state, "windows", R.string.quick_windows, Operation.FOCUS)
        if (mode == "stage") addSection(target, state, "groups", R.string.quick_groups, Operation.GROUP)
        addSection(target, state, "layouts", R.string.quick_layouts, Operation.RESTORE)
        addAppSearch(target, state)
    }

    private fun addAppSearch(parent: LinearLayout, state: JSONObject) {
        val rows = state.optJSONArray("apps") ?: return
        if (rows.length() == 0) return
        parent.addView(OpalCastTheme.buildSectionTitle(activity, OpalCastTheme.resolve(activity), activity.packString(R.string.quick_apps)))
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (rows.length() > QUICK_APP_COUNT) {
            parent.addView(EditText(activity).apply {
                val palette = OpalCastTheme.resolve(activity)
                hint = activity.packString(R.string.quick_search)
                setTextColor(palette.inkPrimary)
                setHintTextColor(palette.inkSecondary)
                background = OpalCastTheme.homeSurface(activity, palette, interactive = true)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                setSingleLine(true)
                minHeight = dp(48)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        updateApps(results, rows, s?.toString().orEmpty())
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            })
        }
        parent.addView(results)
        updateApps(results, rows, "")
    }

    private fun updateApps(parent: LinearLayout, rows: org.json.JSONArray, query: String) {
        parent.removeAllViews()
        val search = query.trim()
        val limit = if (search.isEmpty()) QUICK_APP_COUNT else SEARCH_RESULT_COUNT
        (0 until minOf(rows.length(), MAX_ROWS)).asSequence()
            .mapNotNull(rows::optJSONObject)
            .filter { it.optString("label").contains(search, ignoreCase = true) ||
                it.optString("detail").contains(search, ignoreCase = true) }
            .take(limit)
            .forEach { addRow(parent, it, Operation.LAUNCH) }
        if (parent.childCount == 0) parent.addView(text(activity.packString(R.string.quick_no_results), 13f))
    }

    private fun addSection(parent: LinearLayout, state: JSONObject, key: String, title: Int, op: Operation) {
        val rows = state.optJSONArray(key) ?: return
        if (rows.length() == 0) return
        parent.addView(OpalCastTheme.buildSectionTitle(activity, OpalCastTheme.resolve(activity), activity.getString(title)))
        for (index in 0 until minOf(rows.length(), MAX_ROWS)) {
            rows.optJSONObject(index)?.let { addRow(parent, it, op) }
        }
    }

    private fun addRow(parent: LinearLayout, row: JSONObject, op: Operation) {
        val id = row.optString("id").takeIf(String::isNotBlank) ?: return
        val label = row.optString("label").takeIf(String::isNotBlank) ?: return
        val detail = row.optString("detail").takeIf(String::isNotBlank)
        val line = listOfNotNull(if (row.optBoolean("active")) "✓  $label" else label, detail).joinToString("\n")
        parent.addView(action(line) {
            if (op == Operation.RESTORE) confirmRestore(label, id) else request(op, id)
        }.apply {
            quickDiagram(row.optJSONArray("diagram"), currentTextColor)?.let {
                it.setBounds(0, 0, dp(34), dp(24))
                compoundDrawablePadding = dp(8)
                setCompoundDrawablesRelative(it, null, null, null)
            }
        })
    }

    private fun confirmRestore(label: String, id: String) {
        val scope = snapshot?.optString("scope")
        confirmation = OpalCastTheme.dialogBuilder(activity)
            .setTitle(R.string.quick_restore)
            .setMessage(activity.packString(R.string.quick_restore_message, label))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.quick_restore) { _, _ ->
                if (snapshot?.optString("scope") == scope) request(Operation.RESTORE, id)
            }.show()
    }

    private fun action(title: String, click: () -> Unit) = Button(activity).apply {
        text = title
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minHeight = dp(48)
        val palette = OpalCastTheme.resolve(activity)
        val shape = OpalCastTheme.homeSurface(activity, palette, interactive = true)
        background = RippleDrawable(ColorStateList.valueOf(palette.accentSoft), shape, null)
        setTextColor(palette.inkPrimary)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        isEnabled = awaiting == null
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(6) }
        setOnClickListener { click() }
    }

    private fun text(value: String, size: Float) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(OpalCastTheme.resolve(activity).inkSecondary)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun dp(value: Int) = OpalCastTheme.dp(activity, value)
}

internal fun CastViewerActivity.createWorkspaceQuickController() =
    CastWorkspaceQuick(this) { connected && client?.sendWorkspaceQuick(it) == true }

internal fun CastViewerActivity.openWorkspaceQuick() {
    releaseHeldKeysAndResetIme()
    setToolbarExpanded(false)
    workspaceQuick.show(peerName)
}
