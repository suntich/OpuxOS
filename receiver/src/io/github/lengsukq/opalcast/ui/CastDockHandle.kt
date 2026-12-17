package io.github.lengsukq.opalcast.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opaldesk.l10n.packString
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastHandlePainter
import io.github.lengsukq.opaldesk.window.CastHandleStyle
import io.github.lengsukq.opaldesk.window.castDockDp

/** Only the painted layers fade. Keep the full target and the existing click/drag recognizer. */
internal class CastDockHandle(context: Context, palette: OpalCastPalette) : View(context) {
    var edge: CastDockEdge? = null
        set(value) { if (field != value) { field = value; invalidate() } }
    private val painter = CastHandlePainter(resources.displayMetrics.density, palette.isDark, palette.inkPrimary, palette.accent)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.emerald }
    private val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    private val exploration = AccessibilityManager.TouchExplorationStateChangeListener { wake() }
    private var mediaActive = false
    private var style = CastHandleStyle()
    private var normalHandle = false
    private var touching = false
    private var fade: ValueAnimator? = null
    private var idle = 0f
    val interacting get() = touching || isHovered || isFocused
    private val dim = Runnable {
        if (canDim()) {
            fade = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = CastHandleStyle.FADE_MS.toLong()
                addUpdateListener { idle = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    }

    init {
        contentDescription = context.packString(R.string.viewer_toolbar_handle)
        isFocusable = true
        setOnFocusChangeListener { _, _ -> wake() }
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val target = castDockDp(style.targetDp)
        setMeasuredDimension(resolveSize(target, widthMeasureSpec), resolveSize(target, heightMeasureSpec))
    }

    fun applyStyle(next: CastHandleStyle, normal: Boolean) {
        if (style.targetDp != next.targetDp) requestLayout()
        style = next
        normalHandle = normal
        wake()
    }

    fun showMediaActive(active: Boolean) {
        if (mediaActive == active) return
        mediaActive = active
        contentDescription = if (active) context.packString(R.string.viewer_toolbar_handle) + ". " +
            context.packString(R.string.cast_edge_av_active) else context.packString(R.string.viewer_toolbar_handle)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        accessibility.addTouchExplorationStateChangeListener(exploration)
        wake()
    }

    override fun onDetachedFromWindow() {
        accessibility.removeTouchExplorationStateChangeListener(exploration)
        stop()
        super.onDetachedFromWindow()
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val handled = super.dispatchHoverEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER || event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) wake()
        return handled
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; wake() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { touching = false; wake() }
        }
        return super.dispatchTouchEvent(event)
    }

    fun stop() {
        touching = false
        normalHandle = false
        wake()
    }

    private fun canDim() = normalHandle && style.fades && !interacting && isAttachedToWindow &&
        visibility == VISIBLE && !accessibility.isTouchExplorationEnabled

    private fun wake() {
        removeCallbacks(dim)
        fade?.cancel()
        fade = null
        idle = 0f
        invalidate()
        if (canDim()) postDelayed(dim, CastHandleStyle.IDLE_MS)
    }

    override fun onDraw(canvas: Canvas) {
        painter.draw(canvas, width.toFloat(), height.toFloat(), style, edge, idle, isFocused || isActivated)
        if (mediaActive) {
            val offset = castDockDp(style.diameterDp) * .15f
            canvas.drawCircle(painter.centerX + offset, painter.centerY + offset, castDockDp(2).toFloat(), light)
        }
    }
}
