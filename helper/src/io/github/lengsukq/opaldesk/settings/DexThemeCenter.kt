package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import android.widget.Toast

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.compositor.WorkspaceUiState
import io.github.lengsukq.opaldesk.compositor.rememberCatalogAppIcon
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun DexThemeCenter(
    isZh: Boolean,
    uiState: WorkspaceUiState,
    onPickCustomWallpaper: () -> Unit,
    onOpenBarIcons: () -> Unit,
) {
    DexThemeWallpaperSection(isZh, onPickCustomWallpaper)
    val ctx = LocalContext.current
    val config by remember(ctx) { DesktopThemePrefs.observe(ctx) }.collectAsState()
    val dark = OpalPalette.isDark
    val preset by AppPrefs.wallpaperPresetFlow.collectAsState()
    val customPath by AppPrefs.customWallpaperPathFlow.collectAsState()
    val extracted by produceState<DesktopAccent?>(null, customPath) {
        value = withContext(Dispatchers.IO) { runCatching { DesktopAccent.fromWallpaper(customPath) }.getOrNull() }
    }
    val names = listOf(packText("ui.dex_theme_center.blue.7a49c606", "Blue", "默认蓝", isZh), packText("ui.dex_theme_center.violet.3e7fdd44", "Violet", "紫罗兰", isZh), packText("ui.dex_theme_center.teal.9e768d70", "Teal", "青绿", isZh), packText("ui.dex_theme_center.rose.2cc9bf70", "Rose", "玫瑰", isZh), packText("ui.dex_theme_center.amber.57128bac", "Amber", "琥珀", isZh), packText("ui.dex_theme_center.graphite.8f15688c", "Graphite", "石墨", isZh), packText("ui.dex_theme_center.wallpaper.447d76a1", "Wallpaper", "随壁纸", isZh))
    DexSettingsGroupCard(settingId = SettingId.ACCENT, title = SettingId.ACCENT.title(isZh),
        subtitle = packText("ui.dex_theme_center.applied_to_controls_selections_and.0aa43148", "Applied to controls, selections and window borders", "应用到按钮、选中状态与窗口边框", isZh)) {
        DesktopAccent.entries.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    val selected = config.accent == option
                    Column(Modifier.weight(1f).desktopMotionClick {
                        DesktopThemePrefs.update(ctx) { it.copy(accent = option) }
                    }.padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.size(38.dp).border(1.5.dp, if (selected) OpalPalette.AccentBlue else Color.Transparent, CircleShape).padding(4.dp)
                            .clip(CircleShape).background((if (option == DesktopAccent.WALLPAPER) extracted ?: option else option).color(dark, preset)), contentAlignment = Alignment.Center) {
                            if (selected) OpalText(text = "✓", fontSize = 15.sp, color = if (dark) Color.Black else Color.White)
                        }
                        OpalText(text = names[option.ordinal], fontSize = 11.sp, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        DexSettingsActionRow(settingId = SettingId.RESET_ACCENT, title = SettingId.RESET_ACCENT.title(isZh), subtitle = "", actionLabel = if (isZh) "恢复" else "Reset", onClick = {
            DesktopThemePrefs.update(ctx) { it.copy(accent = DesktopAccent.DEFAULT) }
        })
    }
    DexSettingsGroupCard(settingId = SettingId.ICON_STYLE, title = SettingId.ICON_STYLE.title(isZh),
        subtitle = packText("ui.dex_theme_center.live_across_desktop_dock_and.def1f52e", "Live across desktop, Dock and launcher", "桌面、Dock 与应用列表实时同步", isZh)) {
        val iconLabels = listOf(packText("ui.dex_theme_center.native.5077bb9f", "Native", "原生", isZh), packText("ui.dex_theme_center.rounded.dacba4f6", "Rounded", "统一圆角", isZh), packText("ui.dex_theme_center.monochrome.abbaecdf", "Monochrome", "单色", isZh))
        val sampleApps = remember(uiState.allApps) { uiState.allApps.filter { it.userId == 0 }.take(3) }
        val sampleIcons = sampleApps.mapNotNull { rememberCatalogAppIcon(it.pkg, it.userId, it.profileType) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopIconStyle.entries.forEach { style ->
                ThemePreviewTile(iconLabels[style.ordinal], style == config.iconStyle, Modifier.weight(1f), onClick = {
                    DesktopThemePrefs.update(ctx) { it.copy(iconStyle = style) }
                }) {
                    WallpaperPreview(preset, dark)
                    Row(Modifier.align(Alignment.Center).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (sampleIcons.isNotEmpty()) sampleIcons.forEach { bitmap ->
                            DesktopStyledAppIcon(bitmap, null, Modifier.weight(1f).aspectRatio(1f), style = style)
                        } else listOf(0xFF70B9EB, 0xFFE4BB64, 0xFF69BCA0).forEach { color ->
                            Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(if (style == DesktopIconStyle.ROUNDED) 30 else 12))
                                .background(if (style == DesktopIconStyle.MONOCHROME) Color.Gray else Color(color)))
                        }
                    }
                }
            }
        }
        DexSettingsDivider()
        DexSettingsActionRow(
            title = packText("ui.dex_theme_center.top_bar_dock_icons.763a969b", "Top bar & Dock icons", "顶栏与 Dock 功能图标", isZh),
            subtitle = packText("ui.dex_theme_center.network_notifications_battery_and_sh.b68caa74", "Network, notifications, battery and shortcuts", "网络、通知、电量和快捷操作", isZh),
            actionLabel = packText("ui.dex_theme_center.customize.7fafdaf4", "Customize", "自定义", isZh),
            onClick = onOpenBarIcons,
        )
    }
    DesktopChromeAppearanceCard(isZh, config.chrome) { transform ->
        DesktopThemePrefs.update(ctx) { current -> current.copy(chrome = transform(current.chrome)) }
    }
    DesktopThemeSchemesSection(isZh)
}

