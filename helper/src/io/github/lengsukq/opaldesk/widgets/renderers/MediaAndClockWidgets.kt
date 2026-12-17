package io.github.lengsukq.opaldesk.widgets.renderers

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.LocalOpalColors
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.widgets.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun MediaPlayerWidgetContent(
    instance: DesktopWidgetInstance,
    sizeClass: WidgetSizeClass,
    media: WidgetMediaSnapshot,
    callbacks: DesktopWidgetCallbacks,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val needsAccess = !media.hasSession && media.needsNotificationAccess
    val accent = when {
        needsAccess -> colors.accentAmber
        media.isPlaying -> colors.accentBlue
        else -> colors.accentCyan
    }
    val trackTitle = media.title.ifBlank {
        when {
            needsAccess -> packText("ui.media_and_clock_widgets.notification_access_needed.b996de1d", "Notification Access Needed", "需要通知使用权", isZh)
            else -> packText("ui.media_and_clock_widgets.nothing_playing.750c26fb", "Nothing Playing", "暂无媒体播放", isZh)
        }
    }
    val trackArtist = when {
        media.artist.isNotBlank() -> media.artist
        media.hasSession -> packText("ui.media_and_clock_widgets.unknown_artist.494e2b15", "Unknown Artist", "未知艺术家", isZh)
        needsAccess -> if (isZh) "授权后即可同步播放状态与封面" else "Grant access to sync tracks & artwork"
        else -> packText("ui.media_and_clock_widgets.play_audio_on_phone_to.2c8bfc12", "Play audio on phone to control", "打开音乐应用即可同步控制", isZh)
    }
    val appLabel = media.appName.ifBlank {
        when {
            needsAccess -> if (isZh) "未授权" else "Permission"
            else -> packText("ui.media_and_clock_widgets.now_playing.7150d250", "Now Playing", "媒体中心", isZh)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        WidgetAmbientGlow(
            accent = accent,
            centerFractionX = 0.18f,
            centerFractionY = 0.22f,
            radiusFraction = 0.80f,
        )
        when (sizeClass) {
            WidgetSizeClass.COMPACT -> {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MediaArtworkCover(
                        bitmap = media.artworkBitmap,
                        accent = accent,
                        isPlaying = media.isPlaying,
                        size = 50.dp,
                        cornerRadius = 14.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        OpalText(
                            text = trackTitle,
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        OpalText(
                            text = trackArtist,
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                    if (needsAccess) {
                        WidgetGlassActionButton(
                            onClick = callbacks.onOpenNotificationAccess,
                            label = if (isZh) "去授权" else "Grant",
                            accent = accent,
                            filled = true,
                            circular = false,
                            size = 30.dp,
                        )
                    } else {
                        MediaTransportRow(
                            isPlaying = media.isPlaying,
                            accent = accent,
                            buttonSize = 28.dp,
                            primarySize = 34.dp,
                            callbacks = callbacks,
                            isZh = isZh,
                        )
                    }
                }
            }

            WidgetSizeClass.MEDIUM -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MediaArtworkCover(
                            bitmap = media.artworkBitmap,
                            accent = accent,
                            isPlaying = media.isPlaying,
                            size = 64.dp,
                            cornerRadius = 16.dp,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WidgetGlassBadge(
                                text = appLabel,
                                accent = if (media.hasSession) accent else null,
                                dotColor = if (media.isPlaying) colors.accentEmerald else null,
                            )
                            OpalText(
                                text = trackTitle,
                                color = colors.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            OpalText(
                                text = trackArtist,
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        MediaRhythmVisualizer(
                            isPlaying = media.isPlaying && instance.options().optBoolean("mediaMotion",true),
                            accent = accent,
                            barCount = 12,
                            modifier = Modifier
                                .weight(1f)
                                .height(18.dp)
                                .padding(end = 12.dp),
                        )
                        if (needsAccess) {
                            WidgetGlassActionButton(
                                onClick = callbacks.onOpenNotificationAccess,
                                label = packText("ui.media_and_clock_widgets.grant_access.a3bcd4f3", "Grant Access", "开启通知使用权", isZh),
                                accent = accent,
                                filled = true,
                                circular = false,
                                size = 32.dp,
                            )
                        } else {
                            MediaTransportRow(
                                isPlaying = media.isPlaying,
                                accent = accent,
                                buttonSize = 32.dp,
                                primarySize = 38.dp,
                                callbacks = callbacks,
                                isZh = isZh,
                            )
                        }
                    }
                }
            }

            WidgetSizeClass.EXPANDED -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        MediaArtworkCover(
                            bitmap = media.artworkBitmap,
                            accent = accent,
                            isPlaying = media.isPlaying,
                            size = 82.dp,
                            cornerRadius = 16.dp,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            WidgetGlassBadge(
                                text = appLabel,
                                accent = if (media.hasSession) accent else null,
                                dotColor = if (media.isPlaying) colors.accentEmerald else null,
                            )
                            OpalText(
                                text = trackTitle,
                                color = colors.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                            )
                            OpalText(
                                text = trackArtist,
                                color = colors.textSecondary,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    MediaRhythmVisualizer(
                        isPlaying = media.isPlaying && instance.options().optBoolean("mediaMotion",true),
                        accent = accent,
                        barCount = 24,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        WidgetGlassActionButton(
                            onClick = callbacks.onToggleMute,
                            label = packText("ui.media_and_clock_widgets.mute.d11db36a", "Mute", "静音", isZh),
                            circular = false,
                            size = 34.dp,
                            icon = { tint -> WidgetGlyphIcon(WidgetGlyph.VOLUME_MUTE, tint, 14.dp) },
                        )
                        if (needsAccess) {
                            WidgetGlassActionButton(
                                onClick = callbacks.onOpenNotificationAccess,
                                label = packText("ui.media_and_clock_widgets.grant_access.a3bcd4f3", "Grant Access", "开启通知使用权", isZh),
                                accent = accent,
                                filled = true,
                                circular = false,
                                size = 34.dp,
                            )
                        } else {
                            MediaTransportRow(
                                isPlaying = media.isPlaying,
                                accent = accent,
                                buttonSize = 36.dp,
                                primarySize = 44.dp,
                                callbacks = callbacks,
                                isZh = isZh,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaArtworkCover(
    bitmap: android.graphics.Bitmap?,
    accent: Color,
    isPlaying: Boolean,
    size: Dp,
    cornerRadius: Dp,
) {
    val colors = LocalOpalColors.current
    val shape = RoundedCornerShape(cornerRadius)
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = if (colors.isDark) 0.42f else 0.30f),
                        colors.accentCyan.copy(alpha = if (colors.isDark) 0.26f else 0.22f),
                        if (colors.isDark) Color(0xFF1A2030) else Color(0xFFDDE8FA),
                    ),
                ),
            )
            .border(
                width = 0.9.dp,
                brush = Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = if (colors.isDark) 0.44f else 0.90f),
                        accent.copy(alpha = 0.24f),
                    ),
                ),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // Glass vinyl disc rings + luminous note
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(this.size.width / 2f, this.size.height / 2f)
                val maxR = this.size.minDimension * 0.42f
                drawCircle(
                    color = Color.White.copy(alpha = if (colors.isDark) 0.10f else 0.35f),
                    radius = maxR,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawCircle(
                    color = Color.White.copy(alpha = if (colors.isDark) 0.08f else 0.28f),
                    radius = maxR * 0.68f,
                    center = center,
                    style = Stroke(width = 0.85.dp.toPx()),
                )
            }
            WidgetGlyphIcon(
                glyph = WidgetGlyph.MUSIC_NOTE,
                tint = if (colors.isDark) Color.White.copy(alpha = 0.92f) else accent,
                size = size * 0.36f,
            )
        }
        if (isPlaying) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(colors.accentEmerald)
                    .border(1.dp, Color.White.copy(alpha = 0.8f), CircleShape),
            )
        }
    }
}

@Composable
private fun MediaTransportRow(
    isPlaying: Boolean,
    accent: Color,
    buttonSize: Dp,
    primarySize: Dp,
    callbacks: DesktopWidgetCallbacks,
    isZh: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WidgetGlassActionButton(
            onClick = callbacks.onMediaPrev,
            circular = true,
            size = buttonSize,
            contentDescription = packText("ui.media_and_clock_widgets.previous.425df114", "Previous", "上一首", isZh),
            icon = { tint -> WidgetGlyphIcon(WidgetGlyph.PREV, tint, buttonSize * 0.44f) },
        )
        WidgetGlassActionButton(
            onClick = callbacks.onMediaPlayPause,
            accent = accent,
            filled = true,
            circular = true,
            size = primarySize,
            contentDescription = if (isPlaying) {
                packText("ui.media_and_clock_widgets.pause.80728333", "Pause", "暂停", isZh)
            } else {
                packText("ui.media_and_clock_widgets.play.823fa4a5", "Play", "播放", isZh)
            },
            icon = { tint ->
                WidgetGlyphIcon(
                    glyph = if (isPlaying) WidgetGlyph.PAUSE else WidgetGlyph.PLAY,
                    tint = tint,
                    size = primarySize * 0.44f,
                )
            },
        )
        WidgetGlassActionButton(
            onClick = callbacks.onMediaNext,
            circular = true,
            size = buttonSize,
            contentDescription = packText("ui.media_and_clock_widgets.next.a87536b0", "Next", "下一首", isZh),
            icon = { tint -> WidgetGlyphIcon(WidgetGlyph.NEXT, tint, buttonSize * 0.44f) },
        )
    }
}

