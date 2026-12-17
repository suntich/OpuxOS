package io.github.lengsukq.opaldesk.widgets.renderers

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.LocalOpalColors
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.widgets.DesktopWidgetCallbacks
import io.github.lengsukq.opaldesk.widgets.DesktopWidgetInstance
import io.github.lengsukq.opaldesk.widgets.WidgetAppShortcut
import io.github.lengsukq.opaldesk.widgets.WidgetSizeClass
import io.github.lengsukq.opaldesk.widgets.options
import io.github.lengsukq.opaldesk.widgets.stringList
import io.github.lengsukq.opaldesk.widgets.WidgetWorkstationSnapshot

private data class QuickTileAction(
    val id: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
    val active: Boolean,
    val onClick: () -> Unit,
    val icon: @Composable (Color) -> Unit,
)

@Composable
fun QuickActionTilesWidgetContent(
    instance: DesktopWidgetInstance,
    sizeClass: WidgetSizeClass,
    workstation: WidgetWorkstationSnapshot,
    apps: List<WidgetAppShortcut>,
    callbacks: DesktopWidgetCallbacks,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val canQuickSplit = apps.size >= 2

    val allTiles = listOf(
        QuickTileAction(
            id = "screen_blackout",
            title = if (workstation.isPhoneScreenOff) {
                packText("ui.quick_action_tiles_widget.blackout.042ee14a", "Blackout", "已息屏", isZh)
            } else {
                packText("ui.quick_action_tiles_widget.screen_on.8446486c", "Screen On", "亮屏中", isZh)
            },
            subtitle = if (workstation.isPhoneScreenOff) {
                packText("ui.quick_action_tiles_widget.tap_wake.50f8b95d", "Tap wake", "点按唤醒", isZh)
            } else {
                packText("ui.quick_action_tiles_widget.dim_phone.70b0550f", "Dim phone", "本机息屏", isZh)
            },
            accent = colors.accentBlue,
            active = workstation.isPhoneScreenOff,
            onClick = callbacks.onTogglePhoneScreenOff,
            icon = { tint -> PhoneScreenTileGlyph(isOff = workstation.isPhoneScreenOff, tint = tint) },
        ),
        QuickTileAction(
            id = "split_layout",
            title = if (canQuickSplit) {
                packText("ui.quick_action_tiles_widget.split_view.2887500b", "Split View", "一键分屏", isZh)
            } else {
                packText("ui.quick_action_tiles_widget.layouts.ad1f4e84", "Layouts", "窗口布局", isZh)
            },
            subtitle = if (canQuickSplit) {
                packText("ui.quick_action_tiles_widget.dual_pane.7cd7f610", "Dual pane", "左右双开", isZh)
            } else {
                packText("ui.quick_action_tiles_widget.arrange.6efbfcf0", "Arrange", "控制中心", isZh)
            },
            accent = colors.accentCyan,
            active = false,
            onClick = {
                if (canQuickSplit) {
                    callbacks.onSplitLaunchApps(apps[0].packageName, apps[1].packageName)
                } else {
                    callbacks.onOpenControlCenter()
                }
            },
            icon = { tint -> WidgetGlyphIcon(WidgetGlyph.SPLIT_SCREEN, tint = tint, size = 16.dp) },
        ),
        QuickTileAction(
            id = "trackpad",
            title = packText("ui.quick_action_tiles_widget.trackpad.e878215d", "Trackpad", "触控板", isZh),
            subtitle = packText("ui.quick_action_tiles_widget.pointer.e1a1e832", "Pointer", "虚拟指针", isZh),
            accent = Color(0xFF5E5CE6),
            active = false,
            onClick = callbacks.onOpenTrackpad,
            icon = { tint -> WidgetGlyphIcon(WidgetGlyph.TRACKPAD, tint = tint, size = 16.dp) },
        ),
        QuickTileAction(
            id = "mute",
            title = if (workstation.isMuted) {
                packText("ui.quick_action_tiles_widget.muted.976bd00a", "Muted", "已静音", isZh)
            } else {
                packText("ui.quick_action_tiles_widget.sound.5d86f0de", "Sound", "声音开", isZh)
            },
            subtitle = if (workstation.isMuted) {
                packText("ui.quick_action_tiles_widget.tap_unmute.9fbb9daf", "Tap unmute", "点按恢复", isZh)
            } else {
                packText("ui.quick_action_tiles_widget.tap_mute.97cbe982", "Tap mute", "一键静音", isZh)
            },
            accent = if (workstation.isMuted) colors.accentDanger else colors.accentAmber,
            active = workstation.isMuted,
            onClick = callbacks.onToggleMute,
            icon = { tint ->
                WidgetGlyphIcon(
                    glyph = if (workstation.isMuted) WidgetGlyph.VOLUME_MUTE else WidgetGlyph.VOLUME_ON,
                    tint = tint,
                    size = 16.dp,
                )
            },
        ),
        QuickTileAction(
            id = "spotlight",
            title = packText("ui.quick_action_tiles_widget.spotlight.c49db383", "Spotlight", "全局搜索", isZh),
            subtitle = packText("ui.quick_action_tiles_widget.search.3b56cbbd", "Search", "快捷启动", isZh),
            accent = colors.accentBlue,
            active = false,
            onClick = callbacks.onOpenSpotlight,
            icon = { tint -> SpotlightTileGlyph(tint = tint) },
        ),
        QuickTileAction(
            id = "control_center",
            title = packText("ui.quick_action_tiles_widget.control.39769cb2", "Control", "控制中心", isZh),
            subtitle = packText("ui.quick_action_tiles_widget.toggles.b2ab9a28", "Toggles", "系统开关", isZh),
            accent = colors.accentEmerald,
            active = false,
            onClick = callbacks.onOpenControlCenter,
            icon = { tint -> SlidersTileGlyph(tint = tint) },
        ),
        QuickTileAction(
            id = "widget_store",
            title = packText("ui.quick_action_tiles_widget.store.ef4d08a8", "Store", "组件商店", isZh),
            subtitle = packText("ui.quick_action_tiles_widget.widgets.185dd86d", "Widgets", "添加组件", isZh),
            accent = Color(0xFFBF5AF2),
            active = false,
            onClick = callbacks.onOpenWidgetStore,
            icon = { tint -> StoreGridTileGlyph(tint = tint) },
        ),
        QuickTileAction(
            id = "edit_layout",
            title = packText("ui.quick_action_tiles_widget.edit_grid.6c170b18", "Edit Grid", "编辑布局", isZh),
            subtitle = packText("ui.quick_action_tiles_widget.customize.8af4a656", "Customize", "排版整理", isZh),
            accent = Color(0xFFFF6B6B),
            active = false,
            onClick = callbacks.onToggleWidgetEditMode,
            icon = { tint -> LayoutEditTileGlyph(tint = tint) },
        ),
    )

    val (gridCols, gridRows) = when (sizeClass) {
        WidgetSizeClass.COMPACT -> 2 to 2
        WidgetSizeClass.MEDIUM -> 3 to 2
        WidgetSizeClass.EXPANDED -> 4 to 2
    }
    val config = instance.options()
    val orderedTiles = config.stringList("tiles")?.mapNotNull { id -> allTiles.firstOrNull { it.id == id } } ?: allTiles
    val visibleTiles = orderedTiles.take(gridCols * gridRows)
    val rows = visibleTiles.chunked(gridCols)
    val showSubtitle = sizeClass != WidgetSizeClass.COMPACT && instance.rowSpan >= 3

    Box(modifier = modifier.fillMaxSize()) {
        WidgetAmbientGlow(
            accent = if (workstation.isPhoneScreenOff) colors.accentBlue else colors.accentCyan,
            centerFractionX = 0.20f,
            centerFractionY = 0.18f,
            radiusFraction = 0.78f,
            alpha = 0.14f,
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rows.forEach { rowTiles ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowTiles.forEach { tile ->
                        QuickGlassSquareTile(
                            tile = tile,
                            showSubtitle = showSubtitle,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickGlassSquareTile(
    tile: QuickTileAction,
    showSubtitle: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val isDark = colors.isDark
    val shape = RoundedCornerShape(16.dp)

    val fillBrush = if (tile.active) {
        Brush.verticalGradient(
            listOf(
                tile.accent.copy(alpha = if (isDark) 0.38f else 0.24f),
                tile.accent.copy(alpha = if (isDark) 0.18f else 0.12f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                if (isDark) Color(0x26FFFFFF) else Color(0x8AFFFFFF),
                if (isDark) Color(0x12FFFFFF) else Color(0x4EFFFFFF),
            ),
        )
    }
    val borderBrush = if (tile.active) {
        Brush.verticalGradient(
            listOf(tile.accent.copy(alpha = 0.78f), tile.accent.copy(alpha = 0.34f)),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                colors.glassRimTop.copy(alpha = if (isDark) 0.32f else 0.85f),
                colors.borderHairline,
            ),
        )
    }
    val iconBg = if (tile.active) {
        tile.accent
    } else {
        tile.accent.copy(alpha = if (isDark) 0.20f else 0.14f)
    }
    val iconTint = if (tile.active) Color.White else tile.accent

    Column(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .border(0.9.dp, borderBrush, shape)
            .clickable(onClick = tile.onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(iconBg)
                .border(
                    0.7.dp,
                    if (tile.active) Color.White.copy(alpha = 0.42f) else tile.accent.copy(alpha = 0.28f),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            tile.icon(iconTint)
        }
        OpalText(
            text = tile.title,
            color = if (tile.active) tile.accent else colors.textPrimary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        if (showSubtitle) {
            OpalText(
                text = tile.subtitle,
                color = colors.textMuted,
                fontSize = 9.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PhoneScreenTileGlyph(isOff: Boolean, tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.55.dp.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.24f, h * 0.10f),
            size = Size(w * 0.52f, h * 0.80f),
            cornerRadius = CornerRadius(2.5.dp.toPx()),
            style = Stroke(sw),
        )
        if (isOff) {
            drawLine(tint, Offset(w * 0.16f, h * 0.82f), Offset(w * 0.84f, h * 0.18f), sw, StrokeCap.Round)
        } else {
            drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.50f, h * 0.44f))
            drawLine(tint, Offset(w * 0.42f, h * 0.76f), Offset(w * 0.58f, h * 0.76f), sw * 0.9f, StrokeCap.Round)
        }
    }
}

@Composable
private fun SpotlightTileGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.65.dp.toPx()
        drawCircle(tint, radius = w * 0.28f, center = Offset(w * 0.44f, h * 0.44f), style = Stroke(sw))
        drawLine(tint, Offset(w * 0.65f, h * 0.65f), Offset(w * 0.85f, h * 0.85f), sw, StrokeCap.Round)
    }
}

@Composable
private fun SlidersTileGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.55.dp.toPx()
        drawLine(tint, Offset(w * 0.16f, h * 0.32f), Offset(w * 0.84f, h * 0.32f), sw, StrokeCap.Round)
        drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.38f, h * 0.32f))
        drawLine(tint, Offset(w * 0.16f, h * 0.68f), Offset(w * 0.84f, h * 0.68f), sw, StrokeCap.Round)
        drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.64f, h * 0.68f))
    }
}

@Composable
private fun StoreGridTileGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val r = CornerRadius(1.8.dp.toPx())
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.14f), Size(w * 0.30f, h * 0.30f), r)
        drawRoundRect(tint, Offset(w * 0.56f, h * 0.14f), Size(w * 0.30f, h * 0.30f), r)
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.56f), Size(w * 0.30f, h * 0.30f), r)
        drawRoundRect(tint.copy(alpha = 0.65f), Offset(w * 0.56f, h * 0.56f), Size(w * 0.30f, h * 0.30f), r)
    }
}

@Composable
private fun LayoutEditTileGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.5.dp.toPx()
        val r = CornerRadius(2.dp.toPx())
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.16f), Size(w * 0.72f, h * 0.28f), r, Stroke(sw))
        drawRoundRect(tint, Offset(w * 0.14f, h * 0.56f), Size(w * 0.32f, h * 0.28f), r, Stroke(sw))
        drawRoundRect(tint, Offset(w * 0.54f, h * 0.56f), Size(w * 0.32f, h * 0.28f), r, Stroke(sw))
    }
}