@Composable
internal fun DockFinishPreview(config: DockCustomizationConfig, isZh: Boolean, onSelect: (DockGlassStyle) -> Unit) {
    val preset by AppPrefs.wallpaperPresetFlow.collectAsState()
    val dark = OpalPalette.isDark
    val names = listOf(packText("ui.dex_theme_center.clear.b8f5f2ea", "Clear", "通透", isZh), packText("ui.dex_theme_center.balanced.df82ee27", "Balanced", "平衡", isZh), packText("ui.dex_theme_center.frosted.6109dc9a", "Frosted", "磨砂", isZh))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DockGlassStyle.entries.forEach { style ->
            val opacity = io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy.effectiveGlassOpacity(config.copy(glassStyle = style).toDockOpacity(), style)
            ThemePreviewTile(names[style.ordinal], config.glassStyle == style, Modifier.weight(1f), onClick = { onSelect(style) }) {
                WallpaperPreview(preset, dark)
                Row(Modifier.align(Alignment.BottomCenter).padding(6.dp).clip(RoundedCornerShape(9.dp))
                    .background(OpalPalette.dockGlassFill(opacity))
                    .border(0.7.dp, OpalPalette.dockGlassRim(opacity), RoundedCornerShape(9.dp)).padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(0xFF5AA8E8, 0xFFF2C76B, 0xFF70C4A6, 0xFFAE98E8).forEach { color ->
                        Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.dp)).background(Color(color)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun DexThemeWallpaperSection(isZh: Boolean, onPickCustomWallpaper: () -> Unit) {
    val ctx = LocalContext.current
    val themeMode by AppPrefs.themeModeFlow.collectAsState()
    val wallpaperPreset by AppPrefs.wallpaperPresetFlow.collectAsState()
    val customPath by AppPrefs.customWallpaperPathFlow.collectAsState()
    val video by io.github.lengsukq.opaldesk.wallpaper.VideoWallpaperStore.observe(ctx).collectAsState()
    val dark = OpalPalette.isDark
    val custom by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, customPath) {
        value = withContext(Dispatchers.IO) { WallpaperStorage.loadCachedWallpaper(customPath) }
    }
    val labels = listOf(packText("ui.dex_theme_center.azure_sky.bf93c17d", "Azure Sky", "海湾晴空", isZh), packText("ui.dex_theme_center.sunset_glow.7a3c0f24", "Sunset Glow", "霞光暮色", isZh), packText("ui.dex_theme_center.glacier_cyan.40dc5e81", "Glacier Cyan", "冰川青蓝", isZh), packText("ui.dex_theme_center.obsidian_mist.e17f16c5", "Obsidian Mist", "星夜静谧", isZh))
    DexSettingsGroupCard(settingId = SettingId.THEME_WALLPAPER, title = SettingId.THEME_WALLPAPER.title(isZh)) {
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_theme_center.light.95b81821", "Light", "浅色玻璃", isZh), packText("ui.dex_theme_center.system.e117433d", "System", "跟随系统", isZh), packText("ui.dex_theme_center.dark.c115f205", "Dark", "深色玻璃", isZh)),
            selectedIndex = themeMode.coerceIn(AppPrefs.THEME_LIGHT, AppPrefs.THEME_DARK),
            onSelect = { AppPrefs.setThemeMode(ctx, it) },
        )
        val slotAppearance = currentWorkspaceSlotAppearance()
        val appearanceSaveFailed = stringResource(R.string.window_chrome_save_failed)
        SlotWallpaperOptions(slotAppearance.wallpaper) { wallpaper ->
            if (!WindowChromeStyleStore.updateAppearance(ctx) { it.copy(wallpaper = wallpaper, onlineWallpaperId = null) })
                Toast.makeText(ctx, appearanceSaveFailed, Toast.LENGTH_SHORT).show()
        }
        SlotOnlineWallpaperSettings(slotAppearance, appearanceSaveFailed)
        OpalText(stringResource(R.string.window_chrome_slot_wallpaper_hint), fontSize = 11.sp, color = OpalPalette.TextSecondary)
        if (slotAppearance.wallpaper != null) return@DexSettingsGroupCard
        DexSettingsDivider()
        OpalText(stringResource(R.string.window_chrome_shared_wallpaper_title), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 440.dp) 2 else 4
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.indices.toList().chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { idx ->
                            val selected = customPath.isBlank() && wallpaperPreset == idx
                            ThemePreviewTile(labels[idx], selected, Modifier.weight(1f), onClick = {
                                AppPrefs.clearCustomWallpaper(ctx)
                                AppPrefs.setWallpaperPreset(ctx, idx)
                            }) {
                                WallpaperPreview(idx, dark)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        DexSettingsActionRow(settingId = SettingId.CUSTOM_WALLPAPER, title = SettingId.CUSTOM_WALLPAPER.title(isZh), subtitle = packText("ui.dex_theme_center.choose_an_image_or_video.afd164b6", "Choose an image or video (up to 60 s / 100 MB)", "选择图片或视频（60 秒 / 100 MB 内）", isZh),
            actionLabel = packText("ui.dex_theme_center.choose.dffdf901", "Choose", "选择", isZh), onClick = onPickCustomWallpaper)
        if (customPath.isNotBlank()) {
            custom?.let { Image(it, null, Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) }
            DexSettingsActionRow(title = if (video != null) { packText("ui.dex_theme_center.video_wallpaper_active.c086abdd", "Video wallpaper active", "动态视频壁纸使用中", isZh) } else { packText("ui.dex_theme_center.custom_wallpaper_active.203fdcbd", "Custom wallpaper active", "自定义壁纸使用中", isZh) }, subtitle = "", actionLabel = if (isZh) "恢复默认" else "Clear",
                accent = OpalPalette.AccentAmber, onClick = { AppPrefs.clearCustomWallpaper(ctx) })
        }
    }
}

@Composable
internal fun WallpaperPreview(index: Int, dark: Boolean) {
    val spec = resolveWallpaperGradientSpec(index, dark)
    Canvas(Modifier.fillMaxSize().background(Brush.linearGradient(spec.stops))) {
        listOf(spec.glowA to Offset(size.width * .2f, size.height * .22f), spec.glowB to Offset(size.width * .82f, size.height * .72f)).forEach { (color, center) ->
            drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), center = center, radius = size.maxDimension * .64f), radius = size.maxDimension * .64f, center = center)
        }
    }
}

@Composable
internal fun ThemePreviewTile(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit, preview: @Composable BoxScope.() -> Unit) {
    val shape = OpalShapes.card
    val border by animateColorAsState(if (selected) OpalPalette.AccentBlue else OpalPalette.BorderHairline, tween(180), label = "themeTileBorder")
    val bg by animateColorAsState(if (selected) OpalPalette.ChipActiveFill else OpalPalette.ChipFill, tween(180), label = "themeTileFill")
    Column(modifier.clip(shape).background(bg).border(1.dp, border, shape).desktopMotionClick(onClick = onClick).padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.65f).clip(RoundedCornerShape(10.dp)), content = {
            preview()
            if (selected) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp).clip(CircleShape).background(OpalPalette.AccentBlue), contentAlignment = Alignment.Center) {
                OpalText(text = "✓", fontSize = 11.sp, color = Color.White)
            }
        })
        OpalText(text = label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}
