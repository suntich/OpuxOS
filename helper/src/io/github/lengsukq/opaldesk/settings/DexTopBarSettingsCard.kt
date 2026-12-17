package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.lengsukq.opaldesk.bar.BarIconPreferences
import io.github.lengsukq.opaldesk.bar.DockActionIcon
import io.github.lengsukq.opaldesk.bar.dockActionGlyph
import io.github.lengsukq.opaldesk.bar.rememberDockIcons
import io.github.lengsukq.opaldesk.bar.BarKind
import io.github.lengsukq.opaldesk.bar.BarLayoutStore
import io.github.lengsukq.opaldesk.bar.BarComponentRegistry
import io.github.lengsukq.opaldesk.bar.BarComponentId
import io.github.lengsukq.opaldesk.bar.DockCapabilities
import io.github.lengsukq.opaldesk.bar.DockComponentPolicy
import io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.widgets.DockWidgetType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.prefs.DockCustomizationConfig
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.prefs.DockGlassStyle
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.prefs.DockSizePreset
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalBrandIcon
import io.github.lengsukq.opaldesk.bar.TopActionIcon
import io.github.lengsukq.opaldesk.bar.TopBarAppearanceStore
import io.github.lengsukq.opaldesk.bar.TopBarBattery
import io.github.lengsukq.opaldesk.bar.TrayNetworkGlyph
import io.github.lengsukq.opaldesk.compositor.SystemTrayInfo
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalStatusBadge
import io.github.lengsukq.opaldesk.ui.OpalText
import kotlin.math.roundToInt

