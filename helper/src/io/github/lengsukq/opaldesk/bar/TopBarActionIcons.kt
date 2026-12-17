package io.github.lengsukq.opaldesk.bar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import io.github.lengsukq.opaldesk.compositor.DesktopBellIcon
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon

internal fun topActionGlyph(id: String): ChromeGlyph? = when (id) {
    BarComponentId.APPS -> ChromeGlyph.APPS_GRID
    BarComponentId.SEARCH -> ChromeGlyph.SEARCH
    BarComponentId.CONTROL -> ChromeGlyph.CONTROL_CENTER
    BarComponentId.EXPOSE -> ChromeGlyph.EXPOSE
    BarComponentId.TILE -> ChromeGlyph.TILE_LEFT
    BarComponentId.FULLSCREEN -> ChromeGlyph.MAXIMIZE
    BarComponentId.NOTIFICATION -> ChromeGlyph.NOTIFICATIONS
    "screen" -> ChromeGlyph.SCREEN_OFF
    "trackpad" -> ChromeGlyph.EXTERNAL_MONITOR
    else -> null
}

/** Keep the same component identity for previews, overflow recovery and the interactive menu. */
@Composable
internal fun TopActionIcon(id: String, style: BarIconStyle, tint: Color, size: Dp) {
    val glyph = topActionGlyph(id) ?: return
    when {
        glyph == ChromeGlyph.NOTIFICATIONS -> BarNotificationIcon(style, tint, size)
        style == BarIconStyle.CLASSIC -> OpalGlyphIcon(glyph, tint, size)
        glyph == ChromeGlyph.MAXIMIZE || glyph == ChromeGlyph.SCREEN_OFF || glyph == ChromeGlyph.EXTERNAL_MONITOR ->
            Canvas(Modifier.size(size)) {
                scale(this.size.minDimension / 24f, pivot = Offset.Zero) {
                    when (glyph) {
                        ChromeGlyph.MAXIMIZE -> drawFullscreen(style, tint)
                        ChromeGlyph.SCREEN_OFF -> drawPhonePower(style, tint)
                        else -> drawTrackpad(style, tint)
                    }
                }
            }
        else -> BarActionIcon(glyph, style, tint, size)
    }
}

