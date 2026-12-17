package io.github.lengsukq.opalcast.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import org.json.JSONArray

internal fun quickDiagram(json: JSONArray?, color: Int): Drawable? {
    val boxes = (0 until minOf(json?.length() ?: 0, 10)).mapNotNull { index ->
        val box = json?.optJSONArray(index)?.takeIf { it.length() == 4 } ?: return@mapNotNull null
        List(4) { (box.opt(it) as? Number)?.toFloat() ?: Float.NaN }
            .takeIf { it.all { n -> n in 0f..1f } && it[2] > it[0] && it[3] > it[1] }
    }
    if (boxes.isEmpty()) return null
    return object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }

        override fun draw(canvas: Canvas) {
            fun x(value: Float) = bounds.left + 1 + (bounds.width() - 2) * value
            fun y(value: Float) = bounds.top + 1 + (bounds.height() - 2) * value
            boxes.forEach { (left, top, right, bottom) -> canvas.drawRect(x(left), y(top), x(right), y(bottom), paint) }
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Required by Drawable")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