@Composable
internal fun DexDockLivePreviewCard(
    config: DockCustomizationConfig,
    topBarVisible: Boolean,
    isZh: Boolean,
) {
    val layouts by BarLayoutStore.observe(LocalContext.current).collectAsState()
    val icons = rememberDockIcons()
    val dockScale by AppPrefs.dockScaleFlow.collectAsState()
    val dockVisible by AppPrefs.dockVisibleFlow.collectAsState()
    val dockItems = DockComponentPolicy.resolve(
        layouts[BarKind.DOCK] ?: BarComponentRegistry.default(BarKind.DOCK),
        // This is a miniature desktop preview, not a live session with input capabilities.
        DockCapabilities(shelf = true, keyboard = true,
            widgets = DockWidgetType.resolveActive(config.dockWidgetIds).isNotEmpty(),
            canCollapse = config.orbMode, stageMode = false),
    ).orderedItems
    val isDark = OpalPalette.isDark
    val effectivePos = DockCustomizationStore.resolveEffectivePosition(
        position = config.position,
        orbMode = config.orbMode,
        topBarVisible = topBarVisible,
    )
    val previewBg = Brush.linearGradient(
        if (isDark) listOf(Color(0xFF0E1B31), Color(0xFF1F3558), Color(0xFF282047))
        else listOf(Color(0xFFCDE2FC), Color(0xFFDAD7FA), Color(0xFFF6D9EB)),
    )
    val glassAlpha = when (config.glassStyle) {
        DockGlassStyle.CLEAR -> if (isDark) 0.28f else 0.34f
        DockGlassStyle.BALANCED -> if (isDark) 0.54f else 0.62f
        DockGlassStyle.FROSTED -> if (isDark) 0.80f else 0.86f
    }
    val iconSize = (24f * DockAppearancePolicy.effectiveScale(dockScale, config.sizePreset)).dp
    val topBarTag = if (topBarVisible) (packText("ui.dex_top_bar_settings_card.top_bar_on.23dfd8da", "Top Bar On · ", "顶栏开启 · ", isZh)) else ""

    DexSettingsGroupCard(
        title = packText("ui.dex_top_bar_settings_card.dex_desktop_preview.93fcb97f", "DeX desktop preview", "DeX 桌面预览", isZh),
        subtitle = if (config.orbMode) {
            val pct = (config.clampedOrbOpacity() * 100f).roundToInt()
            packText("ui.dex_top_bar_settings_card.arg1_floating_orb_opacity_arg2.52201f8a", "{arg1}Floating Orb · Opacity {arg2}%", "{arg1}小白点悬浮球模式 · 透明度 {arg2}%", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(topBarTag), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(pct)))
        } else {
            val styleTag = if (config.floatingStyle) (packText("ui.dex_top_bar_settings_card.floating.05d2aad9", "Floating", "悬浮", isZh)) else (packText("ui.dex_top_bar_settings_card.edge.b9dda3ce", "Edge", "贴边", isZh))
            val hideTag = if (config.autoHide) {
                val sec = config.clampedAutoHideDelaySec()
                packText("ui.dex_top_bar_settings_card.auto_hide_arg1_s.02b05974", " · Auto-hide {arg1}s", " · 自动隐藏 {arg1}s", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(sec)))
            } else ""
            packText("ui.dex_top_bar_settings_card.arg1_live_mini_dock_arg2.ba3234fd", "{arg1}Live Mini Dock ({arg2}{arg3})", "{arg1}实时微缩 Dock（{arg2}{arg3}）", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(topBarTag), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(styleTag), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(hideTag)))
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(114.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(previewBg)
                .border(0.8.dp, OpalPalette.BorderSubtle, RoundedCornerShape(16.dp)),
        ) {
            if (topBarVisible) {
                MiniTopBarPreviewStrip(
                    isDark = isDark,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
            val topPad = if (topBarVisible) 18.dp else 0.dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(top = topPad),
            ) {
                if (!dockVisible) {
                    // Keep the desktop and optional top bar visible in the preview.
                } else if (config.orbMode) {
                    val orbAlpha = config.clampedOrbOpacity()
                    val effectiveAlpha = if (config.orbIdleDim) (orbAlpha * 0.86f).coerceIn(0.22f, 1f) else orbAlpha
                    val orbDiameter = when (config.sizePreset) {
                        DockSizePreset.COMPACT -> 34.dp
                        DockSizePreset.STANDARD -> 40.dp
                        DockSizePreset.LARGE -> 46.dp
                    }
                    val orbAlign = if (config.orbDockedRight) Alignment.CenterEnd else Alignment.CenterStart
                    val orbPadding = if (config.orbSnapToEdge) 8.dp else 24.dp

                    Row(
                        modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OpalStatusBadge(
                            if (config.orbSnapToEdge) (packText("ui.dex_top_bar_settings_card.edge_snap.fd239e73", "Edge Snap", "靠边吸附", isZh))
                            else (packText("ui.dex_top_bar_settings_card.free_float.d609a9f4", "Free Float", "自由悬浮", isZh)),
                            OpalPalette.AccentBlue,
                        )
                        if (config.orbHoverExpand) {
                            OpalStatusBadge(packText("ui.dex_top_bar_settings_card.hover_expand.99985c5e", "Hover Expand", "悬停展开", isZh), OpalPalette.AccentEmerald)
                        }
                    }

                    val orbBrush = Brush.radialGradient(
                        listOf(
                            Color.White.copy(alpha = (effectiveAlpha * 0.92f).coerceIn(0.20f, 0.98f)),
                            (if (isDark) Color(0xFF28344B) else Color(0xFFDCE8FC)).copy(alpha = effectiveAlpha),
                        ),
                    )
                    val orbRim = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = (effectiveAlpha * 0.95f).coerceIn(0.25f, 1f)),
                            Color.White.copy(alpha = (effectiveAlpha * 0.30f).coerceIn(0.10f, 0.50f)),
                        ),
                    )
                    Box(
                        modifier = Modifier
                            .align(orbAlign)
                            .padding(horizontal = orbPadding)
                            .size(orbDiameter)
                            .clip(CircleShape)
                            .background(orbBrush)
                            .border(1.4.dp, orbRim, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(orbDiameter * 0.44f)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = (effectiveAlpha * 0.88f).coerceIn(0.22f, 0.96f)))
                                .border(1.dp, OpalPalette.AccentBlue.copy(alpha = 0.45f), CircleShape),
                        )
                    }
                } else {
                    val isVertical = effectivePos == DockPosition.LEFT || effectivePos == DockPosition.RIGHT
                    val dockFill = (if (isDark) Color(0xFF192132) else Color.White).copy(alpha = glassAlpha)
                    val dockBorder = Color.White.copy(alpha = if (isDark) 0.28f else 0.72f)
                    if (isVertical) {
                        val align = if (effectivePos == DockPosition.LEFT) Alignment.CenterStart else Alignment.CenterEnd
                        val shape = if (config.floatingStyle) RoundedCornerShape(14.dp)
                        else if (effectivePos == DockPosition.LEFT) RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
                        else RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)
                        Column(
                            modifier = Modifier
                                .align(align)
                                .padding(horizontal = if (config.floatingStyle) 8.dp else 0.dp, vertical = 6.dp)
                                .clip(shape)
                                .background(dockFill)
                                .border(0.9.dp, dockBorder, shape)
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                        ) {
                            dockItems.forEach { id -> MiniDockComponent(id, icons, iconSize * (2f / 3f), config.showRunningDots) }
                        }
                    } else {
                        val isTop = effectivePos == DockPosition.TOP
                        val dockShape = when {
                            config.floatingStyle -> RoundedCornerShape(16.dp)
                            isTop -> RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp)
                            else -> RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
                        }
                        val dockModifier = when {
                            config.floatingStyle && isTop -> Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 14.dp, end = 14.dp)
                            config.floatingStyle -> Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp, start = 14.dp, end = 14.dp)
                            isTop -> Modifier.align(Alignment.TopCenter).fillMaxWidth()
                            else -> Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        }
                        Row(
                            modifier = dockModifier
                                .clip(dockShape)
                                .background(dockFill)
                                .border(0.9.dp, dockBorder, dockShape)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                        ) {
                            dockItems.forEach { id -> MiniDockComponent(id, icons, iconSize, config.showRunningDots) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniDockComponent(id: String, icons: BarIconPreferences, size: Dp, showRunningDots: Boolean) {
    if (dockActionGlyph(id) != null) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            DockActionIcon(id, icons, OpalPalette.TextPrimary.copy(alpha = .88f),
                (size * .6f).coerceIn(minOf(size, 10.dp), size))
        }
        return
    }
    // Only placeholders get app-like backgrounds. Never recolor a real pinned application.
    val isApp = id == BarComponentId.PINNED || BarComponentRegistry.dockAppKey(id) != null
    if (!isApp && id != BarComponentId.WIDGETS) return
    val glyph = if (id == BarComponentId.PINNED) ChromeGlyph.HOME_DESKTOP else ChromeGlyph.APPS_GRID
    val accent = if (isApp) Color(0xFF30D158) else Color(0xFF64748B)
    MiniDockTile(size, accent, glyph, showDot = isApp && showRunningDots)
}

