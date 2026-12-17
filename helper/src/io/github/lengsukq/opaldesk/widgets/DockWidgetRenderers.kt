package io.github.lengsukq.opaldesk.widgets

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.notifications.OpalMediaSessionMonitor
import io.github.lengsukq.opaldesk.ui.LocalOpalColors
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.widgets.data.WeatherSnapshot
import io.github.lengsukq.opaldesk.widgets.data.WidgetWeatherRepository
import java.util.Locale

/**
 * Renders the Dock-dedicated Smart Stack inside [DexMacTaskbar]: always occupies a single
 * 2-icon slot (2x1 horizontal / 1x2 vertical) and lets users swipe (or scroll) smoothly
 * between all stacked Dock widgets.
 */
@Composable
internal fun DockWidgetsStripHost(
    activeWidgets: List<DockStackPage>,
    vertical: Boolean,
    tileSizeDp: Float,
    spacingDp: Float,
    onOpenControlCenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (activeWidgets.isEmpty()) return
    val ctx = LocalContext.current
    val isZh = remember(ctx) {
        val lang = runCatching {
            ctx.resources.configuration.locales.takeIf { !it.isEmpty }?.get(0)?.language
        }.getOrNull() ?: Locale.getDefault().language
        lang.equals("zh", ignoreCase = true)
    }
    val widgetOptions by remember(ctx) { DockWidgetOptionsStore.observe(ctx) }.collectAsState()

    var activeIndex by remember(activeWidgets) { mutableIntStateOf(0) }
    var slideDir by remember { mutableIntStateOf(1) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val safeIndex = activeIndex.coerceIn(0, activeWidgets.lastIndex)
    val currentWidget = activeWidgets[safeIndex]
    val canSwipe = activeWidgets.size > 1

    fun stepPage(delta: Int) {
        if (!canSwipe) return
        slideDir = if (delta >= 0) 1 else -1
        val count = activeWidgets.size
        activeIndex = ((safeIndex + delta) % count + count) % count
    }

    val slotW = if (vertical) tileSizeDp.dp else (tileSizeDp * 2.75f + 12f).coerceIn(124f, 156f).dp
    val slotH = if (vertical) (tileSizeDp * 2.35f + 10f).coerceIn(102f, 136f).dp else tileSizeDp.dp

    Box(
        modifier = modifier
            .size(width = slotW, height = slotH)
            .pointerInput(canSwipe, vertical, activeWidgets, currentWidget) {
                val swipeThresholdPx = 14.dp.toPx()
                val tapSlopPx = 8.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var lastPos = down.position
                    var dragged = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val change = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            val axisDelta = if (vertical) totalDy else totalDx
                            dragOffsetPx = 0f
                            if (canSwipe && kotlin.math.abs(axisDelta) >= swipeThresholdPx) {
                                stepPage(if (axisDelta < 0f) 1 else -1)
                                change.consume()
                            } else if (!dragged &&
                                kotlin.math.abs(totalDx) < tapSlopPx &&
                                kotlin.math.abs(totalDy) < tapSlopPx &&
                                !currentWidget.hasOwnTapActions
                            ) {
                                onOpenControlCenter()
                            }
                            break
                        }
                        val dx = change.position.x - lastPos.x
                        val dy = change.position.y - lastPos.y
                        lastPos = change.position
                        totalDx += dx
                        totalDy += dy
                        val axisDelta = if (vertical) totalDy else totalDx
                        if (canSwipe && kotlin.math.abs(axisDelta) > 4f) {
                            dragged = true
                            dragOffsetPx = (axisDelta * 0.35f).coerceIn(-24f, 24f)
                            change.consume()
                        }
                    }
                }
            }
            .pointerInput(canSwipe, activeWidgets) {
                if (!canSwipe) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.type == PointerEventType.Scroll) {
                            val scroll = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                            val delta = if (kotlin.math.abs(scroll.x) > kotlin.math.abs(scroll.y)) scroll.x else scroll.y
                            if (delta > 0.1f) stepPage(1)
                            else if (delta < -0.1f) stepPage(-1)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = currentWidget,
            transitionSpec = {
                val enter = if (vertical) {
                    slideInVertically(tween(220, easing = FastOutSlowInEasing)) { slideDir * (it / 2) } + fadeIn(tween(180))
                } else {
                    slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { slideDir * (it / 2) } + fadeIn(tween(180))
                }
                val exit = if (vertical) {
                    slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -slideDir * (it / 2) } + fadeOut(tween(150))
                } else {
                    slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -slideDir * (it / 2) } + fadeOut(tween(150))
                }
                enter togetherWith exit
            },
            label = "dock_widget_stack_switch",
            modifier = Modifier.graphicsLayer {
                if (vertical) translationY = dragOffsetPx
                else translationX = dragOffsetPx
            },
        ) { page ->
            val widgetType = page.builtin
            if (widgetType == null) {
                val widget = page.component
                if (widget == null) MissingCommunityWidget(isZh)
                else CommunityWidgetBody(widget, isZh, dock = true)
                return@AnimatedContent
            }
            // Subscribe only for a visible page (including a page animating out), not the whole stack.
            val telemetry = when (widgetType) {
                DockWidgetType.PERF_POWER -> rememberWidgetReading(WidgetFeed.PERFORMANCE).dock
                DockWidgetType.TIME_STATUS_COMBO -> rememberWidgetReading(WidgetFeed.STATUS).dock
                DockWidgetType.BATTERY_CHARGE -> rememberWidgetReading(WidgetFeed.BATTERY).dock
                DockWidgetType.TIME_WEATHER -> rememberWidgetReading(WidgetFeed.CLOCK).dock
                DockWidgetType.NET_FPS -> rememberWidgetReading(WidgetFeed.NETWORK).dock
                DockWidgetType.MINI_MEDIA, DockWidgetType.TALLY -> DockTelemetrySnapshot()
            }
            val mediaSnap = if (widgetType == DockWidgetType.MINI_MEDIA) {
                OpalMediaSessionMonitor.snapshotFlow.collectAsState().value
            } else null
            val weatherSnap = if (widgetType == DockWidgetType.TIME_WEATHER) {
                val snapshot by remember(ctx) { WidgetWeatherRepository.observe(ctx) }.collectAsState()
                androidx.compose.runtime.LaunchedEffect(ctx) {
                    while (true) {
                        kotlinx.coroutines.delay(30L * 60_000L)
                        WidgetWeatherRepository.refresh(ctx)
                    }
                }
                snapshot
            } else remember(isZh) { WidgetWeatherRepository.emptySnapshot(isZh) }
            DockWidgetCapsule(
                type = widgetType,
                vertical = vertical,
                width = slotW,
                height = slotH,
                telemetry = telemetry,
                weather = weatherSnap,
                mediaTitle = mediaSnap?.title.orEmpty(),
                mediaPlaying = mediaSnap?.playing == true,
                mediaArtworkBase64 = mediaSnap?.artworkBase64.orEmpty(),
                isZh = isZh,
                interactive = true,
                reserveDotsInset = canSwipe,
                optionIndex = widgetOptions[widgetType.id] ?: 0,
                onPreviousTrack = { OpalMediaSessionMonitor.handleRemoteAction("previous", 0L) },
                onOpenControlCenter = onOpenControlCenter,
                onPlayPause = { OpalMediaSessionMonitor.handleRemoteAction("toggle", 0L) },
                onNextTrack = { OpalMediaSessionMonitor.handleRemoteAction("next", 0L) },
            )
        }

        if (canSwipe) {
            if (vertical) {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    activeWidgets.forEachIndexed { idx, _ ->
                        val selected = idx == safeIndex
                        Box(
                            modifier = Modifier
                                .size(width = 2.2.dp, height = if (selected) 7.dp else 2.5.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) Color(currentWidget.accentColorHex)
                                    else OpalPalette.TextPrimary.copy(alpha = 0.28f),
                                ),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    activeWidgets.forEachIndexed { idx, _ ->
                        val selected = idx == safeIndex
                        Box(
                            modifier = Modifier
                                .size(width = if (selected) 8.dp else 2.5.dp, height = 2.2.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) Color(currentWidget.accentColorHex)
                                    else OpalPalette.TextPrimary.copy(alpha = 0.28f),
                                ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Live miniature Dock backdrop preview used inside the Widget Store "Dock 专属" tab.
 */
@Composable
fun DockWidgetStorePreview(
    type: DockWidgetType,
    isZh: Boolean,
    modifier: Modifier = Modifier,
    optionIndex: Int = 0,
) {
    val colors = LocalOpalColors.current
    val sampleTelemetry = remember { DockTelemetrySnapshot.previewSample() }
    val sampleWeather = remember(isZh) {
        WeatherSnapshot(
            cityName = packText("ui.dock_widget_renderers.shanghai.fe7a0be5", "Shanghai", "上海", isZh),
            temperatureC = 23,
            apparentTempC = 22,
            highC = 26,
            lowC = 17,
            humidityPercent = 54,
            windKmh = 12,
            weatherCode = 1,
            isDay = true,
            hourly = emptyList(),
            daily = emptyList(),
        )
    }
    val dockPillBg = if (colors.isDark) Color(0x66121A2B) else Color(0x88EDF3FC)
    val dockRim = if (colors.isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.72f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(type.accentColorHex).copy(alpha = if (colors.isDark) 0.14f else 0.10f),
                        dockPillBg,
                    ),
                ),
            )
            .border(0.8.dp, dockRim, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(if (colors.isDark) Color(0xAA0F1625) else Color(0xCCF8FAFF))
                .border(0.8.dp, dockRim, RoundedCornerShape(16.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            // Subtle decorative mock Dock icon on the left to show 2-slot proportion
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OpalPalette.ChipFill)
                    .border(0.6.dp, dockRim, RoundedCornerShape(10.dp)),
            )
            DockWidgetCapsule(
                type = type,
                vertical = false,
                width = 136.dp,
                height = 44.dp,
                telemetry = sampleTelemetry,
                weather = sampleWeather,
                mediaTitle = packText("ui.dock_widget_renderers.midnight_city.cba6c65a", "Midnight City", "晴天 · 周杰伦", isZh),
                mediaPlaying = true,
                mediaArtworkBase64 = "",
                isZh = isZh,
                interactive = false,
                optionIndex = optionIndex,
                onOpenControlCenter = {},
                onPlayPause = {},
                onNextTrack = {},
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OpalPalette.ChipFill)
                    .border(0.6.dp, dockRim, RoundedCornerShape(10.dp)),
            )
        }
    }
}

@Composable
private fun DockWidgetCapsule(
    type: DockWidgetType,
    vertical: Boolean,
    width: Dp,
    height: Dp,
    telemetry: DockTelemetrySnapshot,
    weather: WeatherSnapshot,
    mediaTitle: String,
    mediaPlaying: Boolean,
    mediaArtworkBase64: String,
    isZh: Boolean,
    interactive: Boolean = true,
    reserveDotsInset: Boolean = false,
    optionIndex: Int = 0,
    onPreviousTrack: () -> Unit = {},
    onOpenControlCenter: () -> Unit,
    onPlayPause: () -> Unit,
    onNextTrack: () -> Unit,
) {
    val colors = LocalOpalColors.current
    val accent = Color(type.accentColorHex)
    val shape = RoundedCornerShape((minOf(width.value, height.value) * 0.25f).coerceIn(8f, 14f).dp)
    val fillBrush = Brush.verticalGradient(
        listOf(
            if (colors.isDark) Color(0x4228354E) else Color(0xB8FFFFFF),
            if (colors.isDark) Color(0x36131B2B) else Color(0x8CEAF2FF),
        ),
    )
    val rimBrush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (colors.isDark) 0.28f else 0.78f),
            accent.copy(alpha = if (colors.isDark) 0.24f else 0.22f),
        ),
    )

    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(shape)
            .background(fillBrush)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                        Color.Transparent,
                    ),
                    center = Offset(0f, 0f),
                    radius = 160f,
                ),
            )
            .border(0.75.dp, rimBrush, shape)
            .padding(
                start = if (vertical) 4.dp else 8.dp,
                end = if (vertical) (if (reserveDotsInset) 7.dp else 4.dp) else 8.dp,
                top = if (vertical) 6.dp else 4.dp,
                bottom = if (vertical) 6.dp else (if (reserveDotsInset) 7.dp else 4.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val compactScale = if (vertical) {
            val usableWidth = (width.value - if (reserveDotsInset) 11f else 8f).coerceAtLeast(12f)
            minOf(usableWidth / 40f, (height.value - 12f) / 98f).coerceIn(0.42f, 1.12f)
        } else minOf(width.value / 132f, height.value / 46f).coerceIn(0.75f, 1.12f)
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                density = density.density * compactScale, fontScale = density.fontScale,
            ),
        ) {
        when (type) {
            DockWidgetType.PERF_POWER -> PerfPowerCapsuleBody(if (optionIndex == 1) telemetry.copy(gpuPercent = null) else telemetry, vertical, accent)
            DockWidgetType.TIME_STATUS_COMBO -> TimeStatusCapsuleBody(telemetry, vertical, accent, showTemperature = optionIndex == 1)
            DockWidgetType.BATTERY_CHARGE -> BatteryChargeCapsuleBody(telemetry, vertical, showStatus = optionIndex == 1, isZh = isZh)
            DockWidgetType.MINI_MEDIA -> MiniMediaCapsuleBody(
                title = mediaTitle,
                isPlaying = mediaPlaying,
                artworkBase64 = mediaArtworkBase64,
                vertical = vertical,
                accent = accent,
                interactive = interactive,
                onPlayPause = onPlayPause,
                onNextTrack = onNextTrack,
                onPreviousTrack = onPreviousTrack,
                showPrevious = optionIndex == 0,
            )
            DockWidgetType.TALLY -> DockTallyBody(vertical, isZh, interactive, optionIndex)
            DockWidgetType.TIME_WEATHER -> TimeWeatherCapsuleBody(telemetry, weather, vertical, isZh, accent, fahrenheit = optionIndex == 1)
            DockWidgetType.NET_FPS -> NetFpsCapsuleBody(telemetry, vertical, accent, showRefresh = optionIndex == 0)
        }
        }
    }
}
