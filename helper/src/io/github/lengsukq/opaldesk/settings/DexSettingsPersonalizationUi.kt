package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.*

@Composable
internal fun DexSettingsQuickLinks(
    personalization: DexSettingsPersonalization, isZh: Boolean, connected: Boolean,
    onEdit: () -> Unit, onOpen: (SettingId) -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(OpalShapes.card).background(OpalPalette.GlassSurface)
        .padding(horizontal = 6.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 3.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OpalText(packText("ui.dex_settings_personalization_ui.quick_links.6346cdc2", "Quick links", "快捷功能", isZh), Modifier.weight(1f),
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OpalPalette.TextSecondary)
            OpalButton(packText("ui.dex_settings_personalization_ui.customize.205be10c", "Customize", "自定义", isZh), onEdit, compact = true, filled = false)
        }
        if (personalization.shortcuts.isEmpty()) OpalText(
            packText("ui.dex_settings_personalization_ui.add_links_to_frequently_used.1fb94966", "Add links to frequently used settings", "添加常用设置入口", isZh),
            color = OpalPalette.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(6.dp),
        )
        personalization.shortcuts.forEach { entry ->
            key(entry) {
                val available = entry.available(connected)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(OpalShapes.compact)
                        .clickable(enabled = available) { onOpen(entry) }.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    val meta = entry.category.meta()
                    DexSettingsCategoryIconBadge(meta.glyph, meta.badgeColor, 20.dp)
                    OpalText(entry.title(isZh), Modifier.weight(1f), fontSize = 11.5.sp, maxLines = 2,
                        color = if (available) OpalPalette.TextPrimary else OpalPalette.TextMuted)
                    if (available) OpalText("›", fontSize = 13.sp, color = OpalPalette.AccentBlue)
                }
            }
        }
    }
}

private enum class PersonalizationPage { QUICK_LINKS, ORDER, ADD }

