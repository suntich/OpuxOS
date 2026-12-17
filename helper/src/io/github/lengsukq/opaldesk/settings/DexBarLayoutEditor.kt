package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.bar.*
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyleStore
import io.github.lengsukq.opaldesk.prefs.currentWindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.currentWorkspaceSlotAppearance
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.ui.*

@Composable
internal fun DexBarLayoutEditor(isZh: Boolean) {
    val ctx = LocalContext.current
    val saved by BarLayoutStore.observe(ctx).collectAsState()
    val swapped by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()
    val pins by AppPrefs.dockPinnedFlow.collectAsState()
    var kind by remember { mutableStateOf(BarKind.TOP) }
    fun defaults(target: BarKind): BarLayout = BarComponentRegistry.default(target, swapped)
    val layout = saved[kind] ?: defaults(kind)
    val appLabels by produceState(emptyMap<String, String>(), kind, pins) {
        value = if (kind == BarKind.DOCK) AppCatalogRepository.loadLaunchableApps(ctx).associate { it.appKey to it.label } else emptyMap()
    }
    val registry = BarComponentRegistry.items(kind) + if (kind == BarKind.DOCK) pins.distinct().map { key ->
        val label = appLabels[key] ?: key
        BarComponent(BarComponentRegistry.dockAppId(key), label, label)
    } else emptyList()
    var libraryQuery by remember(kind) { mutableStateOf("") }
    fun label(id: String) = registry.firstOrNull { it.id == id }?.label(isZh) ?: id
    var picked by remember { mutableStateOf<String?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragPoint by remember { mutableStateOf(Offset.Zero) }
    val rowBounds = remember(kind) { mutableMapOf<String, Rect>() }
    val handleOrigins = remember(kind) { mutableMapOf<String, Offset>() }
    val zoneBounds = remember(kind) { mutableMapOf<BarRegion, Rect>() }
    val currentKind by rememberUpdatedState(kind)
    val currentSwapped by rememberUpdatedState(swapped)
    fun currentLayout(target: BarKind): BarLayout = BarLayoutStore.observe(ctx).value[target]
        ?: BarComponentRegistry.default(target, currentSwapped)
    fun saveFailed() {
        Toast.makeText(ctx, packText("ui.dex_bar_layout_editor.save_failed.de15b80a", "Save failed", "保存失败", isZh), Toast.LENGTH_SHORT).show()
    }
    fun change(target: BarKind = currentKind, transform: (BarLayout) -> BarLayout) {
        val before = currentLayout(target)
        val after = BarComponentRegistry.sanitize(target, transform(before))
        if (before == after) return
        if (!BarLayoutStore.save(ctx, target, after)) saveFailed()
    }
    fun selectKind(next: BarKind) {
        kind = next; picked = null; dragging = null
    }
    val searchTarget = LocalSettingSearchTarget.current
    LaunchedEffect(searchTarget) {
        when (searchTarget?.id) {
            SettingId.DOCK_SEARCH, SettingId.DOCK_SETTINGS -> {
                selectKind(BarKind.DOCK)
                libraryQuery = ""
            }
            else -> Unit
        }
    }
    fun dockAnchor(id: String): SettingId? = if (kind != BarKind.DOCK) null else when (id) {
        BarComponentId.SEARCH -> SettingId.DOCK_SEARCH
        BarComponentId.SETTINGS -> SettingId.DOCK_SETTINGS
        else -> null
    }
    fun drop(id: String, point: Offset) {
        val zone = BarRegion.entries.firstOrNull { zoneBounds[it]?.contains(point) == true } ?: return
        change { current ->
            val others = current.zone(zone).items.filterNot { it.id == id }
            val index = others.indexOfFirst { item -> rowBounds[item.id]?.center?.y?.let { point.y < it } == true }
            current.move(id, zone, if (index < 0) others.size else index)
        }
    }
    DexSettingsGroupCard(
        settingId = SettingId.BAR_LAYOUT, title = SettingId.BAR_LAYOUT.title(isZh),
        subtitle = packText("ui.dex_bar_layout_editor.menu_bar_window_controls_and.1b9cdd44", "Menu bar, window controls and Dock. Drag to reorder live.", "顶栏、窗口栏与 Dock · 拖动排序，即时生效。", isZh),
    ) {
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_bar_layout_editor.menu_bar.6c057a3f", "Menu bar", "桌面顶栏", isZh), packText("ui.dex_bar_layout_editor.window.7fd043cd", "Window", "窗口栏", isZh), packText("ui.dex_bar_layout_editor.dock.774d7284", "Dock", "Dock", isZh)),
            selectedIndex = kind.ordinal,
            onSelect = { selectKind(BarKind.entries[it]) },
        )
        if (kind == BarKind.WINDOW) {
            val style = currentWindowChromeStyle()
            OpalText(stringResource(R.string.window_chrome_style), fontSize = 12.sp)
            OpalSegmentedRow(
                options = listOf(stringResource(R.string.window_chrome_standard), stringResource(R.string.window_chrome_minimal)),
                selectedIndex = style.ordinal,
                onSelect = {
                    if (!WindowChromeStyleStore.setCurrentStyle(ctx, WindowChromeStyle.entries[it])) saveFailed()
                },
            )
            OpalText(stringResource(R.string.window_chrome_slot_scope), fontSize = 11.sp, color = OpalPalette.TextSecondary)
            if (style == WindowChromeStyle.MINIMAL) {
                OpalText(stringResource(R.string.window_minimal_gestures_v2), fontSize = 11.sp, color = OpalPalette.TextSecondary)
                return@DexSettingsGroupCard
            }
        }
        DexSettingsActionRow(
            title = if (isZh) "恢复默认布局" else "Restore default layout",
            subtitle = if (isZh) "仅恢复当前工具栏的组件与排列" else "Reset components and ordering of the selected toolbar only",
            actionLabel = if (isZh) "恢复默认" else "Reset",
            onClick = {
                if (BarLayoutStore.reset(ctx, kind)) {
                    picked = null
                    dragging = null
                } else saveFailed()
            },
        )
        if (kind == BarKind.WINDOW) {
            OpalText(packText("ui.dex_bar_layout_editor.you_can_hide_controls_but.f85a0139", "You can hide controls but keep window dragging and recovery.", "可隐藏普通组件；保留窗口拖动区域与恢复操作。", isZh), fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth().background(OpalPalette.ChipFill, RoundedCornerShape(8.dp)).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            BarRegion.entries.forEach { region ->
                val values = layout.visibleItems(region)
                OpalText(values.joinToString(" · ") { label(it) }.ifEmpty { "—" }, modifier = Modifier.weight(1f),
                    fontSize = 10.sp, maxLines = 2, color = OpalPalette.TextSecondary)
            }
        }
        if (BarComponentRegistry.requiresRecovery(kind, layout)) {
            OpalText(packText("ui.dex_bar_layout_editor.essential_actions_remain_available_t.3a173656", "Essential actions remain available through a recovery control.", "必要操作将保留在备用入口中。", isZh), fontSize = 11.sp, color = OpalPalette.AccentAmber)
        }
        BarRegion.entries.forEach { region ->
            val zone = layout.zone(region)
            Column(Modifier.fillMaxWidth().onGloballyPositioned { zoneBounds[region] = it.boundsInRoot() }
                .border(1.dp, if (dragging != null && zoneBounds[region]?.contains(dragPoint) == true) OpalPalette.AccentBlue else OpalPalette.BorderHairline, RoundedCornerShape(8.dp))
                .padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val regionLabel = if (isZh) listOf("左侧 / 上方","中间","右侧 / 下方")[region.ordinal] else listOf("Left / top","Center","Right / bottom")[region.ordinal]
                OpalSwitchRow(regionLabel, "", zone.visible, onCheckedChange = { v -> change { it.changeZone(region) { z -> z.copy(visible = v) } } })
                zone.items.forEachIndexed { index, item ->
                    key(item.id) {
                        Row(Modifier.fillMaxWidth().settingSearchHighlight(dockAnchor(item.id)).onGloballyPositioned { rowBounds[item.id] = it.boundsInRoot() }
                            .background(if (dragging == item.id || picked == item.id) OpalPalette.ChipActiveFill else OpalPalette.ChipFill, RoundedCornerShape(6.dp)).padding(3.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(28.dp).onGloballyPositioned { handleOrigins[item.id] = it.localToRoot(Offset.Zero) }.pointerInput(item.id, currentKind) {
                                detectDragGestures(onDragStart = { offset ->
                                    dragging = item.id
                                    dragPoint = (handleOrigins[item.id] ?: rowBounds[item.id]?.topLeft ?: Offset.Zero) + offset
                                }, onDrag = { change, amount -> change.consume(); dragPoint += amount },
                                    onDragEnd = { drop(item.id, dragPoint); dragging = null },
                                    onDragCancel = { dragging = null })
                            }, contentAlignment = Alignment.Center) { OpalText("≡", fontSize = 17.sp) }
                            OpalText(label(item.id), modifier = Modifier.weight(1f), maxLines = 1, fontSize = 12.sp,
                                color = if (item.visible && zone.visible) OpalPalette.TextPrimary else OpalPalette.TextMuted)
                            OpalButton(if (item.visible) (packText("ui.dex_bar_layout_editor.hide.9fe3558c", "Hide", "隐藏", isZh)) else (packText("ui.dex_bar_layout_editor.show.71da5231", "Show", "显示", isZh)),
                                onClick = { change { it.setItemVisible(item.id, !item.visible) } }, compact = true, filled = false)
                            OpalButton("↑", onClick = { change { it.move(item.id, region, index-1) } }, enabled = index > 0, compact = true, filled = false)
                            OpalButton("↓", onClick = { change { it.move(item.id, region, index+1) } }, enabled = index < zone.items.lastIndex, compact = true, filled = false)
                            OpalButton("−", onClick = { change { it.remove(item.id) }; rowBounds.remove(item.id) }, compact = true, filled = false)
                        }
                    }
                }
                OpalButton(packText("ui.dex_bar_layout_editor.add_move_here.c78d838c", "Add / move here", "添加 / 移到此处", isZh), enabled = picked != null,
                    onClick = { picked?.let { id -> change { it.move(id, region, it.zone(region).items.size) } }; picked = null },
                    compact = true, filled = false)
            }
        }
        OpalText(packText("ui.dex_bar_layout_editor.component_library_select_then_add.52eac182", "Component library (select, then add to a region)", "组件库（选择后添加到指定区域）", isZh), fontSize = 12.sp)
        if (kind == BarKind.DOCK) {
            OpalText(packText("ui.dex_bar_layout_editor.place_pinned_apps_individually_in.43202301", "Place pinned apps individually in any region; removing a placement returns it to the app group.", "固定应用可单独放入任意区域；移除后回到应用组。", isZh), fontSize = 11.sp, color = OpalPalette.TextSecondary)
            BasicTextField(libraryQuery, { libraryQuery = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().background(OpalPalette.ChipFill, RoundedCornerShape(6.dp)).padding(8.dp),
                textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 13.sp),
                cursorBrush = SolidColor(OpalPalette.AccentBlue),
                decorationBox = { inner ->
                    Box { if (libraryQuery.isEmpty()) OpalText(packText("ui.dex_bar_layout_editor.search_pinned_apps_or_components.2520da72", "Search pinned apps or components", "搜索固定应用或组件", isZh), fontSize = 12.sp, color = OpalPalette.TextMuted); inner() }
                })
        }
        registry.filter { libraryQuery.isBlank() || it.label(isZh).contains(libraryQuery, ignoreCase = true) || it.id.contains(libraryQuery, ignoreCase = true) }.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                pair.forEach { item ->
                    val anchor = dockAnchor(item.id)?.takeUnless {
                        BarRegion.entries.any { region -> layout.zone(region).items.any { it.id == item.id } }
                    }
                    OpalButton(item.label(isZh), modifier = Modifier.weight(1f).settingSearchHighlight(anchor),
                        filled = picked == item.id, compact = true, onClick = { picked = item.id })
                }
            }
        }
    }
}

