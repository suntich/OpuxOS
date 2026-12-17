package io.github.lengsukq.opalcast.ui

import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.policy.ReceiverPolicy
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs
import io.github.lengsukq.opaldesk.input.FrameRatePolicy
import io.github.lengsukq.opaldesk.l10n.packString

private const val CUSTOM_FPS = -1

/** Redraw only this row, preserving scroll position and the settings search. */
internal fun buildCastFrameRateSelector(context: Context, pal: OpalCastPalette): LinearLayout {
    val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val ceiling = ReceiverPolicy.maxTargetFps(Build.VERSION.SDK_INT)
    val presets = if (ceiling == 60) listOf(0, 30, 60) else FrameRatePolicy.PRESETS
    val auto = context.packString(R.string.workspace_auto)
    val config = context.resources.configuration
    val columns = when (config.screenWidthDp / config.fontScale.coerceAtLeast(1f)) {
        in 0f..300f -> 2
        in 300f..420f -> 3
        in 420f..730f -> 5
        else -> 9
    }
    val title = TextView(context).apply { setTextColor(pal.inkPrimary); textSize = 12.5f }
    container.addView(title)
    val choices = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    container.addView(choices)
    container.addView(TextView(context).apply {
        text = context.packString(R.string.target_fps_hint)
        setTextColor(pal.inkSecondary)
        textSize = 11.5f
        setPadding(0, OpalCastTheme.dp(context, 6), 0, 0)
    })
    fun refresh(fps: Int) {
        val label = if (fps == 0) auto else "$fps FPS"
        title.text = context.packString(R.string.cast_target_fps, label)
        val selection = if (fps in presets) fps else CUSTOM_FPS
        val items = presets.map { it to if (it == 0) auto else it.toString() } +
            (CUSTOM_FPS to if (selection == CUSTOM_FPS) label else context.packString(R.string.target_fps_custom))
        choices.removeAllViews()
        items.chunked(columns).forEach { row ->
            val track = OpalCastTheme.buildSegmentedTrack(context, pal, row, selection) { next ->
                fun commit(value: Int) {
                    ReceiverPrefs.setPreferredFps(context, value)
                    refresh(ReceiverPrefs.getPreferredFps(context))
                }
                if (next == CUSTOM_FPS) showFrameRateInput(context, fps, ceiling, ::commit)
                else if (next != fps) commit(next)
            }
            choices.addView(track, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = OpalCastTheme.dp(context, 6) })
        }
    }
    refresh(ReceiverPrefs.getPreferredFps(context))
    return container
}

private fun showFrameRateInput(context: Context, fps: Int, ceiling: Int, onCommit: (Int) -> Unit) {
    val pal = OpalCastTheme.resolve(context)
    val dp = { v: Int -> OpalCastTheme.dp(context, v) }
    val min = FrameRatePolicy.MIN_TARGET
    val input = OpalCastDialog.styledInput(context, pal, hintText = "$min–$ceiling FPS").apply {
        // Ask the IME for digits without stripping minus signs or punctuation from pasted text.
        setRawInputType(InputType.TYPE_CLASS_NUMBER)
        imeOptions = EditorInfo.IME_ACTION_DONE
        if (fps > 0) {
            setText(fps.toString())
            selectAll()
        }
    }
    val errorLabel = TextView(context).apply {
        setTextColor(pal.danger)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        visibility = View.GONE
    }
    val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(errorLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
    }
    val dialog = OpalCastTheme.dialogBuilder(context)
        .setTitle(context.packString(R.string.target_fps_custom) + " FPS")
        .setMessage("$min–$ceiling FPS")
        .setView(content)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(android.R.string.ok, null)
        .create()
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dialog.show()
    fun apply() {
        val value = FrameRatePolicy.parseCustom(input.text.toString(), ceiling)
        if (value == null) {
            errorLabel.text = context.packString(R.string.target_fps_invalid, min, ceiling)
            errorLabel.visibility = View.VISIBLE
        } else {
            dialog.dismiss()
            onCommit(value)
        }
    }
    dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener { apply() }
    input.setOnEditorActionListener { _, action, _ ->
        (action == EditorInfo.IME_ACTION_DONE).also { if (it) apply() }
    }
    input.requestFocus()
}
