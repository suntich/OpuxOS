package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.ui.packText

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.prefs.StagePreviewMode

private enum class GroupEditorPage { ACTIONS, RENAME, REMOVE }

/** Manage current and parked groups from one anchored menu. The destructive action
 * has its own explicit confirmation; no click here is a window close. */
@Composable
internal fun StageGroupEditor(group: StageTaskGroup, zh: Boolean, appCount: Int, busy: Boolean,
    active: Boolean, canMerge: Boolean, afterRemoval: String?, width: Dp, maxHeight: Dp,
    onRename: (String) -> Unit, onMerge: () -> Unit, onSave: () -> Unit, onRemove: () -> Unit,
    onResume: (() -> Unit)?, onPreviewMode: (StagePreviewMode) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    fun label(chinese: String, english: String) = if (zh) chinese else english
    var page by remember(group, afterRemoval, active) { mutableStateOf(GroupEditorPage.ACTIONS) }
    val scroll = rememberScrollState()
    LaunchedEffect(page) { scroll.scrollTo(0) }
    val title = when (page) {
        GroupEditorPage.ACTIONS -> group.name
        GroupEditorPage.RENAME -> label("重命名任务组", "Rename group")
        GroupEditorPage.REMOVE -> label("移除任务组？", "Remove group?")
    }
    val subtitle = when {
        page != GroupEditorPage.ACTIONS -> group.name
        active -> label("当前任务组 · $appCount 个应用", "Current group · $appCount apps")
        else -> label("任务组 · $appCount 个应用", "Task group · $appCount apps")
    }
    Column(modifier.width(width).heightIn(max = maxHeight)
        .desktopPanelEntrance(travelDp = 4f)
        .desktopMenuGlass(OpalShapes.panel, elevation = 16.dp, overWindow = true)
        .pointerInput(Unit) { detectTapGestures {} }
        .desktopVerticalScroll(scroll).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(40.dp).clip(OpalShapes.control)
                .background(OpalPalette.AccentBlue.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                OpalGlyphIcon(ChromeGlyph.STAGE_MANAGER, size = 22.dp, tint = OpalPalette.AccentBlue)
            }
            Column(Modifier.weight(1f)) {
                OpalText(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                OpalText(subtitle, fontSize = 11.sp, color = OpalPalette.TextSecondary, maxLines = 2)
            }
            Box(Modifier.size(40.dp).clip(OpalShapes.control)
                .semantics { contentDescription = label("关闭菜单", "Close menu") }
                .desktopMotionClick(onClick = onDismiss), contentAlignment = Alignment.Center) {
                OpalGlyphIcon(ChromeGlyph.CLOSE, size = 17.dp, tint = OpalPalette.TextSecondary)
            }
        }
        when (page) {
            GroupEditorPage.ACTIONS -> {
                if (onResume != null) StageEditorAction(ChromeGlyph.RESTORE, label("恢复此组", "Resume group"),
                    null, !busy, onClick = onResume)
                StageEditorAction(ChromeGlyph.RENAME, label("重命名", "Rename"), null, !busy) { page = GroupEditorPage.RENAME }
                if (!active) StageEditorAction(ChromeGlyph.STAGE_MANAGER, label("合并到当前任务组", "Merge into current group"),
                    if (canMerge) null else label("存在重复应用", "Duplicate apps"), !busy && canMerge, onClick = onMerge)
                StageEditorAction(ChromeGlyph.TILE_LEFT, label("保存为布局预设", "Save layout preset"),
                    null, !busy && group.hasMembers, onClick = onSave)
                OpalText(label("预览刷新", "Preview refresh"), fontSize = 12.sp, color = OpalPalette.TextSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp))
                OpalSegmentedRow(options = if (zh) listOf("自动", "优先实时", "仅快照") else listOf("Auto", "Prefer live", "Snapshot"),
                    selectedIndex = group.previewMode.ordinal,
                    onSelect = { if (!busy) onPreviewMode(StagePreviewMode.entries[it]) })
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(.5.dp).background(OpalPalette.DividerColor))
                StageEditorAction(ChromeGlyph.TRASH, label("移除任务组", "Remove group"),
                    if (afterRemoval == null) label("至少保留一个任务组", "Keep at least one group")
                    else label("保留运行中的应用", "Keep running apps open"),
                    !busy && afterRemoval != null, danger = true) { page = GroupEditorPage.REMOVE }
            }
            GroupEditorPage.RENAME -> {
                var draft by remember(group) { mutableStateOf(group.name) }
                OpalTextInput(value = draft, onValueChange = { draft = it.take(60) },
                    placeholder = label("输入名称", "Enter a name"), modifier = Modifier.fillMaxWidth())
                val name = draft.trim()
                StageGroupButtons(zh, label("保存", "Save"), !busy && name.isNotEmpty() && name != group.name,
                    danger = false, onCancel = { page = GroupEditorPage.ACTIONS }, onConfirm = { onRename(name) })
            }
            GroupEditorPage.REMOVE -> {
                val target = if (active) label("将切换到「$afterRemoval」。", "Switch to “$afterRemoval”. ") else ""
                OpalText(target + label("只移除本次工作区里的分组。已打开的应用保留在后台，已保存的布局预设不变。",
                    "Only the grouping in this workspace is removed. Open apps stay in the background. Saved presets are unchanged."),
                    fontSize = 13.sp, color = OpalPalette.TextSecondary, modifier = Modifier.padding(8.dp))
                StageGroupButtons(zh, label("移除", "Remove"), !busy && afterRemoval != null, danger = true,
                    onCancel = { page = GroupEditorPage.ACTIONS }, onConfirm = onRemove)
            }
        }
    }
}

@Composable
private fun StageGroupButtons(zh: Boolean, label: String, enabled: Boolean, danger: Boolean,
    onCancel: () -> Unit, onConfirm: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalButton(packText("ui.stage_group_editor.cancel.ef0160a9", "Cancel", "取消", zh), onCancel, Modifier.weight(1f).heightIn(min = 44.dp), filled = false)
        OpalButton(label, onConfirm, Modifier.weight(1f).heightIn(min = 44.dp), enabled = enabled,
            accent = if (danger) OpalPalette.AccentDanger else OpalPalette.AccentBlue)
    }
}

@Composable
private fun StageEditorAction(glyph: ChromeGlyph, title: String, detail: String?, enabled: Boolean,
    danger: Boolean = false, onClick: () -> Unit) {
    val tint = when {
        !enabled -> OpalPalette.TextMuted
        danger -> OpalPalette.AccentDanger
        else -> OpalPalette.TextPrimary
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(OpalShapes.control)
        .desktopMotionClick(enabled, onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OpalGlyphIcon(glyph, size = 19.dp, tint = tint)
        Column(Modifier.weight(1f)) {
            OpalText(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tint)
            if (detail != null) OpalText(detail, fontSize = 11.sp, color = OpalPalette.TextSecondary)
        }
    }
}
