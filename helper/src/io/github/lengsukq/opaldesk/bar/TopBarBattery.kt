package io.github.lengsukq.opaldesk.bar

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText

internal data class BatteryReading(val percent: Int?, val charging: Boolean) {
    val low = !charging && percent != null && percent <= 15
    val outside = percent?.let { "$it%" } ?: "—"
    val inside = percent?.toString() ?: "—"

    fun description(zh: Boolean): String {
        val level = if (percent != null) outside else packText("ui.top_bar_battery.unknown.0b1ba129", "unknown", "未知", zh)
        val state = when {
            charging -> packText("ui.top_bar_battery.charging.c2e40ae3", ", charging", "，正在充电", zh)
            low -> packText("ui.top_bar_battery.low.d8913239", ", low", "，电量低", zh)
            else -> ""
        }
        return packText("ui.top_bar_battery.battery_arg1_arg2.9c381596", "Battery {arg1}{arg2}", "电池 {arg1}{arg2}", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(level), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(state)))
    }

    companion object {
        fun from(pct: Int, charging: Boolean) = BatteryReading(pct.takeIf { it in 0..100 }, charging)
    }
}

@Composable
internal fun TopBarBattery(
    pct: Int,
    charging: Boolean,
    display: BatteryDisplay,
    style: BarIconStyle = BarIconStyle.CLASSIC,
    tint: Color = OpalPalette.TextPrimary,
) {
    val reading = BatteryReading.from(pct, charging)
    val color = when {
        reading.charging -> OpalPalette.AccentEmerald
        reading.low -> OpalPalette.AccentDanger
        else -> tint
    }
    val dark = OpalPalette.isDark
    val label = reading.description(LocalConfiguration.current.locales[0].language == "zh")
    Row(
        Modifier.clearAndSetSemantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (display != BatteryDisplay.PERCENT) {
            val inside = display == BatteryDisplay.INSIDE
            val round = style == BarIconStyle.ROUND
            val bodyWidth = when {
                round -> if (inside) 22.dp else 17.dp
                inside -> 29.dp
                else -> 18.dp
            }
            val bodyHeight = when {
                round -> bodyWidth
                inside -> 15.dp
                else -> 12.dp
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                Box(Modifier.width(bodyWidth).height(bodyHeight), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.matchParentSize()) {
                        val ratio = reading.percent?.div(100f)
                        if (round) drawBatteryRing(color, ratio)
                        else drawBatteryBody(color, style, ratio, inside)
                    }
                    if (inside || reading.percent == null) {
                        // The meter is a fixed-size glyph: do not ellipsize “100” at large system fonts.
                        val digitSize = with(LocalDensity.current) {
                            (if (round && reading.percent == 100) 7.75.dp else 9.dp).toSp()
                        }
                        val ink = when {
                            style == BarIconStyle.SOLID && inside && (dark || reading.charging) -> Color(0xFF0B1520)
                            style == BarIconStyle.SOLID && inside -> Color.White
                            reading.low || reading.charging -> tint
                            else -> color
                        }
                        OpalText(reading.inside, fontSize = digitSize, fontWeight = FontWeight.Bold, color = ink, maxLines = 1)
                    }
                }
                if (!round) {
                    Canvas(Modifier.size(2.dp, 5.dp)) {
                        drawRoundRect(color, cornerRadius = CornerRadius(size.width / 2))
                    }
                }
            }
        }
        if (reading.charging) ChargingBolt(color)
        if (display == BatteryDisplay.PERCENT || display == BatteryDisplay.OUTSIDE) {
            OpalText(reading.outside, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (reading.low) color else tint, maxLines = 1)
        }
    }
}

private fun DrawScope.drawBatteryRing(color: Color, ratio: Float?) {
    val stroke = Stroke(width = 1.85.dp.toPx(), cap = StrokeCap.Round)
    val offset = Offset(stroke.width / 2, stroke.width / 2)
    val bounds = Size(size.width - stroke.width, size.height - stroke.width)
    drawArc(color.copy(alpha = .22f), 0f, 360f, false, offset, bounds, style = stroke)
    if (ratio != null && ratio > 0f) drawArc(color, -90f, 360f * ratio, false, offset, bounds, style = stroke)
}

private fun DrawScope.drawBatteryBody(color: Color, style: BarIconStyle, ratio: Float?, inside: Boolean) {
    val line = 1.dp.toPx()
    val radius = CornerRadius(if (style == BarIconStyle.CLASSIC) 2.dp.toPx() else 3.dp.toPx())
    val frame = Offset(line / 2, line / 2)
    val bounds = Size(size.width - line, size.height - line)
    if (style == BarIconStyle.SOLID) {
        // Interior numerals are the reading; preserve their contrast across every charge level.
        if (inside) {
            drawRoundRect(color, cornerRadius = radius)
        } else {
            drawRoundRect(color.copy(alpha = .24f), cornerRadius = radius)
            if (ratio != null) clipRect(right = size.width * ratio) { drawRoundRect(color, cornerRadius = radius) }
        }
        return
    }
    drawRoundRect(color, frame, bounds, radius, style = Stroke(line))
    if (ratio == null || ratio == 0f) return
    val inset = line * 2
    val width = size.width - 2 * inset
    val height = size.height - 2 * inset
    val ink = color.copy(alpha = if (inside) .20f else .90f)
    if (style == BarIconStyle.DUO) {
        val cell = (width - 3 * line) / 4
        for (i in 0..3) {
            val cellFill = (4f * ratio - i).coerceIn(0f, 1f)
            val origin = Offset(inset + i * (cell + line), inset)
            drawRoundRect(color.copy(alpha = .11f), origin, Size(cell, height), CornerRadius(line))
            if (cellFill > 0f) drawRoundRect(ink, origin, Size(cell * cellFill, height), CornerRadius(line))
        }
    } else {
        drawRoundRect(ink, Offset(inset, inset), Size(width * ratio, height), CornerRadius(line))
    }
}

@Composable
private fun ChargingBolt(color: Color) {
    Canvas(Modifier.size(8.dp, 12.dp)) {
        scale(size.width / 8f, size.height / 12f, pivot = Offset.Zero) {
            drawPath(Path().apply {
                moveTo(4.9f, .35f)
                lineTo(.35f, 6.9f)
                lineTo(3.35f, 6.9f)
                lineTo(2.5f, 11.7f)
                lineTo(7.65f, 4.8f)
                lineTo(4.45f, 4.8f)
                close()
            }, color)
        }
    }
}
