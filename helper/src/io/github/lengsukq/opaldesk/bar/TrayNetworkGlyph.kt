package io.github.lengsukq.opaldesk.bar

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.compositor.SystemTrayInfo
import io.github.lengsukq.opaldesk.ui.OpalPalette

internal enum class TrayLink { HIDDEN, ETHERNET, DISCONNECTED, WIFI }

internal data class TrayNetworkMark(val link: TrayLink, val strength: Int? = null) {
    fun description(zh: Boolean): String = when (link) {
        TrayLink.HIDDEN -> ""
        TrayLink.ETHERNET -> packText("ui.tray_network_glyph.ethernet_connected.6543cd57", "Ethernet connected", "有线网络已连接", zh)
        TrayLink.DISCONNECTED -> packText("ui.tray_network_glyph.wi_fi_disconnected.79c1983d", "Wi-Fi disconnected", "Wi-Fi 未连接", zh)
        TrayLink.WIFI -> when {
            strength == null -> packText("ui.tray_network_glyph.wi_fi_connected.05d8e84c", "Wi-Fi connected", "Wi-Fi 已连接", zh)
            zh -> "Wi-Fi 信号 ${strength + 1} / 4"
            else -> "Wi-Fi signal ${strength + 1} of 4"
        }
    }

    companion object {
        fun from(tray: SystemTrayInfo) = when {
            tray.wifiConnected -> TrayNetworkMark(TrayLink.WIFI, tray.wifiSignalLevel.takeIf { it in 0..3 })
            tray.ethernetConnected -> TrayNetworkMark(TrayLink.ETHERNET)
            tray.wifiEnabled -> TrayNetworkMark(TrayLink.DISCONNECTED)
            else -> TrayNetworkMark(TrayLink.HIDDEN)
        }
    }
}

@Composable
internal fun TrayNetworkGlyph(
    tray: SystemTrayInfo,
    style: BarIconStyle = BarIconStyle.CLASSIC,
    size: Dp = 15.dp,
    tint: Color = OpalPalette.TextPrimary,
) {
    val mark = TrayNetworkMark.from(tray)
    if (mark.link == TrayLink.HIDDEN) return
    val label = mark.description(LocalConfiguration.current.locales[0].language == "zh")
    Canvas(Modifier.size(size).semantics { contentDescription = label }) {
        scale(this.size.minDimension / 24f, pivot = Offset.Zero) {
            if (mark.link == TrayLink.ETHERNET) {
                drawEthernet(style, tint)
            } else {
                drawRadio(style, tint, mark)
            }
        }
    }
}

private fun DrawScope.drawEthernet(style: BarIconStyle, tint: Color) {
    val radius = when (style) {
        BarIconStyle.CLASSIC -> 0f
        BarIconStyle.ROUND -> 4f
        else -> 2f
    }
    val corner = CornerRadius(radius)
    if (style == BarIconStyle.DUO) {
        drawRoundRect(tint.copy(alpha = tint.alpha * .22f), Offset(3f, 5f), Size(18f, 14f), corner)
    }
    drawRoundRect(tint, Offset(3f, 5f), Size(18f, 14f), corner, style = Stroke(2f))
    for (x in 8..16 step 4) drawLine(tint, Offset(x.toFloat(), 5f), Offset(x.toFloat(), 10.5f), 2f, StrokeCap.Round)
    if (style == BarIconStyle.SOLID) {
        drawRoundRect(tint, Offset(3f, 13f), Size(18f, 6f), corner)
    }
}

/** Four real RSSI levels (dot through full). Unknown RSSI gets an unmetered hollow fan. */
private fun DrawScope.drawRadio(style: BarIconStyle, tint: Color, mark: TrayNetworkMark) {
    val connected = mark.link == TrayLink.WIFI
    val level = mark.strength
    val tip = Offset(12f, 19.2f)
    fun ray(radius: Float, width: Float, sweep: Float, ink: Color, cap: StrokeCap = StrokeCap.Round) {
        drawArc(ink, 270f - sweep / 2, sweep, false, tip - Offset(radius, radius),
            Size(radius * 2, radius * 2), style = Stroke(width, cap = cap))
    }
    fun strengthInk(step: Int, alpha: Float = 1f) = tint.copy(alpha = tint.alpha * when {
        !connected -> .35f
        level == null -> .76f
        level >= step -> alpha
        else -> .21f
    })
    val dot = strengthInk(0)
    when {
        connected && level == null -> {
            ray(13f, 2.3f, 90f, tint)
            drawCircle(tint, 2.6f, Offset(12f, 16.5f), style = Stroke(2f))
        }
        style == BarIconStyle.CLASSIC -> {
            // Preserve the original nested arcs, with enough separation for mdpi panels.
            for (step in 1..3) ray(1.8f + step * 3.6f, 2f, 90f, strengthInk(step))
            drawCircle(dot, 1.65f, tip)
        }
        style == BarIconStyle.ROUND -> {
            // Soft, broad arches. The outer band progressively widens at levels 2 and 3.
            ray(12.5f, 3.1f, 102f, strengthInk(3))
            if (level == 2) ray(12.5f, 3.1f, 45f, strengthInk(2))
            ray(7.25f, 3.1f, 94f, strengthInk(1))
            drawCircle(dot, 2.1f, Offset(12f, 18.5f))
        }
        style == BarIconStyle.SOLID -> {
            // Filled fan: fill from the apex outwards, without gaps between levels.
            fun fan(radius: Float, color: Color) = drawArc(
                color, 225f, 90f, true, tip - Offset(radius, radius), Size(radius * 2, radius * 2),
            )
            if (level != 3) fan(14.5f, strengthInk(3))
            if (connected && level != null) fan(4f + level * 3.5f, tint)
            drawCircle(dot, 1.25f, Offset(12f, 18f))
        }
        else -> {
            // Separate concentric bands. Keep the outermost active band strongest.
            for (step in 1..3) {
                ray(1f + step * 4.1f, 2.9f, 96f,
                    strengthInk(step, if (level == step) 1f else .66f), StrokeCap.Butt)
            }
            drawCircle(dot, 1.7f, Offset(12f, 18.8f))
        }
    }
    if (!connected) drawLine(tint, Offset(4.4f, 4f), Offset(20f, 19.6f), 2.4f, StrokeCap.Round)
}
