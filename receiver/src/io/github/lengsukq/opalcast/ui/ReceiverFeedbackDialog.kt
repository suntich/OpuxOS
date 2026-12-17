package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.text.InputFilter
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.diagnostics.ReceiverDiagnosticLogs
import io.github.lengsukq.opalcast.diagnostics.ReceiverFeedback
import io.github.lengsukq.opaldesk.diagnostics.FeedbackKind
import io.github.lengsukq.opaldesk.diagnostics.ManualUploadResult

internal fun showReceiverFeedback(activity: Activity, kind: FeedbackKind = FeedbackKind.BUG, onSubmitted: () -> Unit = {}) {
    if (!ReceiverFeedback.configured()) {
        Toast.makeText(activity, R.string.feedback_unconfigured, Toast.LENGTH_LONG).show()
        return
    }
    val pal = OpalCastTheme.resolve(activity)
    val dp = { v: Int -> OpalCastTheme.dp(activity, v) }
    val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun addItem(view: android.view.View, top: Int = 10) {
        form.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
        })
    }
    fun field(labelRes: Int, max: Int, singleLine: Boolean = true): EditText {
        addItem(TextView(activity).apply {
            setText(labelRes)
            setTextColor(pal.inkSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }, 12)
        return OpalCastDialog.styledInput(activity, pal, singleLine = singleLine).apply {
            filters = arrayOf(InputFilter.LengthFilter(max))
            addItem(this, 6)
        }
    }
    val quota = TextView(activity).apply {
        text = activity.getString(R.string.feedback_quota, ReceiverFeedback.remaining(activity))
        setTextColor(pal.accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        background = OpalCastTheme.roundedDrawable(activity, pal.accentSoft, 12, pal.accentBorder, 0.8f)
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }
    addItem(quota, 0)
    val previous = ReceiverFeedback.lastCode(activity)
    if (previous.isNotBlank()) addItem(TextView(activity).apply {
        text = activity.getString(R.string.feedback_previous, previous)
        setTextColor(pal.accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setOnClickListener { copyReceiverCode(activity, previous) }
    }, 8)
    val name = field(R.string.feedback_name, 64).apply { setText(ReceiverFeedback.lastName(activity)) }
    val desc = field(R.string.feedback_description, 2000, false)
    val code = field(R.string.feedback_host_code, 9)
    val logs = CheckBox(activity).apply {
        setText(R.string.feedback_include_logs)
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        isChecked = kind == FeedbackKind.BUG
    }
    addItem(logs, 10)
    addItem(TextView(activity).apply {
        setText(R.string.feedback_privacy)
        setTextColor(pal.inkMuted)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        setLineSpacing(dp(2).toFloat(), 1f)
    }, 6)
    val dialog = OpalCastTheme.dialogBuilder(activity)
        .setTitle(if (kind == FeedbackKind.FEATURE) activity.getString(R.string.feedback_feature) else activity.getString(R.string.feedback_bug))
        .setView(form)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.feedback_submit, null)
        .create()
    dialog.setOnShowListener {
        val button = dialog.getButton(DialogInterface.BUTTON_POSITIVE) ?: return@setOnShowListener
        button.isEnabled = ReceiverFeedback.remaining(activity) > 0
        button.setOnClickListener {
            val reporter = name.text.toString().trim()
            val description = desc.text.toString().trim()
            val rawCode = code.text.toString().trim()
            if (reporter.isBlank()) { name.error = activity.getString(R.string.feedback_required); return@setOnClickListener }
            if (description.isBlank()) { desc.error = activity.getString(R.string.feedback_required); return@setOnClickListener }
            if (rawCode.isNotEmpty() && ReceiverDiagnosticLogs.normalizeCode(rawCode) == null) {
                code.error = activity.getString(R.string.feedback_bad_code)
                return@setOnClickListener
            }
            val include = logs.isChecked
            button.isEnabled = false
            button.setText(R.string.feedback_uploading)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.isEnabled = false
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            listOf(name, desc, code, logs).forEach { it.isEnabled = false }
            ReceiverFeedback.submit(activity, reporter, description, rawCode, include, kind) { result ->
                if (activity.isFinishing || (android.os.Build.VERSION.SDK_INT >= 17 && activity.isDestroyed) || !dialog.isShowing) return@submit
                when (result) {
                    is ManualUploadResult.Success -> {
                        dialog.dismiss()
                        onSubmitted()
                        OpalCastTheme.dialogBuilder(activity)
                            .setTitle(R.string.feedback_success)
                            .setMessage(activity.getString(R.string.feedback_success_code, result.shortCode))
                            .setPositiveButton(R.string.feedback_copy) { _, _ -> copyReceiverCode(activity, result.shortCode) }
                            .setNegativeButton(android.R.string.ok, null).show()
                    }
                    is ManualUploadResult.Failure -> {
                        dialog.setCancelable(true)
                        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.isEnabled = true
                        listOf(name, desc, code, logs).forEach { it.isEnabled = true }
                        val remaining = ReceiverFeedback.remaining(activity)
                        quota.text = activity.getString(R.string.feedback_quota, remaining)
                        button.isEnabled = remaining > 0
                        button.setText(R.string.feedback_submit)
                        Toast.makeText(activity, R.string.feedback_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
    dialog.show()
}

private fun copyReceiverCode(activity: Activity, code: String) {
    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?.setPrimaryClip(ClipData.newPlainText("Feedback code", code))
    Toast.makeText(activity, R.string.feedback_copied, Toast.LENGTH_SHORT).show()
}