@Composable
internal fun DexTopBarAppearanceSettings(isZh: Boolean) {
    val ctx = LocalContext.current
    val appearance by TopBarAppearanceStore.observe(ctx).collectAsState()
    DexSettingsGroupCard(
        title = SettingId.BAR_APPEARANCE.title(isZh), settingId = SettingId.BAR_APPEARANCE,
        subtitle = packText("ui.dex_bar_layout_editor.change_icons_the_menu_title.8d9b9833", "Change icons, the menu title and clock format", "替换图标、编辑菜单标题和时钟格式", isZh),
    ) {
        val currentSlotAppearance = currentWorkspaceSlotAppearance()
        val appearanceSaveFailed = stringResource(R.string.window_chrome_save_failed)
        SlotIconOptions(currentSlotAppearance.barIcons) { style ->
            if (!WindowChromeStyleStore.updateAppearance(ctx) { it.copy(barIcons = style) })
                Toast.makeText(ctx, appearanceSaveFailed, Toast.LENGTH_SHORT).show()
        }
        OpalText(stringResource(R.string.window_chrome_slot_icons_hint), fontSize = 11.sp, color = OpalPalette.TextSecondary)
        if (currentSlotAppearance.barIcons == null) BarIconStyleEditor(appearance, isZh) { change ->
            if (!TopBarAppearanceStore.update(ctx, change)) {
                Toast.makeText(ctx, packText("ui.dex_bar_layout_editor.save_failed.de15b80a", "Save failed", "保存失败", isZh), Toast.LENGTH_SHORT).show()
            }
        }
        DexSettingsDivider()
        OpalText(packText("ui.dex_bar_layout_editor.menu_title_empty_for_icon.f4be26f9", "Menu title (empty for icon only)", "菜单标题（留空仅显示图标）", isZh), fontSize = 12.sp)
        BasicTextField(value = appearance.title,
            onValueChange = { value -> TopBarAppearanceStore.update(ctx) { it.copy(title = value) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().background(OpalPalette.ChipFill, RoundedCornerShape(6.dp)).padding(8.dp),
            textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 13.sp),
            cursorBrush = SolidColor(OpalPalette.AccentBlue))
        OpalText(packText("ui.dex_bar_layout_editor.time_format.d38448ab", "Time format", "时间格式", isZh), fontSize = 12.sp)
        OpalSegmentedRow(listOf(packText("ui.dex_bar_layout_editor.default.fb40f5c4", "Default", "默认", isZh), packText("ui.dex_bar_layout_editor.system.a633f2b9", "System", "系统", isZh), packText("ui.dex_bar_layout_editor.24_hour.3bcebad8", "24-hour", "24 小时", isZh), packText("ui.dex_bar_layout_editor.12_hour.93ebf348", "12-hour", "12 小时", isZh)),
            appearance.clock.ordinal, onSelect = { i -> TopBarAppearanceStore.update(ctx) { it.copy(clock = ClockDisplay.entries[i]) } })
        OpalSwitchRow(packText("ui.dex_bar_layout_editor.show_date.6933698b", "Show date", "显示日期", isZh), "", appearance.showDate, onCheckedChange = { v -> TopBarAppearanceStore.update(ctx) { it.copy(showDate = v) } })
        OpalSwitchRow(packText("ui.dex_bar_layout_editor.show_weekday.36f597a0", "Show weekday", "显示星期", isZh), "", appearance.showWeekday, onCheckedChange = { v -> TopBarAppearanceStore.update(ctx) { it.copy(showWeekday = v) } })
        OpalSwitchRow(packText("ui.dex_bar_layout_editor.show_seconds.3ff0623d", "Show seconds", "显示秒数", isZh), "", appearance.showSeconds, onCheckedChange = { v -> TopBarAppearanceStore.update(ctx) { it.copy(showSeconds = v) } })
    }
}