@Composable
internal fun DexSettingsPersonalizationEditor(
    value: DexSettingsPersonalization, isZh: Boolean, connected: Boolean,
    onChange: (DexSettingsPersonalization) -> Unit, onDone: () -> Unit,
) {
    var page by remember { mutableStateOf(PersonalizationPage.QUICK_LINKS) }
    var addQuery by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    var viewport by remember { mutableStateOf<Rect?>(null) }
    val reorderKeys = when (page) {
        PersonalizationPage.QUICK_LINKS -> value.shortcuts.map { it.name }
        PersonalizationPage.ORDER -> value.categories.map { it.name }
        PersonalizationPage.ADD -> emptyList()
    }
    val reorder = remember(page, reorderKeys) { DexSettingsReorderState(reorderKeys) }
    val drop by remember(reorder) { derivedStateOf { reorder.candidate() } }
    DexSettingsDragAutoScroll(reorder, scroll, viewport)
    LaunchedEffect(page, addQuery) { scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalText(packText("ui.dex_settings_personalization_ui.customize_settings.aedfe37e", "Customize settings", "自定义设置", isZh), Modifier.weight(1f),
                fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            OpalButton(packText("ui.dex_settings_personalization_ui.done.4947da92", "Done", "完成", isZh), onDone, compact = true)
        }
        if (page == PersonalizationPage.ADD) {
            OpalButton(packText("ui.dex_settings_personalization_ui.quick_links.56ebd896", "← Quick links", "← 快捷功能", isZh),
                { page = PersonalizationPage.QUICK_LINKS }, compact = true, filled = false)
            SettingsSearchField(addQuery, { addQuery = it }, isZh)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OpalButton(packText("ui.dex_settings_personalization_ui.quick_links.6346cdc2", "Quick links", "快捷功能", isZh), { page = PersonalizationPage.QUICK_LINKS },
                    Modifier.weight(1f), compact = true, filled = page == PersonalizationPage.QUICK_LINKS)
                OpalButton(packText("ui.dex_settings_personalization_ui.category_order.b4844aef", "Category order", "分类排序", isZh), { page = PersonalizationPage.ORDER },
                    Modifier.weight(1f), compact = true, filled = page == PersonalizationPage.ORDER)
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { viewport = it.boundsInRoot() }
            .desktopVerticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (page) {
                PersonalizationPage.QUICK_LINKS -> DexSettingsGroupCard(
                    title = packText("ui.dex_settings_personalization_ui.quick_links_arg1_arg2.2e458d24", "Quick links · {arg1}/{arg2}", "常用设置 · {arg1}/{arg2}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(value.shortcuts.size), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(DexSettingsPersonalizationPolicy.MAX_SHORTCUTS))),
                    subtitle = packText("ui.dex_settings_personalization_ui.drag_the_handle_or_use.ac85d885", "Drag the handle or use arrows to reorder. Quick links only open settings.", "拖动手柄或用箭头调整顺序。快捷功能只定位到设置项。", isZh),
                ) {
                    OpalButton(packText("ui.dex_settings_personalization_ui.add_link.a14f2a37", "+ Add link", "＋ 添加功能", isZh),
                        { addQuery = ""; page = PersonalizationPage.ADD },
                        enabled = value.shortcuts.size < DexSettingsPersonalizationPolicy.MAX_SHORTCUTS, compact = true)
                    if (value.shortcuts.isEmpty()) OpalText(
                        packText("ui.dex_settings_personalization_ui.no_quick_links_yet.b020a9d2", "No quick links yet", "还没有快捷功能", isZh),
                        color = OpalPalette.TextMuted, fontSize = 12.sp,
                    )
                    value.shortcuts.forEachIndexed { index, id -> key(id) {
                        PersonalizationOrderRow(
                            id = id.name, index = index, title = id.title(isZh), subtitle = id.category.displayTitle(isZh), isZh = isZh,
                            reorder = reorder, viewport = viewport, drop = drop, canDrag = value.shortcuts.size > 1,
                            onDrop = { from, to -> onChange(value.reorderShortcuts(from, to)) },
                            canMoveUp = index > 0, canMoveDown = index < value.shortcuts.lastIndex,
                            onMove = { onChange(value.moveShortcut(index, it)) },
                            onRemove = { onChange(value.unpin(id)) },
                        )
                    } }
                    OpalButton(if (isZh) "恢复默认快捷功能" else "Reset quick links",
                        { onChange(value.copy(shortcuts = DexSettingsPersonalizationPolicy.defaultShortcuts)) },
                        enabled = value.shortcuts != DexSettingsPersonalizationPolicy.defaultShortcuts,
                        compact = true, filled = false)
                }
                PersonalizationPage.ORDER -> DexSettingsGroupCard(
                    title = packText("ui.dex_settings_personalization_ui.category_order.b4844aef", "Category order", "分类显示顺序", isZh),
                    subtitle = packText("ui.dex_settings_personalization_ui.drag_the_handle_or_use.a4b23594", "Drag the handle or use arrows. A custom order uses one list; search is unchanged.", "拖动手柄或用箭头调整分类。自定义顺序时以一张列表显示，不影响搜索。", isZh),
                ) {
                    value.categories.forEachIndexed { index, category -> key(category) {
                        PersonalizationOrderRow(
                            id = category.name, index = index, title = category.displayTitle(isZh), subtitle = null, isZh = isZh,
                            reorder = reorder, viewport = viewport, drop = drop, canDrag = value.categories.size > 1,
                            onDrop = { from, to -> onChange(value.reorderCategories(from, to)) },
                            canMoveUp = index > 0, canMoveDown = index < value.categories.lastIndex,
                            onMove = { onChange(value.moveCategory(index, it)) },
                        )
                    } }
                    OpalButton(if (isZh) "恢复默认排序" else "Reset order",
                        { onChange(value.copy(categories = DexSettingsPersonalizationPolicy.defaultCategories)) },
                        enabled = value.categories != DexSettingsPersonalizationPolicy.defaultCategories,
                        compact = true, filled = false)
                }
                PersonalizationPage.ADD -> {
                    val options = DexSettingsPersonalizationPolicy.availableToPin(value, addQuery, connected)
                    if (options.isEmpty()) OpalText(packText("ui.dex_settings_personalization_ui.no_matching_links_to_add.8ec6f26b", "No matching links to add", "没有可添加的匹配项", isZh),
                        color = OpalPalette.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                    options.forEach { id -> key(id) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(OpalShapes.compact)
                            .background(OpalPalette.GlassSurface).clickable(enabled = value.shortcuts.size < DexSettingsPersonalizationPolicy.MAX_SHORTCUTS) {
                                onChange(value.pin(id))
                                if (value.shortcuts.size + 1 >= DexSettingsPersonalizationPolicy.MAX_SHORTCUTS)
                                    page = PersonalizationPage.QUICK_LINKS
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val meta = id.category.meta()
                            DexSettingsCategoryIconBadge(meta.glyph, meta.badgeColor, 24.dp)
                            Column(Modifier.weight(1f)) {
                                OpalText(id.title(isZh), fontSize = 13.sp, maxLines = 2)
                                OpalText(meta.title(isZh), color = OpalPalette.TextMuted, fontSize = 10.sp, maxLines = 1)
                            }
                            OpalText("+", color = OpalPalette.AccentBlue, fontSize = 18.sp)
                        }
                    } }
                }
            }
        }
    }
}

@Composable
private fun PersonalizationOrderRow(
    id: String, index: Int, title: String, subtitle: String?, isZh: Boolean, canMoveUp: Boolean, canMoveDown: Boolean,
    reorder: DexSettingsReorderState, viewport: Rect?, drop: Pair<Int, Int>?, canDrag: Boolean,
    onDrop: (Int, Int) -> Unit, onMove: (Int) -> Unit, onRemove: (() -> Unit)? = null,
) {
    val selected = reorder.drag?.key == id
    val actionsEnabled = reorder.drag == null
    val titleContent: @Composable () -> Unit = {
        OpalText(title, fontSize = 12.5.sp, maxLines = 2)
        if (subtitle != null) OpalText(subtitle, color = OpalPalette.TextMuted, fontSize = 10.sp, maxLines = 1)
    }
    val actions: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            PersonalizationOrderButton("↑", packText("ui.dex_settings_personalization_ui.move_up_arg1.db101a99", "Move up: {arg1}", "上移：{arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(title))), canMoveUp && actionsEnabled) { onMove(-1) }
            PersonalizationOrderButton("↓", packText("ui.dex_settings_personalization_ui.move_down_arg1.afecb0fb", "Move down: {arg1}", "下移：{arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(title))), canMoveDown && actionsEnabled) { onMove(1) }
            if (onRemove != null)
                PersonalizationOrderButton("−", if (isZh) "移除：$title" else "Remove: $title", actionsEnabled, onRemove)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().onGloballyPositioned { reorder.measure(id, it) }
        .clip(OpalShapes.compact).background(if (selected) OpalPalette.ChipActiveFill else androidx.compose.ui.graphics.Color.Transparent)) {
        val narrow = maxWidth < 280.dp && onRemove != null
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            DexSettingsReorderHandle(id, packText("ui.dex_settings_personalization_ui.drag_to_reorder_arg1.276088bb", "Drag to reorder: {arg1}", "拖动排序：{arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(title))),
                canDrag, reorder, viewport, onDrop)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                titleContent()
                if (narrow) actions()
            }
            if (!narrow) actions()
        }
        if (drop != null && drop.second == index) {
            Box(Modifier.align(if (drop.first < drop.second) Alignment.BottomCenter else Alignment.TopCenter)
                .fillMaxWidth().height(2.dp).background(OpalPalette.AccentBlue))
        }
    }
}

@Composable
private fun PersonalizationOrderButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(OpalShapes.compact).background(OpalPalette.ChipFill)
        .semantics { contentDescription = description }.clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center) {
        OpalText(label, color = if (enabled) OpalPalette.TextPrimary else OpalPalette.TextMuted, fontSize = 16.sp)
    }
}
