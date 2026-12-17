package io.github.lengsukq.opaldesk.widgets.renderers

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.LocalOpalColors
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.widgets.DesktopWidgetInstance
import io.github.lengsukq.opaldesk.widgets.DockTelemetryMath
import io.github.lengsukq.opaldesk.widgets.WidgetFeed
import io.github.lengsukq.opaldesk.widgets.rememberWidgetReading
import io.github.lengsukq.opaldesk.widgets.WidgetSizeClass
import io.github.lengsukq.opaldesk.widgets.options
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------------------
// System Performance Monitor Widget
// ---------------------------------------------------------------------------

@Composable
fun SystemMonitorWidgetContent(
    instance: DesktopWidgetInstance,
    sizeClass: WidgetSizeClass,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val stats = rememberWidgetReading(WidgetFeed.MONITOR, instance.options().optInt("sampleSeconds", 5))
    val sample = stats.dock
    val gib = 1024f * 1024f * 1024f

    val ramColor = metricTintColor(stats.memory.fraction, colors.accentCyan, colors.accentAmber, colors.accentDanger)
    val storageColor = metricTintColor(stats.storage.fraction, colors.accentEmerald, colors.accentAmber, colors.accentDanger)
    val tempColor = when {
        sample.tempCelsius >= 42f -> colors.accentDanger
        sample.tempCelsius >= 37f -> colors.accentAmber
        else -> colors.accentBlue
    }
    val isCompact = sizeClass == WidgetSizeClass.COMPACT
    val isExpanded = sizeClass == WidgetSizeClass.EXPANDED

    Box(modifier = modifier.fillMaxSize()) {
        WidgetAmbientGlow(
            accent = ramColor,
            centerFractionX = 0.18f,
            centerFractionY = 0.16f,
            radiusFraction = 0.72f,
        )
        WidgetAmbientGlow(
            accent = storageColor,
            centerFractionX = 0.86f,
            centerFractionY = 0.82f,
            radiusFraction = 0.62f,
            alpha = 0.12f,
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Header bar: title + battery power and temperature.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                WidgetGlassBadge(
                    text = packText("ui.utility_widgets.system.ed217879", "System", "性能仪表", isZh),
                    accent = ramColor,
                    dotColor = colors.accentEmerald,
                )
                WidgetGlassBadge(
                    text = buildString {
                        if (sample.powerWatts.isFinite()) {
                            append(DockTelemetryMath.formatWatts(sample.powerWatts, sample.isCharging))
                            append(" · ")
                        }
                        if (sample.tempCelsius.isFinite()) {
                            append(String.format(Locale.US, if (isCompact) "%.0f°" else "%.1f°C", sample.tempCelsius))
                        } else {
                            append(sample.batteryText)
                        }
                    },
                    accent = if (sample.powerWatts.isFinite() && sample.isCharging) colors.accentEmerald else tempColor,
                )
            }

            // Arc gauges row
            val gaugeSize = when {
                isCompact -> 54.dp
                isExpanded -> 86.dp
                else -> 68.dp
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                LiquidArcGauge(
                    progress = stats.memory.fraction,
                    valueText = if (stats.memory.known) "${(stats.memory.fraction * 100f).roundToInt()}%" else "—",
                    label = packText("ui.utility_widgets.ram.7d19034b", "RAM", "内存", isZh),
                    sublabel = if (!isCompact && stats.memory.known) {
                        String.format(Locale.US, "%.1f/%.0fG", stats.memory.used / gib, stats.memory.total / gib)
                    } else {
                        null
                    },
                    accent = ramColor,
                    gaugeSize = gaugeSize,
                )
                LiquidArcGauge(
                    progress = stats.storage.fraction,
                    valueText = if (stats.storage.known) "${(stats.storage.fraction * 100f).roundToInt()}%" else "—",
                    label = packText("ui.utility_widgets.disk.34e95381", "Disk", "存储", isZh),
                    sublabel = if (!isCompact && stats.storage.known) {
                        String.format(Locale.US, "%.0f/%.0fG", stats.storage.used / gib, stats.storage.total / gib)
                    } else {
                        null
                    },
                    accent = storageColor,
                    gaugeSize = gaugeSize,
                )
                if (isExpanded) {
                    val tempNorm = if (sample.tempCelsius.isFinite()) ((sample.tempCelsius - 20f) / 30f).coerceIn(0f, 1f) else 0f
                    LiquidArcGauge(
                        progress = tempNorm,
                        valueText = if (sample.tempCelsius.isFinite()) String.format(Locale.US, "%.0f°", sample.tempCelsius) else "—",
                        label = packText("ui.utility_widgets.temp.e279e799", "Temp", "电池温度", isZh),
                        sublabel = sample.batteryText,
                        accent = tempColor,
                        gaugeSize = gaugeSize,
                    )
                }
            }

            // Bottom real-time network speed capsule
            WidgetInnerPanel(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 12.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OpalText(
                            text = "↓",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        OpalText(
                            text = formatNetRate(sample.rxBytesPerSec),
                            color = colors.textPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OpalText(
                            text = "↑",
                            color = colors.accentEmerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        OpalText(
                            text = formatNetRate(sample.txBytesPerSec),
                            color = colors.textPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidArcGauge(
    progress: Float,
    valueText: String,
    label: String,
    sublabel: String?,
    accent: Color,
    gaugeSize: Dp,
) {
    val colors = LocalOpalColors.current
    val clamped = progress.coerceIn(0f, 1f)
    val trackColor = if (colors.isDark) Color(0x28FFFFFF) else Color(0x240F172A)
    val startAngle = 135f
    val maxSweep = 270f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(
            modifier = Modifier.size(gaugeSize),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = (size.minDimension * 0.11f).coerceAtLeast(4.5.dp.toPx())
                val inset = strokePx * 0.65f
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                val topLeft = Offset(inset, inset)

                drawArc(
                    color = trackColor,
                    startAngle = startAngle,
                    sweepAngle = maxSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                val sweep = (maxSweep * clamped).coerceAtLeast(4f)
                drawArc(
                    brush = Brush.linearGradient(
                        listOf(accent.copy(alpha = 0.65f), accent),
                    ),
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
                val tipAngleRad = (startAngle + sweep) * (PI / 180.0)
                val cx = size.width * 0.5f + cos(tipAngleRad).toFloat() * (arcSize.width * 0.5f)
                val cy = size.height * 0.5f + sin(tipAngleRad).toFloat() * (arcSize.height * 0.5f)
                drawCircle(
                    color = accent.copy(alpha = 0.32f),
                    radius = strokePx * 0.95f,
                    center = Offset(cx, cy),
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f),
                    radius = strokePx * 0.32f,
                    center = Offset(cx, cy),
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                OpalText(
                    text = valueText,
                    color = colors.textPrimary,
                    fontSize = if (gaugeSize >= 80.dp) 15.sp else 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
                OpalText(
                    text = label,
                    color = colors.textMuted,
                    fontSize = 9.sp,
                    maxLines = 1,
                )
            }
        }
        if (!sublabel.isNullOrBlank()) {
            OpalText(
                text = sublabel,
                color = colors.textSecondary,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
    }
}

private fun formatNetRate(bytesPerSec: Long): String {
    if (bytesPerSec < 0) return "—"
    val safe = bytesPerSec
    return when {
        safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", safe / (1024.0 * 1024.0))
        safe >= 1024L -> String.format(Locale.US, "%.0f KB/s", safe / 1024.0)
        else -> "$safe B/s"
    }
}

private fun metricTintColor(
    progress: Float,
    normal: Color,
    warn: Color,
    high: Color,
): Color = when {
    progress >= 0.85f -> high
    progress >= 0.70f -> warn
    else -> normal
}

// ---------------------------------------------------------------------------
// Minimalist Liquid Glass Monthly Calendar Widget
// ---------------------------------------------------------------------------

private data class CalendarDayCell(
    val day: Int,
    val inCurrentMonth: Boolean,
    val isToday: Boolean,
    val isWeekend: Boolean,
)

@Composable
fun CalendarWidgetContent(
    instance: DesktopWidgetInstance,
    sizeClass: WidgetSizeClass,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val accent = Color(0xFF5E5CE6)
    var todayCal by remember { mutableStateOf(Calendar.getInstance()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            val now = Calendar.getInstance()
            if (now.get(Calendar.YEAR) != todayCal.get(Calendar.YEAR) ||
                now.get(Calendar.DAY_OF_YEAR) != todayCal.get(Calendar.DAY_OF_YEAR)) todayCal = now
        }
    }
    val todayYear = todayCal.get(Calendar.YEAR)
    val todayMonth = todayCal.get(Calendar.MONTH)
    val todayDay = todayCal.get(Calendar.DAY_OF_MONTH)

    var monthOffset by remember(instance.id) { mutableIntStateOf(0) }
    var selectedDay by remember(instance.id, monthOffset) { mutableIntStateOf(-1) }

    val displayCal = remember(monthOffset, todayYear, todayMonth) {
        Calendar.getInstance().apply {
            set(Calendar.YEAR, todayYear)
            set(Calendar.MONTH, todayMonth)
            set(Calendar.DAY_OF_MONTH, 1)
            add(Calendar.MONTH, monthOffset)
        }
    }
    val displayYear = displayCal.get(Calendar.YEAR)
    val displayMonth = displayCal.get(Calendar.MONTH)
    val isCurrentMonth = displayYear == todayYear && displayMonth == todayMonth

    val mondayFirst = instance.options().optBoolean("mondayFirst",isZh)
    val cells = remember(displayYear, displayMonth, mondayFirst, todayYear, todayMonth, todayDay) {
        buildMonthGridCells(
            year = displayYear,
            month = displayMonth,
            mondayFirst = mondayFirst,
            todayYear = todayYear,
            todayMonth = todayMonth,
            todayDay = todayDay,
        )
    }
    val weekHeaders = remember(isZh, mondayFirst) {
        val headers = listOf(packText("ui.utility_widgets.m.662e4a96", "M", "一", isZh), packText("ui.utility_widgets.t.d7ed46ce", "T", "二", isZh), packText("ui.utility_widgets.w.0b3fe8b7", "W", "三", isZh), packText("ui.utility_widgets.t.d7ed46ce", "T", "四", isZh), packText("ui.utility_widgets.f.9f1447f1", "F", "五", isZh), packText("ui.utility_widgets.s.f9e3a98c", "S", "六", isZh), packText("ui.utility_widgets.s.f9e3a98c", "S", "日", isZh))
        if (mondayFirst) headers else listOf(headers.last()) + headers.dropLast(1)
    }
    val monthTitle = remember(displayYear, displayMonth, isZh) {
        if (isZh) {
            "${displayYear}年 ${displayMonth + 1}月"
        } else {
            val names = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
            "${names[displayMonth.coerceIn(0, 11)]} $displayYear"
        }
    }
    val isExpanded = sizeClass == WidgetSizeClass.EXPANDED

    Box(modifier = modifier.fillMaxSize()) {
        WidgetAmbientGlow(
            accent = accent,
            centerFractionX = 0.85f,
            centerFractionY = 0.14f,
            radiusFraction = 0.74f,
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(if (isExpanded) 8.dp else 5.dp),
        ) {
            // Header: Month title + Today button + Prev/Next month buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OpalText(
                    text = monthTitle,
                    color = colors.textPrimary,
                    fontSize = if (isExpanded) 15.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (!isCurrentMonth) accent.copy(alpha = if (colors.isDark) 0.28f else 0.18f)
                                else OpalPalette.ChipFill,
                            )
                            .border(
                                0.75.dp,
                                if (!isCurrentMonth) accent.copy(alpha = 0.55f) else colors.borderHairline,
                                CircleShape,
                            )
                            .clickable {
                                monthOffset = 0
                                selectedDay = -1
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        OpalText(
                            text = packText("ui.utility_widgets.today.1ea7ee48", "Today", "今天", isZh),
                            color = if (!isCurrentMonth) accent else colors.textSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    CalendarNavButton(label = "‹", onClick = { monthOffset -= 1 })
                    CalendarNavButton(label = "›", onClick = { monthOffset += 1 })
                }
            }

            // Weekday header row
            Row(modifier = Modifier.fillMaxWidth()) {
                weekHeaders.forEachIndexed { idx, dayName ->
                    val isWeekendCol = if (isZh) idx >= 5 else (idx == 0 || idx == 6)
                    OpalText(
                        text = dayName,
                        color = if (isWeekendCol) accent.copy(alpha = 0.85f) else colors.textMuted,
                        fontSize = if (isExpanded) 11.sp else 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Month day grid (5 or 6 rows)
            val rows = remember(cells) { cells.chunked(7) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                rows.forEach { week ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        week.forEach { cell ->
                            val isSelected = cell.inCurrentMonth && cell.day == selectedDay && !cell.isToday
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = cell.inCurrentMonth) {
                                        selectedDay = if (selectedDay == cell.day) -1 else cell.day
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (cell.isToday) {
                                    Box(
                                        modifier = Modifier
                                            .size(if (isExpanded) 30.dp else 23.dp)
                                            .clip(CircleShape)
                                            .background(
                                                Brush.radialGradient(
                                                    listOf(
                                                        OpalPalette.AccentBlue,
                                                        accent,
                                                    ),
                                                ),
                                            )
                                            .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        OpalText(
                                            text = cell.day.toString(),
                                            color = Color.White,
                                            fontSize = if (isExpanded) 12.sp else 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                        )
                                    }
                                } else {
                                    val bg = if (isSelected) {
                                        accent.copy(alpha = if (colors.isDark) 0.24f else 0.14f)
                                    } else {
                                        Color.Transparent
                                    }
                                    val border = if (isSelected) {
                                        accent.copy(alpha = 0.50f)
                                    } else {
                                        Color.Transparent
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(if (isExpanded) 28.dp else 22.dp)
                                            .clip(CircleShape)
                                            .background(bg)
                                            .border(0.8.dp, border, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val textColor = when {
                                            !cell.inCurrentMonth -> colors.textMuted.copy(alpha = 0.34f)
                                            isSelected -> accent
                                            cell.isWeekend -> colors.textSecondary
                                            else -> colors.textPrimary
                                        }
                                        OpalText(
                                            text = cell.day.toString(),
                                            color = textColor,
                                            fontSize = if (isExpanded) 11.5.sp else 10.sp,
                                            fontWeight = if (cell.inCurrentMonth) FontWeight.Medium else FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarNavButton(
    label: String,
    onClick: () -> Unit,
) {
    val colors = LocalOpalColors.current
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (colors.isDark) Color(0x22FFFFFF) else Color(0x70FFFFFF))
            .border(0.75.dp, colors.borderHairline, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        OpalText(
            text = label,
            color = colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun buildMonthGridCells(
    year: Int,
    month: Int,
    mondayFirst: Boolean,
    todayYear: Int,
    todayMonth: Int,
    todayDay: Int,
): List<CalendarDayCell> {
    val firstCal = Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month)
        set(Calendar.DAY_OF_MONTH, 1)
    }
    val daysInMonth = firstCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val firstDow = firstCal.get(Calendar.DAY_OF_WEEK) // Sun=1..Sat=7
    val leadingBlanks = if (mondayFirst) {
        (firstDow - Calendar.MONDAY + 7) % 7
    } else {
        firstDow - Calendar.SUNDAY
    }

    val prevCal = (firstCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
    val prevMonthDays = prevCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val totalSlots = if (leadingBlanks + daysInMonth > 35) 42 else 35
    val out = ArrayList<CalendarDayCell>(totalSlots)

    for (slot in 0 until totalSlots) {
        val col = slot % 7
        val isWeekend = if (mondayFirst) col >= 5 else (col == 0 || col == 6)
        when {
            slot < leadingBlanks -> {
                val day = prevMonthDays - leadingBlanks + 1 + slot
                out.add(CalendarDayCell(day = day, inCurrentMonth = false, isToday = false, isWeekend = isWeekend))
            }
            slot < leadingBlanks + daysInMonth -> {
                val day = slot - leadingBlanks + 1
                val isToday = year == todayYear && month == todayMonth && day == todayDay
                out.add(CalendarDayCell(day = day, inCurrentMonth = true, isToday = isToday, isWeekend = isWeekend))
            }
            else -> {
                val day = slot - leadingBlanks - daysInMonth + 1
                out.add(CalendarDayCell(day = day, inCurrentMonth = false, isToday = false, isWeekend = isWeekend))
            }
        }
    }
    return out
}