@Composable
private fun MiniTopBarPreviewStrip(
    isDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val appearance by TopBarAppearanceStore.observe(LocalContext.current).collectAsState()
    val icons = appearance.icons
    val barBg = if (isDark) Color(0xD4121928) else Color(0xD8F8FAFF)
    val barLine = if (isDark) Color.White.copy(alpha = 0.14f) else Color(0x1E0F172A)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(18.dp)
            .background(barBg)
            .border(0.5.dp, barLine)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.weight(1f).padding(end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            OpalBrandIcon(modifier = Modifier.size(10.dp))
            if (appearance.title.isNotBlank()) {
                OpalText(
                    text = appearance.title,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = OpalPalette.TextPrimary,
                    maxLines = 1,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TopActionIcon(BarComponentId.SEARCH, icons.style(BarKind.TOP, BarComponentId.SEARCH), OpalPalette.TextSecondary, 10.dp)
            TopActionIcon(BarComponentId.NOTIFICATION, icons.style(BarKind.TOP, BarComponentId.NOTIFICATION), OpalPalette.TextSecondary, 10.dp)
            TrayNetworkGlyph(SystemTrayInfo(wifiEnabled = true, wifiConnected = true, wifiSignalLevel = 3),
                icons.style(BarKind.TOP, "wifi"), size = 10.dp)
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density * 2f / 3f)) {
                TopBarBattery(76, false, appearance.battery, icons.style(BarKind.TOP, "battery"))
            }
            TopActionIcon(BarComponentId.CONTROL, icons.style(BarKind.TOP, BarComponentId.CONTROL), OpalPalette.AccentBlue, 10.dp)
            OpalText(
                text = "12:00",
                fontSize = 8.sp,
                fontWeight = FontWeight.SemiBold,
                color = OpalPalette.TextPrimary,
            )
        }
    }
}

@Composable
private fun MiniDockTile(size: Dp, accent: Color, glyph: ChromeGlyph, showDot: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(size * 0.30f))
                .background(accent.copy(alpha = 0.88f)),
            contentAlignment = Alignment.Center,
        ) { OpalGlyphIcon(glyph = glyph, tint = Color.White, size = size * 0.50f) }
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(3.5.dp)
                    .clip(CircleShape)
                    .background(OpalPalette.TextPrimary.copy(alpha = 0.75f)),
            )
        }
    }
}
