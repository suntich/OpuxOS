package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import io.github.lengsukq.opaldesk.ui.desktopVerticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

internal object WidgetFutureTimePolicy {
    fun futureMinute(date: LocalDate, hour: Int, minute: Int, now: Instant, zone: ZoneId): Instant? {
        if (hour !in 0..23 || minute !in 0..59) return null
        val local = date.atTime(hour, minute)
        return zone.rules.getValidOffsets(local).map { local.toInstant(it) }.sorted().firstOrNull { it > now }
    }

    fun nextMinute(now: Instant, zone: ZoneId): ZonedDateTime =
        now.plusSeconds(60L - Math.floorMod(now.epochSecond, 60L)).atZone(zone).withNano(0)
}

internal fun formatWidgetDeadline(ms: Long, isZh: Boolean): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(
        DateTimeFormatter.ofPattern(if (isZh) "M月d日 HH:mm" else "MMM d, HH:mm", if (isZh) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH)
    )

/** In-tree modal: safe on an external Presentation display; no native window is spawned. */
@Composable
internal fun WidgetFutureDateTimePicker(
    modalKey: String,
    initialMs: Long,
    isZh: Boolean,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    fun tr(zh: String, en: String) = if (isZh) zh else en
    val zone = remember { ZoneId.systemDefault() }
    val initial = remember(initialMs) {
        val now = Instant.now()
        if (initialMs > now.toEpochMilli()) Instant.ofEpochMilli(initialMs).atZone(zone)
        else WidgetFutureTimePolicy.nextMinute(now, zone)
    }
    var date by remember { mutableStateOf(initial.toLocalDate()) }
    var month by remember { mutableStateOf(YearMonth.from(date)) }
    var hour by remember { mutableIntStateOf(initial.hour) }
    var minute by remember { mutableIntStateOf(initial.minute) }
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000L); now = Instant.now() } }
    val today = now.atZone(zone).toLocalDate()
    val validity = remember(date, now.epochSecond / 60, zone) {
        List(24) { h -> (0..59).filter { m -> WidgetFutureTimePolicy.futureMinute(date, h, m, now, zone) != null } }
    }
    val chosen = WidgetFutureTimePolicy.futureMinute(date, hour, minute, now, zone)
    fun selectDate(next: LocalDate) {
        date = next
        month = YearMonth.from(next)
        if (WidgetFutureTimePolicy.futureMinute(next, hour, minute, Instant.now(), zone) == null) {
            val earliest = WidgetFutureTimePolicy.nextMinute(Instant.now(), zone)
            if (next == earliest.toLocalDate()) { hour = earliest.hour; minute = earliest.minute }
            else { hour = 9; minute = 0 }
        }
    }
    OpalPortalDialog(modalKey, onDismissRequest = onDismiss) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor.copy(alpha = .18f)).pointerInput(Unit) { detectTapGestures { onDismiss() } })
            OpalGlassCard(
                modifier = Modifier.padding(12.dp).widthIn(max = 420.dp).fillMaxWidth()
                    .heightIn(max = (maxHeight - 24.dp).coerceAtLeast(1.dp)).pointerInput(Unit) { detectTapGestures {} },
                cornerRadius = 20.dp, fillColor = OpalPalette.GlassPopover.copy(alpha = 1f), contentPadding = PaddingValues(14.dp),
            ) {
                OpalText(packText("ui.widget_future_date_time_picker.choose_date_and_time.fb90f202", "Choose date and time", "选择日期和时间", isZh), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                OpalText(packText("ui.widget_future_date_time_picker.only_future_times_are_available.03ca6ae3", "Only future times are available", "只能选择未来时间", isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                Column(Modifier.weight(1f, fill = false).desktopVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        OpalButton(label = "‹", compact = true, filled = false, enabled = month > YearMonth.from(today), onClick = { month = month.minusMonths(1) })
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            OpalText(month.format(DateTimeFormatter.ofPattern(if (isZh) "yyyy年M月" else "MMM yyyy", if (isZh) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH)), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                        OpalButton(label = "›", compact = true, filled = false, onClick = { month = month.plusMonths(1) })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        (listOf(packText("ui.widget_future_date_time_picker.m.69373aca", "M", "一", isZh), packText("ui.widget_future_date_time_picker.t.1a0e689d", "T", "二", isZh), packText("ui.widget_future_date_time_picker.w.e04b58e2", "W", "三", isZh), packText("ui.widget_future_date_time_picker.t.1a0e689d", "T", "四", isZh), packText("ui.widget_future_date_time_picker.f.53428cd9", "F", "五", isZh), packText("ui.widget_future_date_time_picker.s.022c6928", "S", "六", isZh), packText("ui.widget_future_date_time_picker.s.022c6928", "S", "日", isZh))).forEach { d ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { OpalText(d, color = OpalPalette.TextSecondary, fontSize = 10.sp) }
                        }
                    }
                    val offset = month.atDay(1).dayOfWeek.value - 1
                    val count = ((offset + month.lengthOfMonth() + 6) / 7) * 7
                    for (r in 0 until count / 7) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            for (c in 0..6) {
                                val day = r * 7 + c - offset + 1
                                if (day !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f))
                                else {
                                    val d = month.atDay(day)
                                    val enabled = d >= today && (d != today || WidgetFutureTimePolicy.nextMinute(now, zone).toLocalDate() == today)
                                    Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(7.dp))
                                        .background(if (d == date && enabled) OpalPalette.AccentBlue else OpalPalette.ChipFill)
                                        .semantics { selected = d == date && enabled }
                                        .clickable(enabled = enabled) { selectDate(d) }, contentAlignment = Alignment.Center) {
                                        OpalText(day.toString(), fontSize = 12.sp, color = if (!enabled) OpalPalette.TextMuted.copy(alpha = .45f) else if (d == date) androidx.compose.ui.graphics.Color.White else OpalPalette.TextPrimary)
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OpalButton(label = packText("ui.widget_future_date_time_picker.today.4de521ab", "Today", "今天", isZh), compact = true, filled = false,
                            enabled = WidgetFutureTimePolicy.nextMinute(now, zone).toLocalDate() == today, onClick = { selectDate(today) }, modifier = Modifier.weight(1f))
                        OpalButton(label = packText("ui.widget_future_date_time_picker.tomorrow.fea4f53d", "Tomorrow", "明天", isZh), compact = true, filled = false, onClick = { selectDate(today.plusDays(1)) }, modifier = Modifier.weight(1f))
                    }
                    OpalText(packText("ui.widget_future_date_time_picker.hour.aab7a184", "Hour", "小时", isZh) + " · " + "%02d".format(hour), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    val hoursState = rememberLazyListState(initialFirstVisibleItemIndex = hour)
                    LaunchedEffect(date, hour) { if (hoursState.layoutInfo.visibleItemsInfo.none { it.index == hour }) hoursState.scrollToItem(hour) }
                    LazyRow(state = hoursState, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(24) { h -> OpalButton(label = "%02d".format(h), compact = true, filled = hour == h, enabled = validity[h].isNotEmpty(), onClick = {
                            hour = h
                            if (minute !in validity[h]) minute = validity[h].first()
                        }) }
                    }
                    OpalText(packText("ui.widget_future_date_time_picker.minute.449eef2d", "Minute", "分钟", isZh) + " · " + "%02d".format(minute), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    val minutesState = rememberLazyListState(initialFirstVisibleItemIndex = minute)
                    LaunchedEffect(date, hour, minute) { if (minutesState.layoutInfo.visibleItemsInfo.none { it.index == minute }) minutesState.scrollToItem(minute) }
                    LazyRow(state = minutesState, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(60) { m -> OpalButton(label = "%02d".format(m), compact = true, filled = minute == m, enabled = m in validity[hour], onClick = { minute = m }) }
                    }
                }
                OpalText(chosen?.let { formatWidgetDeadline(it.toEpochMilli(), isZh) } ?: packText("ui.widget_future_date_time_picker.select_a_future_time.a4efb2b0", "Select a future time", "请选择未来时间", isZh), fontSize = 12.sp, color = if (chosen != null) OpalPalette.AccentBlue else OpalPalette.AccentDanger)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpalButton(label = tr("取消", "Cancel"), compact = true, filled = false, onClick = onDismiss, modifier = Modifier.weight(1f))
                    OpalButton(label = tr("确定", "Confirm"), compact = true, enabled = chosen != null, onClick = {
                        WidgetFutureTimePolicy.futureMinute(date, hour, minute, Instant.now(), zone)?.let { onConfirm(it.toEpochMilli()); onDismiss() }
                    }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
