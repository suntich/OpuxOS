package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.ui.packText

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.widgets.data.WeatherSnapshot

@Composable
internal fun PerfPowerCapsuleBody(
    t: DockTelemetrySnapshot,
    vertical: Boolean,
    accent: Color,
) {
    val wattText = DockTelemetryMath.formatWatts(t.powerWatts, t.isCharging)
    val tempText = DockTelemetryMath.formatTemp(t.tempCelsius)
    val wattColor = if (t.isCharging) OpalPalette.AccentEmerald else OpalPalette.TextPrimary
    if (vertical) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(wattText, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = wattColor, fontFamily = FontFamily.Monospace, maxLines = 1)
            OpalText(tempText, fontSize = 8.5.sp, color = OpalPalette.TextSecondary, fontFamily = FontFamily.Monospace, maxLines = 1)
            MicroLoadBarRow("C", t.cpuPercent, accent, compact = true)
            MicroLoadBarRow(t.secondaryLoadLabel.take(1), t.secondaryLoadPercent, OpalPalette.AccentCyan, compact = true)
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OpalText(wattText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = wattColor, fontFamily = FontFamily.Monospace)
                OpalText(tempText, fontSize = 9.sp, color = OpalPalette.TextSecondary, fontFamily = FontFamily.Monospace)
            }
            MicroLoadBarRow("C", t.cpuPercent, accent, compact = false)
            MicroLoadBarRow(t.secondaryLoadLabel.take(1), t.secondaryLoadPercent, OpalPalette.AccentCyan, compact = false)
        }
    }
}

