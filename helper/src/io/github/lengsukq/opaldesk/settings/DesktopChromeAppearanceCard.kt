package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance
import io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs
import io.github.lengsukq.opaldesk.ui.*
import kotlin.math.roundToInt
import kotlin.coroutines.coroutineContext

@Composable
internal fun DesktopChromeAppearanceCard(isZh: Boolean, appearance: DesktopChromeAppearance,
    update: ((DesktopChromeAppearance) -> DesktopChromeAppearance) -> Unit,
) {
    DisposableEffect(Unit) {
        onDispose { DesktopThemePrefs.previewChrome(null) }
    }
    DexSettingsGroupCard(title = packText("ui.desktop_chrome_appearance_card.window_motion_glass.57b9cdc1", "Window motion & glass", "窗口动效与玻璃", isZh),
        subtitle = packText("ui.desktop_chrome_appearance_card.live_preview_while_dragging_release.1c83af09", "Live preview while dragging; release to save. Motion speed applies to the next window action.", "拖动实时预览，松开自动保存。动画速度应用于下一次窗口操作。", isZh)) {
        ChromeValue(isZh, SettingId.CHROME_SPEED,
            packText("ui.desktop_chrome_appearance_card.all_three_modes_window_transitions.45ea3ff4", "All three modes: window transitions, snapping, Dock and panels. 0% turns motion off; close fades are time-limited.", "三种模式共用，包含窗口缩放、开关、吸附、Dock 和面板。0% 关闭动效；关闭淡出有时长上限。", isZh),
            appearance.speed, 200, 25,
            preview = { v -> DesktopThemePrefs.previewChrome(v?.let { n -> { a: DesktopChromeAppearance -> a.copy(speed = n) } }) }
        ) { v -> update { it.copy(speed = v) } }
        ChromeValue(isZh, SettingId.CHROME_SHRINK,
            packText("ui.desktop_chrome_appearance_card.floating_windows_only_0_fades.3527f41f", "Floating windows only. 0% fades without scaling. Tiled, fullscreen and Stage windows never shrink.", "仅普通浮动窗口。0% 仅淡出，不影响分屏、全屏或台前调度。", isZh),
            appearance.shrink, 6, 1,
            preview = { v -> DesktopThemePrefs.previewChrome(v?.let { n -> { a: DesktopChromeAppearance -> a.copy(shrink = n) } }) }
        ) { v -> update { it.copy(shrink = v) } }
        ChromeValue(isZh, SettingId.CHROME_GLASS,
            packText("ui.desktop_chrome_appearance_card.menu_bar_menus_and_title.78138d44", "Menu bar, menus and title bars. 100% uses the theme; 0% is opaque. Low-memory devices use opaque chrome.", "顶栏、菜单和标题栏。100% 跟随主题，0% 为实色；低内存设备使用实色。", isZh),
            appearance.glass, 125, 5,
            preview = { v -> DesktopThemePrefs.previewChrome(v?.let { n -> { a: DesktopChromeAppearance -> a.copy(glass = n) } }) }
        ) { v -> update { it.copy(glass = v) } }
        DesktopChromePreview(isZh)
        DexSettingsActionRow(title = if (isZh) "恢复这三项默认值" else "Reset these three controls",
            subtitle = "100% · 2% · 100%", actionLabel = if (isZh) "恢复" else "Reset",
            onClick = { update { DesktopChromeAppearance() } })
    }
}

@Composable
private fun DesktopChromePreview(isZh: Boolean) {
    val appearance = LocalDesktopChromeAppearance.current
    val colors = LocalOpalColors.current
    val close = remember { Animatable(0f) }
    var run by remember { mutableIntStateOf(0) }
    LaunchedEffect(run) {
        if (run == 0) return@LaunchedEffect
        close.snapTo(0f)
        val systemScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (DesktopMotionStyle.WINDOW_CLOSE.duration(appearance, systemScale) == 0) return@LaunchedEffect
        close.animateTo(1f, DesktopMotionStyle.WINDOW_CLOSE.spec(appearance, systemScale))
        close.animateTo(0f, DesktopMotionStyle.WINDOW_RESTORE.spec(appearance))
    }
    val shape = RoundedCornerShape(16.dp)
    val fill = Brush.verticalGradient(listOf(
        desktopGlassTint(colors.glassPopoverTop, DesktopGlassPlane.MENU, colors.isDark, true, appearance.glass),
        desktopGlassTint(colors.glassPopoverBottom, DesktopGlassPlane.MENU, colors.isDark, true, appearance.glass)
    ))
    Box(Modifier.fillMaxWidth().height(108.dp).clip(shape).background(
        Brush.linearGradient(listOf(colors.accentBlue.copy(alpha = .72f), colors.bgElevated, colors.accentBlue.copy(alpha = .22f)))
    ).padding(12.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 240.dp).fillMaxWidth().graphicsLayer {
            val scale = 1f - close.value * appearance.shrink / 100f
            scaleX = scale
            scaleY = scale
            alpha = 1f - close.value
        }.clip(shape).background(fill).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OpalText(packText("ui.desktop_chrome_appearance_card.window_preview.51a30af5", "Window preview", "窗口预览", isZh), fontSize = 13.sp)
            Box(Modifier.fillMaxWidth().height(3.dp).clip(shape).background(colors.accentBlue.copy(alpha = .28f)))
            Box(Modifier.fillMaxWidth(.72f).height(3.dp).clip(shape).background(colors.textSecondary.copy(alpha = .24f)))
        }
    }
    OpalButton(label = packText("ui.desktop_chrome_appearance_card.preview_close_and_restore.cdd6e668", "Preview close and restore", "预览关闭与恢复动效", isZh),
        onClick = { run++ }, filled = false, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun ChromeValue(isZh: Boolean, id: SettingId, detail: String, value: Int, max: Int, step: Int,
    preview: (Int?) -> Unit, onChange: (Int) -> Unit) {
    val title = id.title(isZh)
    var draft by remember(value) { mutableStateOf<Int?>(null) }
    val shown = draft ?: value
    fun snapped(index: Float) = index.roundToInt().coerceIn(0, max / step) * step
    Column(Modifier.fillMaxWidth().settingSearchHighlight(id), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            OpalText(title, fontSize = 13.sp, modifier = Modifier.weight(1f))
            OpalText("$shown%", fontSize = 12.sp, color = OpalPalette.TextSecondary)
        }
        OpalText(detail, fontSize = 11.sp, color = OpalPalette.TextSecondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OpalButton(label = "−", filled = false, compact = true, enabled = value > 0, modifier = Modifier.semantics {
                contentDescription = packText("ui.desktop_chrome_appearance_card.decrease_arg1.f9c90428", "Decrease {arg1}", "减小{arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(title)))
            }, onClick = { onChange((value - step).coerceAtLeast(0)) })
            OpalGlassSlider(value = (value / step).toFloat(), valueRange = 0f..(max / step).toFloat(),
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = title
                    stateDescription = "$shown%"
                },
                onDraft = { draft = it?.let(::snapped); preview(draft) }, onCommit = { onChange(snapped(it)) })
            OpalButton(label = "+", filled = false, compact = true, enabled = value < max, modifier = Modifier.semantics {
                contentDescription = packText("ui.desktop_chrome_appearance_card.increase_arg1.8bb408b8", "Increase {arg1}", "增加{arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(title)))
            }, onClick = { onChange((value + step).coerceAtMost(max)) })
        }
    }
}
