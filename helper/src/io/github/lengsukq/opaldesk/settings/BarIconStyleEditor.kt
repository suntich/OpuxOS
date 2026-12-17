package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.bar.*
import io.github.lengsukq.opaldesk.compositor.SystemTrayInfo
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalText

private val sampleNetwork = SystemTrayInfo(wifiEnabled = true, wifiConnected = true, wifiSignalLevel = 3)
private val topItems = BarIconPreferences.items(BarKind.TOP).sortedBy {
    when (it.id) {
        "wifi" -> 0
        BarComponentId.NOTIFICATION -> 1
        "battery" -> 2
        else -> 3
    }
}
private val dockItems = BarIconPreferences.items(BarKind.DOCK)

private fun BarIconStyle.label(zh: Boolean) = when (this) {
    BarIconStyle.CLASSIC -> packText("ui.bar_icon_style_editor.classic.08ed80de", "Classic", "经典", zh)
    BarIconStyle.ROUND -> packText("ui.bar_icon_style_editor.round.c21c691a", "Round", "圆线", zh)
    BarIconStyle.SOLID -> packText("ui.bar_icon_style_editor.solid.28f31bd5", "Solid", "实心", zh)
    BarIconStyle.DUO -> packText("ui.bar_icon_style_editor.duo.99f81345", "Duo", "叠色", zh)
}