@Composable
private fun MicroLoadBarRow(
    label: String,
    percent: Int,
    barColor: Color,
    compact: Boolean,
) {
    val clamped = percent.coerceIn(0, 100)
    val trackColor = OpalPalette.TextPrimary.copy(alpha = if (OpalPalette.isDark) 0.14f else 0.10f)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        OpalText(
            text = label,
            fontSize = if (compact) 7.5.sp else 8.sp,
            fontWeight = FontWeight.SemiBold,
            color = OpalPalette.TextSecondary,
            fontFamily = FontFamily.Monospace,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(3.5.dp)
                .clip(CircleShape)
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction = clamped / 100f)
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
        if (!compact) {
            OpalText(
                text = if (percent < 0) "—" else "$clamped%",
                fontSize = 8.sp,
                color = OpalPalette.TextSecondary,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
internal fun TimeStatusCapsuleBody(
    t: DockTelemetrySnapshot,
    vertical: Boolean,
    accent: Color,
    showTemperature: Boolean,
) {
    val metricText = if (showTemperature) DockTelemetryMath.formatTemp(t.tempCelsius) else "C ${t.cpuText}"
    val wattText = DockTelemetryMath.formatWatts(t.powerWatts, t.isCharging)
    val batColor = if (t.isCharging) OpalPalette.AccentEmerald else OpalPalette.TextSecondary
    if (vertical) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(t.timeText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1)
            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(1.dp)
                    .background(OpalPalette.BorderHairline),
            )
            OpalText(t.batteryText, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = batColor, fontFamily = FontFamily.Monospace, maxLines = 1)
            OpalText(wattText, fontSize = 8.5.sp, color = accent, fontFamily = FontFamily.Monospace, maxLines = 1)
            OpalText(metricText, fontSize = 8.sp, color = OpalPalette.TextSecondary, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    } else {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                text = t.timeText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                OpalText(
                    text = "${if (t.isCharging) "⚡" else ""}${t.batteryText}·$wattText",
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = batColor,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
                OpalText(
                    text = metricText,
                    fontSize = 8.sp,
                    color = accent,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun BatteryChargeCapsuleBody(
    t: DockTelemetrySnapshot,
    vertical: Boolean,
    showStatus: Boolean,
    isZh: Boolean,
) {
    val chargeStatus = if (t.batteryPercent < 0) "—" else if (t.isCharging) (packText("ui.dock_widget_capsules.charge.beeb6caa", "Charge", "充电", isZh)) else (packText("ui.dock_widget_capsules.discharge.d5a829f7", "Discharge", "放电", isZh))
    val ringColor = when {
        t.isCharging -> OpalPalette.AccentEmerald
        t.batteryPercent <= 15 -> OpalPalette.AccentDanger
        t.batteryPercent <= 25 -> OpalPalette.AccentAmber
        else -> OpalPalette.AccentBlue
    }
    val wattText = DockTelemetryMath.formatWatts(t.powerWatts, t.isCharging)
    val tempText = if (showStatus) chargeStatus else DockTelemetryMath.formatTemp(t.tempCelsius)
    if (vertical) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            MiniBatteryRing(t.batteryPercent, t.isCharging, ringColor, size = 28.dp)
            OpalText(wattText, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = ringColor, fontFamily = FontFamily.Monospace, maxLines = 1)
            OpalText(tempText, fontSize = 8.5.sp, color = OpalPalette.TextSecondary, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    } else {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MiniBatteryRing(t.batteryPercent, t.isCharging, ringColor, size = 26.dp)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                OpalText(wattText, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = ringColor, fontFamily = FontFamily.Monospace, maxLines = 1)
                OpalText(
                    text = "${t.batteryText} · $tempText",
                    fontSize = 8.5.sp,
                    color = OpalPalette.TextSecondary,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MiniBatteryRing(
    percent: Int,
    isCharging: Boolean,
    ringColor: Color,
    size: Dp,
) {
    val track = OpalPalette.TextPrimary.copy(alpha = if (OpalPalette.isDark) 0.16f else 0.12f)
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val sw = 2.6.dp.toPx()
            val inset = sw / 2f
            val arcSize = Size(this.size.width - sw, this.size.height - sw)
            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = sw, cap = StrokeCap.Round),
            )
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = (percent.coerceIn(0, 100) / 100f) * 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = sw, cap = StrokeCap.Round),
            )
        }
        OpalText(
            text = if (isCharging) "⚡" else if (percent < 0) "—" else "$percent",
            fontSize = if (isCharging) 9.sp else 8.sp,
            fontWeight = FontWeight.Bold,
            color = ringColor,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
internal fun MiniMediaCapsuleBody(
    title: String,
    isPlaying: Boolean,
    artworkBase64: String,
    vertical: Boolean,
    accent: Color,
    interactive: Boolean,
    onPlayPause: () -> Unit,
    onNextTrack: () -> Unit,
    onPreviousTrack: () -> Unit,
    showPrevious: Boolean,
) {
    val artBitmap = remember(artworkBase64) {
        if (artworkBase64.isBlank()) {
            null
        } else {
            runCatching {
                val bytes = Base64.decode(artworkBase64, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val artBox: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(if (showPrevious && vertical) 21.dp else 28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.72f), OpalPalette.AccentBlue.copy(alpha = 0.65f))))
                .border(0.6.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (artBitmap != null) {
                Image(
                    bitmap = artBitmap,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                OpalText("♪", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }

    if (vertical) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            artBox()
            if (showPrevious) MiniMediaIconButton(isPause = false, isNext = false, isPrevious = true, interactive = interactive, onClick = onPreviousTrack)
            MiniMediaIconButton(isPause = isPlaying, isNext = false, interactive = interactive, onClick = onPlayPause)
            MiniMediaIconButton(isPause = false, isNext = true, interactive = interactive, onClick = onNextTrack)
        }
    } else {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            artBox()
            if (showPrevious) MiniMediaIconButton(isPause = false, isNext = false, isPrevious = true, interactive = interactive, onClick = onPreviousTrack)
            else Spacer(Modifier.width(4.dp))
            MiniMediaIconButton(isPause = isPlaying, isNext = false, interactive = interactive, onClick = onPlayPause)
            MiniMediaIconButton(isPause = false, isNext = true, interactive = interactive, onClick = onNextTrack)
        }
    }
}

@Composable
private fun MiniMediaIconButton(
    isPause: Boolean,
    isNext: Boolean,
    interactive: Boolean,
    onClick: () -> Unit,
    isPrevious: Boolean = false,
) {
    val tint = OpalPalette.TextPrimary
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(OpalPalette.ChipFill)
            .then(if (interactive) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(11.dp)) {
            val w = size.width
            val h = size.height
            if (isPrevious) {
                val tri = Path().apply {
                    moveTo(w * 0.86f, h * 0.15f)
                    lineTo(w * 0.32f, h * 0.50f)
                    lineTo(w * 0.86f, h * 0.85f)
                    close()
                }
                drawPath(tri, color = tint)
                drawRoundRect(tint, Offset(w * 0.10f, h * 0.16f), Size(w * 0.16f, h * 0.68f), CornerRadius(1.5f, 1.5f))
            } else if (isNext) {
                val tri = Path().apply {
                    moveTo(w * 0.14f, h * 0.15f)
                    lineTo(w * 0.68f, h * 0.50f)
                    lineTo(w * 0.14f, h * 0.85f)
                    close()
                }
                drawPath(tri, color = tint)
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.74f, h * 0.16f),
                    size = Size(w * 0.16f, h * 0.68f),
                    cornerRadius = CornerRadius(1.5f, 1.5f),
                )
            } else if (isPause) {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.20f, h * 0.16f),
                    size = Size(w * 0.22f, h * 0.68f),
                    cornerRadius = CornerRadius(2f, 2f),
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.58f, h * 0.16f),
                    size = Size(w * 0.22f, h * 0.68f),
                    cornerRadius = CornerRadius(2f, 2f),
                )
            } else {
                val tri = Path().apply {
                    moveTo(w * 0.24f, h * 0.14f)
                    lineTo(w * 0.86f, h * 0.50f)
                    lineTo(w * 0.24f, h * 0.86f)
                    close()
                }
                drawPath(tri, color = tint)
            }
        }
    }
}

@Composable
internal fun TimeWeatherCapsuleBody(
    t: DockTelemetrySnapshot,
    w: WeatherSnapshot,
    vertical: Boolean,
    isZh: Boolean,
    accent: Color,
    fahrenheit: Boolean,
) {
    val tempText = if (w.isPlaceholder) "—°" else if (fahrenheit) "${kotlin.math.round(w.temperatureC * 1.8 + 32).toInt()}°F" else "${w.temperatureC}°C"
    val weatherGlyph = if (w.isPlaceholder) "—" else when (w.weatherCode) {
        0 -> if (w.isDay) "☀" else "☾"
        1, 2 -> "⛅"
        3, 45, 48 -> "☁"
        in 51..67, in 80..82 -> "🌧"
        in 71..77, 85, 86 -> "❄"
        in 95..99 -> "⛈"
        else -> "☀"
    }
    val dateLabel = if (isZh) t.dateShortZh else t.dateShortEn
    if (vertical) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(t.timeText, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1)
            OpalText(weatherGlyph, fontSize = 14.sp)
            OpalText(tempText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = accent, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    } else {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                OpalText(t.timeText, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                OpalText(dateLabel, fontSize = 8.sp, color = OpalPalette.TextSecondary)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                OpalText(weatherGlyph, fontSize = 12.sp)
                OpalText(tempText, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = accent, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
internal fun NetFpsCapsuleBody(
    t: DockTelemetrySnapshot,
    vertical: Boolean,
    accent: Color,
    showRefresh: Boolean,
) {
    val statusText = if (showRefresh) t.refreshText else when (t.networkOnline) {
        true -> "ON"
        false -> "OFF"
        null -> "—"
    }
    val downText = DockTelemetryMath.formatNetSpeed(t.rxBytesPerSec)
    val upText = DockTelemetryMath.formatNetSpeed(t.txBytesPerSec)
    val dotColor = when (t.networkOnline) {
        true -> OpalPalette.AccentEmerald
        false -> OpalPalette.AccentAmber
        null -> OpalPalette.TextSecondary
    }
    if (vertical) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(dotColor))
                OpalText(statusText, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = accent, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            OpalText("↓$downText", fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1)
            OpalText("↑$upText", fontSize = 8.sp, color = OpalPalette.TextSecondary, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    } else {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                OpalText("↓$downText", fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                OpalText("↑$upText", fontSize = 8.5.sp, color = OpalPalette.TextSecondary, fontFamily = FontFamily.Monospace)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(modifier = Modifier.size(5.5.dp).clip(CircleShape).background(dotColor))
                OpalText(statusText, fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = accent, fontFamily = FontFamily.Monospace)
            }
        }
    }
}