/** Do-not-disturb and unread badges remain separate live indicators, not part of the drawing. */
@Composable
internal fun BarNotificationIcon(
    style: BarIconStyle,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (style == BarIconStyle.CLASSIC) {
        DesktopBellIcon(tint, modifier.size(size))
        return
    }
    Canvas(modifier.size(size)) {
        scale(this.size.minDimension / 24f, pivot = Offset.Zero) {
            if (style == BarIconStyle.DUO) {
                // Layered notification cards: no permanent dot that might imply a new message.
                drawRoundRect(tint.copy(alpha = tint.alpha * .45f), Offset(5f, 2.5f), Size(14f, 2.5f), CornerRadius(1.25f))
                drawRoundRect(tint.copy(alpha = tint.alpha * .22f), Offset(3f, 7.5f), Size(18f, 13f), CornerRadius(3.5f))
                drawRoundRect(tint, Offset(3f, 7.5f), Size(18f, 13f), CornerRadius(3.5f), style = Stroke(1.85f))
                drawLine(tint, Offset(7f, 12.25f), Offset(17f, 12.25f), 1.9f, StrokeCap.Round)
                drawLine(tint, Offset(7f, 16f), Offset(12f, 16f), 1.9f, StrokeCap.Round)
            } else {
                val bowl = Path().apply {
                    moveTo(12f, 4f)
                    cubicTo(7.6f, 4f, 5.8f, 7.1f, 5.8f, 11f)
                    cubicTo(5.8f, 14.3f, 3.5f, 14.9f, 3.5f, 16.2f)
                    cubicTo(3.5f, 18f, 20.5f, 18f, 20.5f, 16.2f)
                    cubicTo(20.5f, 14.9f, 18.2f, 14.3f, 18.2f, 11f)
                    cubicTo(18.2f, 7.1f, 16.4f, 4f, 12f, 4f)
                    close()
                }
                if (style == BarIconStyle.SOLID) {
                    // One fill also when the Dock uses translucent inactive icons.
                    bowl.addOval(androidx.compose.ui.geometry.Rect(10.3f, 1.8f, 13.7f, 5.2f))
                    drawPath(bowl, tint)
                } else {
                    drawCircle(tint, 1.7f, Offset(12f, 3.5f))
                    drawPath(bowl, tint, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                drawArc(tint, 20f, 140f, false, Offset(9.8f, 18.3f), Size(4.4f, 3.1f),
                    style = Stroke(2.2f, cap = StrokeCap.Round))
            }
        }
    }
}

private fun DrawScope.drawFullscreen(style: BarIconStyle, tint: Color) {
    if (style == BarIconStyle.DUO) {
        drawRoundRect(tint.copy(alpha = tint.alpha * .25f), Offset(3f, 3f), Size(18f, 18f), CornerRadius(4f))
    }
    val line = if (style == BarIconStyle.SOLID) 3.5f else 2.15f
    val corner = Path().apply {
        moveTo(4f, 9f)
        lineTo(4f, 6f)
        quadraticTo(4f, 4f, 6f, 4f)
        lineTo(9f, 4f)
    }
    repeat(4) { index ->
        rotate(index * 90f, Offset(12f, 12f)) {
            if (style == BarIconStyle.ROUND) {
                drawPath(corner, tint, style = Stroke(line, cap = StrokeCap.Round))
            } else if (index % 2 == 0) {
                drawLine(tint, Offset(4.5f, 4.5f), Offset(9.75f, 9.75f), line, StrokeCap.Round)
                drawPath(corner, tint, style = Stroke(line, cap = StrokeCap.Round))
            }
        }
    }
}

private fun DrawScope.drawPhonePower(style: BarIconStyle, tint: Color) {
    val frame = Offset(5.75f, 2.5f)
    val bounds = Size(12.5f, 19f)
    if (style == BarIconStyle.DUO) {
        drawRoundRect(tint.copy(alpha = tint.alpha * .25f), frame, bounds, CornerRadius(3.3f))
    }
    drawRoundRect(tint, frame, bounds, CornerRadius(3.3f), style = Stroke(if (style == BarIconStyle.SOLID) 3f else 2f))
    drawLine(tint, Offset(10.2f, 17.8f), Offset(13.8f, 17.8f), 1.8f, StrokeCap.Round)
    if (style == BarIconStyle.SOLID) {
        drawRoundRect(tint, Offset(6.25f, 3.25f), Size(11.5f, 11.5f), CornerRadius(2f))
    } else {
        drawArc(tint, -50f, 280f, false, Offset(8.9f, 7.9f), Size(6.2f, 6.2f), style = Stroke(1.75f, cap = StrokeCap.Round))
        drawLine(tint, Offset(12f, 6f), Offset(12f, 10f), 1.8f, StrokeCap.Round)
    }
}

private fun DrawScope.drawTrackpad(style: BarIconStyle, tint: Color) {
    val frame = Offset(2.5f, 4f)
    val bounds = Size(19f, 16f)
    if (style == BarIconStyle.DUO) {
        drawRoundRect(tint.copy(alpha = tint.alpha * .26f), frame, bounds, CornerRadius(3.5f))
        drawCircle(tint, 2f, Offset(13.75f, 9.25f))
    }
    drawRoundRect(tint, frame, bounds, CornerRadius(3.5f), style = Stroke(2f))
    if (style == BarIconStyle.SOLID) {
        drawRoundRect(tint, Offset(2.5f, 4f), Size(19f, 9f), CornerRadius(2.5f))
    } else {
        drawLine(tint, Offset(3f, 14.4f), Offset(21f, 14.4f), 1.9f)
    }
    drawLine(tint, Offset(12f, 14.4f), Offset(12f, 20f), 1.9f)
}
