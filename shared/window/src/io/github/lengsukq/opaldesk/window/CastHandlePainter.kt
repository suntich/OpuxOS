package io.github.lengsukq.opaldesk.window

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.roundToInt

/** Same glass and chevron for both Android receivers and their live settings previews. */
internal class CastHandlePainter(
    private val density: Float,
    dark: Boolean,
    foreground: Int,
    private val accent: Int,
) {
    private val rect = RectF()
    private val matrix = Matrix()
    private val gradient = LinearGradient(0f, 0f, 0f, 1f,
        if (dark) 0xEE1D2434.toInt() else 0xF5FFFFFF.toInt(),
        if (dark) 0xE6131824.toInt() else 0xEBF4F7FC.toInt(), Shader.TileMode.CLAMP)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gradient }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = foreground
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val keyline = Paint(arrow).apply { color = if (dark) Color.BLACK else Color.WHITE }
    private val chevron = Path()

    fun draw(canvas: Canvas, width: Float, height: Float, style: CastHandleStyle,
             edge: CastDockEdge?, idle: Float, highlight: Boolean = false) {
        val diameter = minOf(style.diameterDp * density, width, height)
        if (diameter <= 0f) return
        val tucked = diameter * .5f
        val gap = minOf(2f * density, (minOf(width, height) - diameter) / 2f)
        val left = (width - diameter) / 2f
        val top = (height - diameter) / 2f
        when (edge) {
            CastDockEdge.LEFT -> rect.set(gap, top, gap + tucked, top + diameter)
            CastDockEdge.RIGHT -> rect.set(width - gap - tucked, top, width - gap, top + diameter)
            CastDockEdge.TOP -> rect.set(left, gap, left + diameter, gap + tucked)
            CastDockEdge.BOTTOM -> rect.set(left, height - gap - tucked, left + diameter, height - gap)
            null -> rect.set(left, top, left + diameter, top + diameter)
        }

        val progress = if (highlight) 0f else idle.coerceIn(0f, 1f)
        val bodyAlpha = 1f - progress * style.idleFillTransparency / 100f
        matrix.setScale(1f, rect.height())
        matrix.postTranslate(0f, rect.top)
        gradient.setLocalMatrix(matrix)
        fill.alpha = (255 * bodyAlpha).roundToInt()
        val radius = minOf(rect.width(), rect.height()) / 2f
        canvas.drawRoundRect(rect, radius, radius, fill)

        // An actual stroke (not a white layer behind the fill) makes these sliders independent.
        rim.color = if (highlight) accent else Color.WHITE
        rim.strokeWidth = (if (highlight) 2f else 1.25f) * density
        if (!highlight) rim.alpha = (200 * (1f - progress * style.idleRimTransparency / 100f)).roundToInt()
        rect.inset(rim.strokeWidth / 2f, rim.strokeWidth / 2f)
        canvas.drawRoundRect(rect, radius, radius, rim)
        drawArrow(canvas, diameter, edge, bodyAlpha)
    }

    private fun drawArrow(canvas: Canvas, diameter: Float, edge: CastDockEdge?, bodyAlpha: Float) {
        val angle = when (edge) {
            CastDockEdge.LEFT -> -90f
            CastDockEdge.RIGHT -> 90f
            CastDockEdge.BOTTOM -> 180f
            else -> 0f
        }
        val x = rect.centerX()
        val y = rect.centerY()
        val span = diameter * .12f
        chevron.rewind()
        chevron.moveTo(x - span, y - span / 2f)
        chevron.lineTo(x, y + span / 2f)
        chevron.lineTo(x + span, y - span / 2f)
        arrow.strokeWidth = maxOf(1.5f * density, diameter * .045f)
        arrow.alpha = (255 * maxOf(.65f, bodyAlpha)).roundToInt()
        val saved = canvas.save()
        canvas.rotate(angle, x, y)
        // Keep a subtle contour on transparent glass, even over a same-colour video frame.
        if (bodyAlpha < .65f) {
            keyline.strokeWidth = arrow.strokeWidth + 2f * density
            keyline.alpha = (180 * (.65f - bodyAlpha)).roundToInt()
            canvas.drawPath(chevron, keyline)
        }
        canvas.drawPath(chevron, arrow)
        canvas.restoreToCount(saved)
    }

    val centerX get() = rect.centerX()
    val centerY get() = rect.centerY()
}
