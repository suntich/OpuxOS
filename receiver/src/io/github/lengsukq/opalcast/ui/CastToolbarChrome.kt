package io.github.lengsukq.opalcast.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.TextView

/** Normalized vector glyphs following the line weights and geometry of Desk's ChromeGlyph. */
internal enum class CastToolbarGlyph {
    GRIP, BACK, HOME, KEYBOARD, DESKTOP, MIRROR, MORE, DISCONNECT, COLLAPSE, EXPAND,
    BITRATE, PERFORMANCE, REFRESH, EXIT_FULLSCREEN, MIC, CAMERA, FLIP_CAMERA, APPS, FLOAT, POWER
}

internal class CastToolbarIcon(private val glyph: CastToolbarGlyph, private val sizePx: Int, private val colors: ColorStateList) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun isStateful() = colors.isStateful
    override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun draw(canvas: Canvas) {
        paint.color = colors.getColorForState(state, colors.defaultColor)
        val save = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        fun line(x: Float, y: Float, x2: Float, y2: Float) = canvas.drawLine(x, y, x2, y2, paint)
        fun path(vararg points: Float, close: Boolean = false) {
            val p = Path().apply { moveTo(points[0], points[1]); for (i in 2 until points.size step 2) lineTo(points[i], points[i+1]); if (close) close() }
            canvas.drawPath(p, paint)
        }
        fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float = 2f) = canvas.drawRoundRect(l,t,r,b,radius,radius,paint)
        fun dot(x: Float, y: Float, radius: Float = 1.4f) { paint.style = Paint.Style.FILL; canvas.drawCircle(x,y,radius,paint); paint.style = Paint.Style.STROKE }
        fun arc(l: Float,t: Float,r: Float,b: Float,start: Float,sweep: Float) = canvas.drawArc(l,t,r,b,start,sweep,false,paint)
        fun monitor() { rect(2.5f,3.5f,21.5f,17f); line(12f,17f,12f,20.5f); line(8f,20.5f,16f,20.5f) }
        when (glyph) {
            CastToolbarGlyph.GRIP -> for (x in listOf(9f,15f)) for (y in listOf(6f,12f,18f)) dot(x,y,1.3f)
            CastToolbarGlyph.BACK -> path(16f,4f,7f,12f,16f,20f)
            CastToolbarGlyph.HOME -> { path(3f,11f,12f,3.5f,21f,11f); path(6f,10.5f,6f,20f,18f,20f,18f,10.5f) }
            CastToolbarGlyph.KEYBOARD -> { rect(2f,5f,22f,19f); for(x in listOf(6f,10f,14f,18f)) dot(x,10f,1f); line(7f,15f,17f,15f) }
            CastToolbarGlyph.DESKTOP -> monitor()
            CastToolbarGlyph.MIRROR -> { rect(2f,3f,18f,15f); rect(14f,10f,22f,21f); line(7f,18f,11f,18f) }
            CastToolbarGlyph.MORE -> { for(x in listOf(5f,12f,19f)) dot(x,12f,1.5f) }
            CastToolbarGlyph.DISCONNECT -> { line(6f,6f,18f,18f); line(18f,6f,6f,18f) }
            CastToolbarGlyph.COLLAPSE -> path(5f,15f,12f,8f,19f,15f)
            CastToolbarGlyph.EXPAND -> path(5f,9f,12f,16f,19f,9f)
            CastToolbarGlyph.BITRATE -> { line(4f,19f,4f,15f); line(9f,19f,9f,11f); line(14f,19f,14f,7f); line(19f,19f,19f,3f) }
            CastToolbarGlyph.PERFORMANCE -> { arc(3f,4f,21f,22f,180f,180f); line(12f,13f,17f,8f); dot(12f,13f) }
            CastToolbarGlyph.REFRESH -> { arc(4f,4f,20f,20f,-55f,290f); path(16f,4f,20f,8f,20f,3f) }
            CastToolbarGlyph.EXIT_FULLSCREEN -> { path(3f,9f,9f,9f,9f,3f); path(21f,9f,15f,9f,15f,3f); path(3f,15f,9f,15f,9f,21f); path(21f,15f,15f,15f,15f,21f) }
            CastToolbarGlyph.MIC -> { rect(8f,2.5f,16f,13.5f,4f); arc(5f,5.5f,19f,17f,0f,180f); line(12f,17f,12f,21f); line(8f,21f,16f,21f) }
            CastToolbarGlyph.CAMERA -> { rect(2f,6f,15f,18f); path(15f,10f,22f,6.5f,22f,17.5f,15f,14f,close=true) }
            CastToolbarGlyph.FLIP_CAMERA -> { arc(4f,4f,20f,20f,210f,125f); path(16f,7f,20f,8f,20f,4f); arc(4f,4f,20f,20f,30f,125f); path(8f,17f,4f,16f,4f,20f) }
            CastToolbarGlyph.APPS -> for(x in listOf(5f,12f,19f)) for(y in listOf(5f,12f,19f)) dot(x,y,2f)
            CastToolbarGlyph.FLOAT -> { rect(3f,3f,21f,21f); rect(12f,12f,19f,19f,1f) }
            CastToolbarGlyph.POWER -> { arc(4f,4.5f,20f,21f,-52f,284f); line(12f,2.5f,12f,11f) }
        }
        canvas.restoreToCount(save)
    }
}

