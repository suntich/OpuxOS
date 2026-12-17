package io.github.lengsukq.opalcast.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opaldesk.l10n.packString
import io.github.lengsukq.opaldesk.window.CastDockPreferences
import io.github.lengsukq.opaldesk.window.CastHandlePainter
import io.github.lengsukq.opaldesk.window.CastHandleStyle
import io.github.lengsukq.opaldesk.window.castDockDp

internal fun buildCastHandleSettings(context: Context, palette: OpalCastPalette) = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    val preferences = CastDockPreferences(context)
    val toggle = Switch(context).apply {
        text = context.packString(R.string.cast_tools_title)
        setTextColor(palette.inkPrimary)
        minHeight = castDockDp(48)
        isChecked = preferences.toolbarVisible
    }
    val hint = TextView(context).apply {
        text = context.packString(R.string.cast_tools_hint)
        setTextColor(palette.inkSecondary)
        textSize = 12f
    }
    val editor = CastHandleEditor(context, palette, preferences)
    fun show(shown: Boolean) {
        hint.visibility = if (shown) View.GONE else View.VISIBLE
        editor.visibility = if (shown) View.VISIBLE else View.GONE
    }
    addView(toggle)
    addView(hint)
    addView(editor)
    show(toggle.isChecked)
    toggle.setOnCheckedChangeListener { _, shown ->
        preferences.toolbarVisible = shown
        show(shown)
    }
}

private class CastHandleEditor(
    context: Context,
    private val palette: OpalCastPalette,
    private val preferences: CastDockPreferences,
) : LinearLayout(context) {
    private var style = preferences.handleStyle
    private val painter = CastHandlePainter(resources.displayMetrics.density, palette.isDark, palette.inkPrimary, palette.accent)
    private val preview = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val half = width / 2f
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            painter.draw(canvas, half, height.toFloat(), style, null, if (rtl) 1f else 0f)
            val saved = canvas.save()
            canvas.translate(half, 0f)
            painter.draw(canvas, half, height.toFloat(), style, null, if (rtl) 0f else 1f)
            canvas.restoreToCount(saved)
        }
    }
    private val syncControls = mutableListOf<() -> Unit>()

    init {
        orientation = VERTICAL
        addView(label(R.string.cast_handle_title))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
                0xFF275487.toInt(), 0xFF176E82.toInt(), 0xFF504779.toInt(),
            )).apply { cornerRadius = castDockDp(18).toFloat() }
            addView(preview, LayoutParams(MATCH_PARENT, castDockDp(CastHandleStyle.DIAMETER.last + 12)))
            addView(LinearLayout(context).apply {
                for (id in listOf(R.string.cast_handle_live, R.string.cast_handle_idle)) {
                    addView(label(id).apply {
                        gravity = Gravity.CENTER
                        setTextColor(android.graphics.Color.WHITE)
                        setPadding(0, 0, 0, castDockDp(8))
                    }, LayoutParams(0, WRAP_CONTENT, 1f))
                }
            })
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = castDockDp(8) })
        addView(label(R.string.cast_handle_hint).apply { textSize = 12f })
        addSlider(R.string.cast_handle_size, CastHandleStyle.DIAMETER, " dp", { it.diameterDp }) { copy(diameterDp = it) }
        addSlider(R.string.cast_handle_fill, CastHandleStyle.FILL, "%", { it.idleFillTransparency }) { copy(idleFillTransparency = it) }
        addSlider(R.string.cast_handle_rim, CastHandleStyle.RIM, "%", { it.idleRimTransparency }) { copy(idleRimTransparency = it) }
        addView(OpalCastTheme.buildPillButton(context, context.packString(R.string.cast_handle_reset),
            palette.accentSoft, palette.accent, palette.accentBorder) {
            style = CastHandleStyle()
            preferences.handleStyle = style
            syncControls.forEach { it() }
            preview.invalidate()
        }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END })
    }

    private fun label(id: Int) = TextView(context).apply {
        text = context.packString(id)
        textSize = 13f
        setPadding(0, castDockDp(6), 0, 0)
        setTextColor(palette.inkSecondary)
    }

    private fun addSlider(
        id: Int,
        range: IntRange,
        suffix: String,
        value: (CastHandleStyle) -> Int,
        change: CastHandleStyle.(Int) -> CastHandleStyle,
    ) {
        val title = label(id)
        addView(title)
        val name = title.text
        val slider = object : SeekBar(context) {
            var cancelled = false
            override fun onTouchEvent(event: MotionEvent): Boolean {
                cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL
                return super.onTouchEvent(event)
            }
        }.apply {
            max = range.last - range.first
            minimumHeight = castDockDp(48)
            progressTintList = ColorStateList.valueOf(palette.accent)
            thumbTintList = progressTintList
        }
        fun render() {
            val amount = value(style).toString() + suffix
            title.text = "$name  ·  $amount"
            slider.contentDescription = if (Build.VERSION.SDK_INT >= 30) name else title.text
            if (Build.VERSION.SDK_INT >= 30) slider.stateDescription = amount
        }
        fun sync() {
            slider.progress = value(style) - range.first
            render()
        }
        syncControls.add(::sync)
        sync()
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            var tracking = false
            override fun onStartTrackingTouch(bar: SeekBar) { tracking = true }
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                style = style.change(progress + range.first)
                render()
                preview.invalidate()
                if (!tracking) preferences.handleStyle = style
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                tracking = false
                if (slider.cancelled) {
                    style = preferences.handleStyle
                    sync()
                    preview.invalidate()
                } else preferences.handleStyle = style
            }
        })
        addView(slider, LayoutParams(MATCH_PARENT, castDockDp(48)))
    }
}