@Composable
internal fun BarIconStyleEditor(
    appearance: TopBarAppearance,
    isZh: Boolean,
    update: ((TopBarAppearance) -> TopBarAppearance) -> Unit,
) {
    val icons = appearance.icons
    var target by remember { mutableStateOf<BarKind?>(null) }
    var top by remember { mutableStateOf(topItems.first()) }
    var dock by remember { mutableStateOf(dockItems.first()) }
    val kind = target
    val item = when (kind) {
        BarKind.TOP -> top
        BarKind.DOCK -> dock
        else -> null
    }
    val selected = if (kind != null && item != null) icons.style(kind, item.id) else icons.preset
    val tabs = listOf(null, BarKind.TOP, BarKind.DOCK)
    OpalSegmentedRow(
        listOf(packText("ui.bar_icon_style_editor.set.3e67fb2a", "Set", "整套", isZh), packText("ui.bar_icon_style_editor.top_bar.881f612e", "Top bar", "顶栏", isZh), packText("ui.bar_icon_style_editor.dock.88447b63", "Dock", "Dock", isZh)),
        tabs.indexOf(kind), onSelect = { target = tabs[it] },
    )
    if (kind != null && item != null) {
        ComponentPicker(kind, icons, item, isZh) {
            if (kind == BarKind.TOP) top = it else dock = it
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val summary = when {
            item != null -> item.label(isZh) + "  ·  " + selected.label(isZh)
            icons.customCount == 0 -> packText("ui.bar_icon_style_editor.apply_to_the_top_bar.dca20718", "Apply to the top bar and Dock", "同时应用到顶栏与 Dock", isZh)
            isZh -> "${icons.customCount} 处自定义，选套装会全部替换"
            else -> "Choosing a set replaces ${icons.customCount} overrides"
        }
        OpalText(summary, Modifier.weight(1f), fontSize = 12.sp, color = OpalPalette.TextSecondary)
        if (kind != null && item != null && selected != icons.preset) {
            OpalButton(packText("ui.bar_icon_style_editor.use_set.0d514d15", "Use set", "跟随整套", isZh), compact = true, filled = false, onClick = {
                update { it.copy(icons = it.icons.withStyle(kind, item.id, it.icons.preset)) }
            })
        } else if (kind == null && (icons.customCount > 0 || icons.preset != BarIconStyle.CLASSIC)) {
            OpalButton(if (isZh) "恢复经典" else "Reset icons", compact = true, filled = false, onClick = {
                update { it.copy(icons = BarIconPreferences()) }
            })
        }
    }
    ChoiceGrid(if (item == null) 108.dp else 66.dp) { index ->
        val style = BarIconStyle.entries[index]
        IconChoice(style.label(isZh), selected == style, onSelect = {
            update { before ->
                val next = if (kind == null || item == null) BarIconPreferences(style)
                    else before.icons.withStyle(kind, item.id, style)
                before.copy(icons = next)
            }
        }) {
            if (kind == null || item == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    TrayNetworkGlyph(sampleNetwork, style, 21.dp)
                    BarNotificationIcon(style, OpalPalette.TextPrimary, 21.dp)
                    BarActionIcon(checkNotNull(dockActionGlyph(BarComponentId.APPS)), style, OpalPalette.TextPrimary, 21.dp)
                }
            } else {
                SampleIcon(kind, item.id, style, 25.dp)
            }
        }
    }
    DexSettingsDivider()
    val batteryStyle = icons.style(BarKind.TOP, "battery")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OpalText(packText("ui.bar_icon_style_editor.battery.339111ce", "Battery", "电量显示", isZh), Modifier.weight(1f), fontSize = 12.sp)
        // Independent of the chosen preview state, inside/outside must survive changing icon sets.
        TopBarBattery(14, false, appearance.battery, batteryStyle)
        Spacer(Modifier.width(12.dp))
        TopBarBattery(87, true, appearance.battery, batteryStyle)
    }
    if (item?.id == "battery" && appearance.battery == BatteryDisplay.PERCENT) {
        OpalText(packText("ui.bar_icon_style_editor.text_only_is_on_choose.97840ed7", "Text only is on. Choose an icon layout below to show the battery.", "当前只显示文字，选择下方任一图标布局即可显示电池。", isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
    ChoiceGrid(68.dp) { index ->
        val option = BatteryDisplay.entries[index]
        val label = listOf(packText("ui.bar_icon_style_editor.text.24f2873b", "Text", "纯文字", isZh), packText("ui.bar_icon_style_editor.icon.d0c93944", "Icon", "仅图标", isZh), packText("ui.bar_icon_style_editor.inside.5c3b8176", "Inside", "电池内", isZh), packText("ui.bar_icon_style_editor.outside.8503c050", "Outside", "电池外", isZh))
        IconChoice(label[index], option == appearance.battery, onSelect = {
            update { it.copy(battery = option) }
        }) {
            TopBarBattery(76, false, option, batteryStyle)
        }
    }
}

@Composable
private fun SampleIcon(kind: BarKind, id: String, style: BarIconStyle, size: Dp) {
    val tint = OpalPalette.TextPrimary
    when {
        kind == BarKind.DOCK -> BarActionIcon(checkNotNull(dockActionGlyph(id)), style, tint, size)
        id == "wifi" -> TrayNetworkGlyph(sampleNetwork, style, size)
        id == "battery" -> TopBarBattery(76, false, BatteryDisplay.ICON, style)
        else -> TopActionIcon(id, style, tint, size)
    }
}

@Composable
private fun ComponentPicker(
    kind: BarKind,
    icons: BarIconPreferences,
    selected: BarComponent,
    isZh: Boolean,
    onSelect: (BarComponent) -> Unit,
) {
    val items = if (kind == BarKind.TOP) topItems else dockItems
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val columns = (maxWidth / 46.dp).toInt().coerceIn(1, items.size)
        // Balance rows instead of leaving the last control stranded on its own.
        val rows = (items.size + columns - 1) / columns
        val count = (items.size + rows - 1) / rows
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            items.chunked(count).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
                    line.forEach { component ->
                        val active = selected == component
                        val style = icons.style(kind, component.id)
                        val label = component.label(isZh) + ", " + style.label(isZh)
                        val shape = RoundedCornerShape(12.dp)
                        Box(
                            Modifier.weight(1f).height(44.dp).clip(shape)
                                .background(if (active) OpalPalette.ChipActiveFill else Color.Transparent)
                                .border(1.dp, if (active) OpalPalette.AccentBlue else Color.Transparent, shape)
                                .semantics { contentDescription = label }
                                .selectable(active, role = Role.Tab, onClick = { onSelect(component) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.clearAndSetSemantics {}) {
                                SampleIcon(kind, component.id, style, 20.dp)
                            }
                            if (style != icons.preset) {
                                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).size(9.dp, 2.dp)
                                    .background(OpalPalette.AccentBlue, RoundedCornerShape(1.dp)))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceGrid(minimum: Dp, draw: @Composable RowScope.(Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val cell = minimum * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            maxWidth >= cell * 4 -> 4
            maxWidth >= cell * 2 -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (0 until 4).chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    line.forEach { draw(it) }
                }
            }
        }
    }
}

@Composable
private fun RowScope.IconChoice(
    title: String,
    active: Boolean,
    onSelect: () -> Unit,
    preview: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.weight(1f).clip(shape)
            .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
            .border(if (active) 1.4.dp else .65.dp, if (active) OpalPalette.AccentBlue else OpalPalette.BorderHairline, shape)
            .selectable(active, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.height(26.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { preview() }
        OpalText(title, fontSize = 11.5.sp, color = if (active) OpalPalette.TextPrimary else OpalPalette.TextSecondary,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
    }
}