/** Keep actual action labels separate from visual content, including state changes on icon-only chips. */
internal class CastControlChip(
    context: Context, private val palette: OpalCastPalette, private val iconOnly: Boolean,
    private val danger: Boolean = false, private val activeTint: Int = palette.accent,
) : TextView(context) {
    private var actionLabel: String? = null
    private var actionGlyph: CastToolbarGlyph? = null
    private var centerIcon: CastToolbarIcon? = null
    private val iconColors = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_selected), intArrayOf()),
        intArrayOf(palette.inkMuted, activeTint, if (danger) palette.danger else palette.inkPrimary),
    )
    init {
        gravity = Gravity.CENTER
        setTextColor(iconColors)
        isFocusable = true
        minHeight = OpalCastTheme.dp(context, 48)
        val p = OpalCastTheme.dp(context, 6)
        setPadding(p,p,p,p)
        compoundDrawablePadding = OpalCastTheme.dp(context, 4)
        textSize = 11.5f
        background = StateListDrawable().apply {
            fun surface(fill: Int, stroke: Int = android.graphics.Color.TRANSPARENT) = OpalCastTheme.roundedDrawable(context, fill, 14, stroke, 1.5f)
            val normal = if (danger) palette.dangerSoft else if (iconOnly) android.graphics.Color.TRANSPARENT else palette.chipBg
            val active = (activeTint and 0xffffff) or 0x29000000
            addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_selected), surface(active, palette.accent))
            addState(intArrayOf(android.R.attr.state_focused), surface(normal, palette.accent))
            addState(intArrayOf(android.R.attr.state_pressed), surface(palette.accentSoft))
            addState(intArrayOf(android.R.attr.state_selected), surface(active))
            addState(intArrayOf(), surface(normal))
        }
    }
    fun setAction(label: String, glyph: CastToolbarGlyph) {
        if (actionLabel == label && actionGlyph == glyph) return
        actionLabel = label
        actionGlyph = glyph
        contentDescription = label
        if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = label
        text = if (iconOnly) "" else label
        val icon = CastToolbarIcon(glyph, OpalCastTheme.dp(context, 20), iconColors)
        if (iconOnly) {
            centerIcon = icon
            invalidate()
        } else {
            setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // An empty TextView still reserves one line of text; draw icon-only content at the true center.
        val icon = centerIcon ?: return
        val size = icon.intrinsicWidth
        val left = (width - size) / 2
        val top = (height - size) / 2
        icon.bounds = Rect(left, top, left + size, top + size)
        icon.state = drawableState
        icon.draw(canvas)
    }
}