@Composable
private fun MediaRhythmVisualizer(
    isPlaying: Boolean,
    accent: Color,
    barCount: Int,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val phase = if (isPlaying) {
        val transition = rememberInfiniteTransition(label = "media_rhythm")
        val animPhase by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "rhythm_phase",
        )
        animPhase
    } else {
        0f
    }

    Canvas(modifier = modifier) {
        val count = barCount.coerceAtLeast(4)
        val gap = 3.dp.toPx()
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2.dp.toPx())
        val radius = CornerRadius(barW / 2f, barW / 2f)
        for (i in 0 until count) {
            val norm = i.toFloat() / count.toFloat()
            val wave = if (isPlaying) {
                val s1 = sin(phase + i * 0.65f)
                val s2 = sin(phase * 1.4f - i * 0.35f)
                (0.32f + 0.64f * ((s1 * 0.6f + s2 * 0.4f + 1f) * 0.5f)).coerceIn(0.18f, 1f)
            } else {
                0.22f + 0.14f * ((sin(i * 0.8f) + 1f) * 0.5f)
            }
            val barH = size.height * wave
            val top = (size.height - barH) * 0.5f
            val barColor = if (isPlaying) {
                accent.copy(alpha = 0.42f + 0.48f * (1f - kotlin.math.abs(norm - 0.5f) * 1.4f).coerceIn(0f, 1f))
            } else {
                colors.textMuted.copy(alpha = 0.28f)
            }
            drawRoundRect(
                color = barColor,
                topLeft = Offset(i * (barW + gap), top),
                size = Size(barW, barH),
                cornerRadius = radius,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Clock & Pomodoro Focus Timer Widget
// ---------------------------------------------------------------------------

private const val POMODORO_FOCUS_SECONDS = 25 * 60
private const val POMODORO_BREAK_SECONDS = 5 * 60

@Composable
fun ClockTimerWidgetContent(
    instance: DesktopWidgetInstance,
    sizeClass: WidgetSizeClass,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val timerConfig = remember(instance.configJson) { instance.options() }
    val focusSeconds = timerConfig.optInt("focusMinutes",25).coerceIn(1,120)*60
    val breakSeconds = timerConfig.optInt("breakMinutes",5).coerceIn(1,60)*60
    var isTimerMode by rememberSaveable(instance.id) { mutableStateOf(false) }
    var isAnalogDial by rememberSaveable(instance.id) { mutableStateOf(false) }
    var isBreakPhase by rememberSaveable(instance.id) { mutableStateOf(false) }
    var remainingSeconds by rememberSaveable(instance.id) { mutableIntStateOf(focusSeconds) }
    var isTimerRunning by rememberSaveable(instance.id) { mutableStateOf(false) }
    var timerDeadlineMs by rememberSaveable(instance.id) { mutableLongStateOf(0L) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var quote by remember(instance.id, isZh) {
        mutableStateOf(HitokotoRepository.loadInitial(ctx, isZh))
    }
    var isRefreshingQuote by remember { mutableStateOf(false) }

    LaunchedEffect(instance.id, isZh) {
        if (isRefreshingQuote) return@LaunchedEffect
        isRefreshingQuote = true
        quote = HitokotoRepository.fetchFresh(ctx, isZh)
        isRefreshingQuote = false
    }

    LaunchedEffect(isTimerMode) {
        if (isTimerMode) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LaunchedEffect(isTimerRunning, timerDeadlineMs) {
        if (!isTimerRunning) return@LaunchedEffect
        while (isTimerRunning) {
            remainingSeconds = ((timerDeadlineMs - android.os.SystemClock.elapsedRealtime() + 999L) / 1000L)
                .coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
            if (remainingSeconds == 0) {
                isTimerRunning = false
                timerDeadlineMs = 0L
                break
            }
            delay(250L)
        }
    }

    val accent = when {
        !isTimerMode -> if (isAnalogDial) colors.accentCyan else colors.accentBlue
        isBreakPhase -> colors.accentEmerald
        else -> colors.accentAmber
    }

    val locale = if (isZh) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
    val hoursText = remember(nowMs / 1000L) {
        SimpleDateFormat("HH", Locale.US).format(Date(nowMs))
    }
    val minutesText = remember(nowMs / 1000L) {
        SimpleDateFormat("mm", Locale.US).format(Date(nowMs))
    }
    val secondsText = remember(nowMs / 1000L) {
        SimpleDateFormat("ss", Locale.US).format(Date(nowMs))
    }
    val amPmText = remember(nowMs / 60_000L) {
        SimpleDateFormat("a", Locale.US).format(Date(nowMs))
    }
    val dateText = remember(nowMs, isZh) {
        val pattern = packText("ui.media_and_clock_widgets.eee_mmm_d.50897840", "EEE, MMM d", "M月d日 · EEEE", isZh)
        SimpleDateFormat(pattern, locale).format(Date(nowMs))
    }
    val timerTotal = if (isBreakPhase) breakSeconds else focusSeconds
    var previousFocus by rememberSaveable(instance.id) { mutableIntStateOf(focusSeconds) }
    var previousBreak by rememberSaveable(instance.id) { mutableIntStateOf(breakSeconds) }
    LaunchedEffect(focusSeconds, breakSeconds) {
        if (previousFocus != focusSeconds || previousBreak != breakSeconds) {
            if (!isTimerRunning) remainingSeconds = timerTotal
            previousFocus = focusSeconds; previousBreak = breakSeconds
        }
    }
    val timerProgress = ((timerTotal - remainingSeconds).toFloat() / timerTotal.toFloat()).coerceIn(0f, 1f)
    val timerText = remember(remainingSeconds) {
        val mins = remainingSeconds / 60
        val secs = remainingSeconds % 60
        "%02d:%02d".format(Locale.US, mins, secs)
    }
    val refreshQuoteAction: () -> Unit = {
        if (!isRefreshingQuote) {
            scope.launch {
                isRefreshingQuote = true
                quote = HitokotoRepository.fetchFresh(ctx, isZh)
                isRefreshingQuote = false
            }
        }
    }
    val faceKey = when {
        isTimerMode -> 2
        isAnalogDial -> 1
        else -> 0
    }

    Box(modifier = modifier.fillMaxSize()) {
        WidgetAmbientGlow(
            accent = accent,
            centerFractionX = 0.84f,
            centerFractionY = 0.18f,
            radiusFraction = 0.78f,
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(if (sizeClass == WidgetSizeClass.COMPACT) 6.dp else 10.dp),
        ) {
            // Top mode pill row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                WidgetGlassBadge(
                    text = when {
                        !isTimerMode && isAnalogDial -> packText("ui.media_and_clock_widgets.analog.b482c6b4", "Analog", "模拟表盘", isZh)
                        !isTimerMode -> packText("ui.media_and_clock_widgets.clock.917726d8", "Clock", "时钟 · 一言", isZh)
                        isBreakPhase -> if (isZh) "休息 ${breakSeconds / 60}m" else "Break ${breakSeconds / 60}m"
                        else -> if (isZh) "专注 ${focusSeconds / 60}m" else "Focus ${focusSeconds / 60}m"
                    },
                    accent = accent,
                    leadingIcon = { tint ->
                        WidgetGlyphIcon(
                            glyph = if (isTimerMode) WidgetGlyph.TIMER else WidgetGlyph.CLOCK,
                            tint = tint,
                            size = 11.dp,
                        )
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!isTimerMode) {
                        WidgetGlassActionButton(
                            onClick = { isAnalogDial = !isAnalogDial },
                            label = if (isAnalogDial) {
                                packText("ui.media_and_clock_widgets.digital.abbd8406", "Digital", "数字", isZh)
                            } else {
                                packText("ui.media_and_clock_widgets.analog.b482c6b4", "Analog", "模拟", isZh)
                            },
                            accent = accent,
                            circular = false,
                            size = 26.dp,
                        )
                    }
                    WidgetGlassActionButton(
                        onClick = { isTimerMode = !isTimerMode },
                        label = if (isTimerMode) {
                            packText("ui.media_and_clock_widgets.clock.917726d8", "Clock", "时钟", isZh)
                        } else {
                            packText("ui.media_and_clock_widgets.focus.26d132ed", "Focus", "番茄钟", isZh)
                        },
                        accent = accent,
                        active = isTimerMode,
                        circular = false,
                        size = 26.dp,
                    )
                }
            }

            // Main visual face: Digital+Hitokoto / Liquid Analog Dial / Pomodoro Glowing Ring
            Crossfade(
                targetState = faceKey,
                label = "clock_face_mode",
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { mode ->
                when (mode) {
                    0 -> LiquidDigitalClockFace(
                        hours = hoursText,
                        minutes = minutesText,
                        seconds = secondsText,
                        amPm = amPmText,
                        dateText = dateText,
                        quote = quote,
                        accent = accent,
                        sizeClass = sizeClass,
                        isZh = isZh,
                        onSwitchDial = { isAnalogDial = true },
                        onRefreshQuote = refreshQuoteAction,
                    )
                    1 -> LiquidAnalogClockFace(
                        nowMs = nowMs,
                        digitalSummary = "$hoursText:$minutesText:$secondsText",
                        dateText = dateText,
                        quote = quote,
                        pomodoroSummary = if (isTimerRunning) {
                            packText("ui.media_and_clock_widgets.focus_arg1.a7478fa9", "Focus {arg1}", "专注中 {arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(timerText)))
                        } else {
                            packText("ui.media_and_clock_widgets.focus_arg1.a7478fa9", "Focus {arg1}", "番茄专注 {arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(timerText)))
                        },
                        accent = accent,
                        sizeClass = sizeClass,
                        onSwitchDial = { isAnalogDial = false },
                        onOpenPomodoro = { isTimerMode = true },
                        onRefreshQuote = refreshQuoteAction,
                    )
                    else -> PomodoroRingTimerFace(
                        timerText = timerText,
                        progress = timerProgress,
                        isRunning = isTimerRunning,
                        isBreakPhase = isBreakPhase,
                        accent = accent,
                        sizeClass = sizeClass,
                        isZh = isZh,
                        onToggleRun = {
                            if (remainingSeconds == 0) {
                                remainingSeconds = timerTotal
                            }
                            if (!isTimerRunning) {
                                timerDeadlineMs = android.os.SystemClock.elapsedRealtime() + remainingSeconds * 1000L
                                isTimerRunning = true
                            } else {
                                isTimerRunning = false
                                timerDeadlineMs = 0L
                            }
                        },
                        onReset = {
                            isTimerRunning = false
                            timerDeadlineMs = 0L
                            remainingSeconds = timerTotal
                        },
                        onTogglePhase = {
                            isBreakPhase = !isBreakPhase
                            isTimerRunning = false
                            timerDeadlineMs = 0L
                            remainingSeconds = if (isBreakPhase) breakSeconds else focusSeconds
                        },
                    )
                }
            }
        }
    }
}
