package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.OpalShapes

import io.github.lengsukq.opaldesk.ui.desktopPanelEntrance
import io.github.lengsukq.opaldesk.ui.desktopMotionClick
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.lengsukq.opaldesk.ui.desktopVerticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowTilingLayout
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.desktopMenuGlass
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.TilingLayoutPreviewIcon

/**
 * Floating Liquid Frosted Glass Window Tiling Preset Popover anchored below the top Menu Bar.
 */
@Composable
fun WindowTilingPopover(
    windowCount: Int,
    onApplyLayout: (WindowTilingLayout) -> Unit,
    modifier: Modifier = Modifier,
    enabledLayout: (WindowTilingLayout) -> Boolean = { true },
    stageMode: Boolean = false,
) {
    val shape = OpalShapes.panel
    val layouts = listOf(
        WindowTilingLayout.SPLIT_2_COLS,
        WindowTilingLayout.SPLIT_2_MAIN_SIDE,
        WindowTilingLayout.SPLIT_3_COLS,
        WindowTilingLayout.SPLIT_3_MAIN_STACK,
        WindowTilingLayout.SPLIT_4_COLS,
        WindowTilingLayout.SPLIT_4_GRID,
        WindowTilingLayout.SPLIT_5_COLS,
        WindowTilingLayout.SPLIT_6_GRID,
        WindowTilingLayout.SPLIT_8_GRID,
        WindowTilingLayout.CASCADE,
    )
    Column(
        modifier = modifier
            .width(344.dp)
            .desktopPanelEntrance()
            .desktopMenuGlass(shape, elevation = 26.dp)
            .pointerInput(Unit) { detectTapGestures {} }
            .desktopVerticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(text = stringResource(R.string.taskbar_tiling_title), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            OpalText(
                text = if (windowCount > 0) {
                    stringResource(if (stageMode) R.string.stage_tiling_count else R.string.taskbar_tiling_sub_count, windowCount)
                } else {
                    stringResource(R.string.taskbar_tiling_sub_empty)
                },
                fontSize = 11.sp,
                color = if (windowCount > 0) OpalPalette.AccentCyan else OpalPalette.TextMuted,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            layouts.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { layout ->
                        TilingPresetTile(
                            layout = layout,
                            enabled = windowCount > 0 && enabledLayout(layout),
                            onClick = { onApplyLayout(layout) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun TilingPresetTile(
    layout: WindowTilingLayout,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileShape = OpalShapes.control
    Column(
        modifier = modifier
            .clip(tileShape)
            .background(OpalPalette.ChipFill)
            .border(0.75.dp, OpalPalette.BorderHairline, tileShape)
            .then(if (enabled) Modifier.desktopMotionClick(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TilingLayoutPreviewIcon(
            layout = layout,
            tint = if (enabled) OpalPalette.AccentBlue else OpalPalette.TextMuted,
            size = 22.dp,
        )
        OpalText(
            text = layout.shortLabel,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) OpalPalette.TextPrimary else OpalPalette.TextMuted,
            maxLines = 1,
        )
    }
}

/**
 * Floating Rounded Liquid Frosted Glass Context Menu when right-clicking or long-pressing
 * any app in the App Drawer, Desktop Shortcuts, or Bottom Dock.
 */
@Composable
fun TaskbarContextMenuPopover(
    pkg: String,
    label: String,
    window: CompositorWindow?,
    isOnDesktop: Boolean,
    isPinnedToDock: Boolean,
    dockPinnedCount: Int,
    stageMode: Boolean = false,
    onFocusOrLaunch: () -> Unit,
    onSnapLeft: () -> Unit,
    onSnapRight: () -> Unit,
    onMaximize: () -> Unit,
    onEditAppDpi: () -> Unit = {},
    onToggleDesktopShortcut: () -> Unit,
    onToggleDockPin: () -> Unit,
    onCloseWindow: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val cropDp = profileState.workingConfig.appTopCropDps[pkg] ?: 0
    val isCropTop = cropDp > 0
    val shape = OpalShapes.panel
    Column(
        modifier = modifier
            .width(244.dp)
            .desktopPanelEntrance()
            .desktopMenuGlass(shape, elevation = 24.dp, overWindow = true)
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(7.dp),
    ) {
        OpalText(
            text = label.ifBlank { pkg },
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = OpalPalette.TextSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
        ContextMenuRow(stringResource(if (window != null) R.string.taskbar_ctx_focus else R.string.taskbar_ctx_launch)) {
            onFocusOrLaunch()
            onDismiss()
        }
        ContextMenuRow(stringResource(R.string.taskbar_ctx_custom_dpi), textColor = OpalPalette.AccentBlue) {
            onDismiss()
            onEditAppDpi()
        }
        if (!stageMode) ContextMenuRow(
            title = if (isCropTop) {
                stringResource(R.string.taskbar_ctx_crop_top_on, cropDp)
            } else {
                stringResource(R.string.taskbar_ctx_crop_top)
            },
            textColor = if (isCropTop) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
        ) {
            val enabled = ProfileConfigStore.toggleWorkingAppTopCrop(pkg)
            val displayLabel = label.ifBlank { pkg }
            Toast.makeText(
                ctx,
                ctx.getString(
                    if (enabled) R.string.taskbar_ctx_crop_toast_on else R.string.taskbar_ctx_crop_toast_off,
                    displayLabel,
                ),
                Toast.LENGTH_SHORT,
            ).show()
            onDismiss()
        }
        if (window != null) {
            ContextMenuRow(stringResource(R.string.taskbar_ctx_snap_left)) {
                onSnapLeft()
                onDismiss()
            }
            ContextMenuRow(stringResource(R.string.taskbar_ctx_snap_right)) {
                onSnapRight()
                onDismiss()
            }
            ContextMenuRow(stringResource(if (window.isMaximized) R.string.taskbar_ctx_restore_size else R.string.taskbar_ctx_maximize)) {
                onMaximize()
                onDismiss()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 8.dp)
                .height(0.8.dp)
                .background(OpalPalette.DividerColor),
        )
        if (!stageMode) ContextMenuRow(stringResource(if (isOnDesktop) R.string.taskbar_ctx_unpin_desktop else R.string.taskbar_ctx_pin_desktop)) {
            onToggleDesktopShortcut()
            onDismiss()
        }
        ContextMenuRow(
            title = stringResource(if (isPinnedToDock) R.string.taskbar_ctx_unpin_dock else R.string.taskbar_ctx_pin_dock, dockPinnedCount),
        ) {
            onToggleDockPin()
            onDismiss()
        }
        if (window != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp, horizontal = 8.dp)
                    .height(0.8.dp)
                    .background(OpalPalette.DividerColor),
            )
            ContextMenuRow(stringResource(R.string.taskbar_ctx_close_win), textColor = OpalPalette.AccentDanger) {
                onCloseWindow()
                onDismiss()
            }
        }
    }
}

/**
 * macOS-style Desktop Wallpaper Right-Click / Long-Press Context Menu allowing free custom
 * gallery wallpaper selection, preset switching, quick tiling, and appearance toggling.
 */
@Composable
fun DesktopWallpaperContextMenu(
    wallpaperPreset: Int,
    hasCustomWallpaper: Boolean,
    showPhoneTrackpadAction: Boolean = false,
    phoneTrackpadVisible: Boolean = false,
    showDesktopGuideIcon: Boolean = true,
    isWidgetEditMode: Boolean = false,
    topBarVisible: Boolean = false,
    onToggleTopBarVisible: () -> Unit = {},
    onOpenWidgetStore: () -> Unit = {},
    onOpenDexSettings: () -> Unit = {},
    onToggleWidgetEditMode: () -> Unit = {},
    onOpenSpotlight: () -> Unit = {},
    onOpenControlCenter: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onTogglePhoneTrackpad: () -> Unit = {},
    onSelectPreset: (Int) -> Unit,
    onPickCustomWallpaper: () -> Unit,
    onClearCustomWallpaper: () -> Unit,
    onOpenTilingMenu: () -> Unit,
    onOpenDockSettings: () -> Unit = {},
    onOpenAppDrawer: () -> Unit,
    onOpenFeatureGuide: () -> Unit = {},
    onRestoreDesktopGuideIcon: () -> Unit = {},
    onToggleLightDark: () -> Unit,
    onOpenConsole: () -> Unit,
    onExitDesktop: () -> Unit = {},
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val isZh = remember(ctx) {
        val lang = runCatching {
            ctx.resources.configuration.locales.takeIf { !it.isEmpty }?.get(0)?.language
        }.getOrNull() ?: java.util.Locale.getDefault().language
        lang.equals("zh", ignoreCase = true)
    }
    val isDark = OpalPalette.isDark
    val presets = if (isDark) {
        listOf(
            Color(0xFF142842) to Color(0xFF2A9D8F),
            Color(0xFF2B2752) to Color(0xFFE07A5F),
            Color(0xFF0E293D) to Color(0xFF38BDF8),
            Color(0xFF1C1F26) to Color(0xFF4B5563),
        )
    } else {
        listOf(
            Color(0xFFC8DEFB) to Color(0xFF60A5FA),
            Color(0xFFFBDCE8) to Color(0xFFF472B6),
            Color(0xFFBFE7F4) to Color(0xFF38BDF8),
            Color(0xFFE9EEF6) to Color(0xFFCBD5E1),
        )
    }
    val shape = OpalShapes.panel
    Column(
        modifier = modifier
            .width(248.dp)
            .desktopPanelEntrance()
            .heightIn(max = 560.dp)
            .desktopMenuGlass(shape, elevation = 24.dp)
            .pointerInput(Unit) { detectTapGestures {} }
            .desktopVerticalScroll(rememberScrollState())
            .padding(8.dp),
    ) {
        OpalText(
            text = stringResource(R.string.taskbar_desktop_menu_title),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = OpalPalette.TextSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            presets.forEachIndexed { idx, (c1, c2) ->
                val selected = !hasCustomWallpaper && idx == wallpaperPreset
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Brush.linearGradient(listOf(c1, c2)))
                        .border(
                            width = if (selected) 1.8.dp else 0.7.dp,
                            color = if (selected) OpalPalette.AccentBlue else OpalPalette.BorderSubtle,
                            shape = RoundedCornerShape(8.dp),
                        )
                        .clickable {
                            onSelectPreset(idx)
                            onDismiss()
                        },
                )
            }
        }
        ContextMenuRow(stringResource(R.string.taskbar_desktop_pick_wp), textColor = OpalPalette.AccentBlue) {
            onDismiss()
            onPickCustomWallpaper()
        }
        if (hasCustomWallpaper) {
            ContextMenuRow(stringResource(R.string.taskbar_desktop_reset_wp)) {
                onClearCustomWallpaper()
                onDismiss()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 8.dp)
                .height(0.8.dp)
                .background(OpalPalette.DividerColor),
        )
        ContextMenuRow(
            title = packText("ui.desktop_popovers_and_menus.search_all_apps.5f316105", "Search / All Apps", "全局搜索 / 全部应用", isZh),
            textColor = OpalPalette.AccentBlue,
        ) {
            onDismiss()
            onOpenSpotlight()
        }
        ContextMenuRow(
            title = packText("ui.desktop_popovers_and_menus.control_center.c190b3d5", "Control Center", "控制中心", isZh),
        ) {
            onDismiss()
            onOpenControlCenter()
        }
        ContextMenuRow(
            title = packText("ui.desktop_popovers_and_menus.notifications.eb7080ca", "Notifications", "通知中心", isZh),
        ) {
            onDismiss()
            onOpenNotifications()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 8.dp)
                .height(0.8.dp)
                .background(OpalPalette.DividerColor),
        )
        ContextMenuRow(
            title = packText("ui.desktop_popovers_and_menus.widget_store.b2385041", "Widget Store", "组件商店", isZh),
            textColor = OpalPalette.AccentBlue,
        ) {
            onDismiss()
            onOpenWidgetStore()
        }
        ContextMenuRow(
            title = when {
                isWidgetEditMode && isZh -> "退出桌面编辑"
                isWidgetEditMode -> "Exit Desktop Edit"
                isZh -> "编辑桌面"
                else -> "Edit Desktop"
            },
        ) {
            onDismiss()
            onToggleWidgetEditMode()
        }
        ContextMenuRow(stringResource(if (isDark) R.string.taskbar_desktop_to_light else R.string.taskbar_desktop_to_dark)) {
            onToggleLightDark()
            onDismiss()
        }
        ContextMenuRow(
            title = stringResource(if (topBarVisible) R.string.topbar_menu_hide_top_bar else R.string.topbar_menu_show_top_bar),
            textColor = if (topBarVisible) OpalPalette.TextPrimary else OpalPalette.AccentCyan,
        ) {
            onToggleTopBarVisible()
            onDismiss()
        }
        ContextMenuRow(
            title = packText("ui.desktop_popovers_and_menus.dex_settings.9382478d", "DeX Settings", "DeX 设置", isZh),
            textColor = OpalPalette.AccentBlue,
        ) {
            onDismiss()
            onOpenDexSettings()
        }
        if (showPhoneTrackpadAction) {
            ContextMenuRow(
                title = stringResource(if (phoneTrackpadVisible) R.string.taskbar_desktop_hide_trackpad else R.string.taskbar_desktop_show_trackpad),
                textColor = OpalPalette.AccentBlue,
            ) {
                onDismiss()
                onTogglePhoneTrackpad()
            }
        }
        if (!showDesktopGuideIcon) {
            ContextMenuRow(stringResource(R.string.taskbar_desktop_restore_guide)) {
                onRestoreDesktopGuideIcon()
                onDismiss()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 8.dp)
                .height(0.8.dp)
                .background(OpalPalette.DividerColor),
        )
        ContextMenuRow(
            title = packText("ui.desktop_popovers_and_menus.exit_desktop.85f51d3e", "Exit Desktop", "退出桌面", isZh),
            textColor = OpalPalette.AccentDanger,
        ) {
            onDismiss()
            onExitDesktop()
        }
    }
}

@Composable
private fun ContextMenuRow(
    title: String,
    textColor: Color = OpalPalette.TextPrimary,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .desktopMotionClick(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        OpalText(text = title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = textColor)
    }
}

internal const val FULLSCREEN_INITIAL_REVEAL_MS = 2_200L
internal const val FULLSCREEN_AUTO_HIDE_MS = 4_500L
internal const val FULLSCREEN_COLLAPSE_HOVER_GUARD_MS = 650L
