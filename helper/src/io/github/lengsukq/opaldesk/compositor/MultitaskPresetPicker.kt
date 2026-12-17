package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.ui.*

private data class LayoutDraft(val id: String?, val name: String, val grid: MultitaskGrid)

@Composable
internal fun MultitaskPresetPicker(
    ui: WorkspaceUiState, layout: MultitaskLayout, presetLabels: Map<MultitaskPreset, Int>,
    availablePresets: List<MultitaskPreset>, onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val zh = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "zh"
    fun label(cn: String, en: String) = if (zh) cn else en
    val slot by ProfileConfigStore.stateFlow.collectAsState()
    val book = slot.workingConfig.multitaskLayouts
    var draft by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf<LayoutDraft?>(null) }
    var deleting by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf<MultitaskNamedLayout?>(null) }
    var error by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf(false) }
    var candidateKey by remember(slot.activeSlotId, slot.loadRevision) { mutableStateOf<String?>(null) }
    val density = LocalDensity.current.density
    val viewport = remember(layout, density, ui.windowTopInsetDp) { layout.presetViewport(density, ui.windowTopInsetDp) }
    val choices = remember(viewport, book, availablePresets, ui.multitask.requestedKey) {
        val builtins = (availablePresets + listOfNotNull(MultitaskPreset.entries.firstOrNull {
            it.name == ui.multitask.requestedKey
        })).distinct()
        buildMap {
            for (preset in builtins) viewport.preview(preset.name, preset, splitPermille = book.splitFor(preset))
                ?.let { put(preset.name, it) }
            for (custom in book.layouts) viewport.preview(custom.id, MultitaskPreset.AUTO, grid = custom.grid)
                ?.let { put(custom.id, it) }
        }
    }
    val currentKey = book.layouts.firstOrNull { it.grid.key() == ui.multitask.requestedKey && it.id == book.selected }?.id
        ?: ui.multitask.requestedKey
    val previews = remember(viewport, choices, currentKey) {
        MultitaskPresetRecommendations.rank(viewport, choices.values.toList(), currentKey)
    }
    val selected = choices[candidateKey]
    @Composable
    fun nameOf(key: String): String = book.layouts.firstOrNull { it.id == key }?.name
        ?: presetLabels.entries.firstOrNull { it.key.name == key }?.value?.let { stringResource(it) }
        ?: key
    fun back() {
        when {
            deleting != null -> deleting = null
            draft != null -> { draft = null; error = false }
            else -> onDismiss()
        }
    }
    fun persist(next: MultitaskLayoutBook): Boolean {
        if (!ProfileConfigStore.updateMultitaskLayouts(ctx, slot.activeSlotId, book, next)) {
            error = true
            return false
        }
        ui.multitask.applyPreset(next.selectedKey(null))
        return true
    }
    fun apply(key: String) {
        if (persist(book.copy(selected = key))) onDismiss()
    }
    val backAction by rememberUpdatedState<() -> Unit>(::back)
    DisposableEffect(ui.multitask) {
        val callback: () -> Unit = { backAction() }
        ui.multitask.pickerBack = callback
        onDispose { if (ui.multitask.pickerBack === callback) ui.multitask.pickerBack = null }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(draft?.let { it.id ?: "new" }, deleting?.id) { scroll.scrollTo(0) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .28f))
            .clickable(onClickLabel = label("关闭布局预设", "Close layout presets"), onClick = ::back))
        BoxWithConstraints(Modifier.fillMaxSize().imePadding().padding(16.dp),
            contentAlignment = Alignment.Center) {
            val limit = maxHeight
            val largeText = LocalDensity.current.fontScale > 1.3f
            val compactPreview = limit < 412.dp || largeText
            val reviewing = selected != null && draft == null && deleting == null
            val columns = if (maxWidth >= 500.dp && !largeText) 2 else 1
            val stackEditActions = maxWidth < 300.dp || largeText
            Column(Modifier.widthIn(max = 548.dp).fillMaxWidth().heightIn(max = limit)
                .onPreviewKeyEvent {
                    if (it.key == Key.Escape && it.type == KeyEventType.KeyUp) { back(); true } else false
                }
                .desktopPanelEntrance().desktopMenuGlass(OpalShapes.panel, elevation = 16.dp, overWindow = true)
                .pointerInput(Unit) { detectTapGestures {} }
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (!compactPreview) OpalText(label("多任务工作区", "Multitask workspace"),
                            fontSize = 11.sp, color = OpalPalette.TextSecondary)
                        OpalText(when {
                            deleting != null -> label("删除布局", "Delete layout")
                            draft == null -> label("布局预设", "Layout presets")
                            draft?.id == null -> label("新建布局", "New layout")
                            else -> label("编辑布局", "Edit layout")
                        },
                            fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                    }
                    PresetAction(if (draft != null || deleting != null) label("返回", "Back") else label("关闭", "Close"), onClick = ::back)
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val entry = draft
                    val pending = deleting
                    if (pending != null) {
                        OpalText(label("删除「${pending.name}」？", "Delete “${pending.name}”?"), fontSize = 16.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PresetAction(label("取消", "Cancel")) { deleting = null }
                            PresetAction(label("删除预设", "Delete preset"), active = true) {
                                if (persist(book.remove(pending.id))) deleting = null
                            }
                        }
                    } else if (entry != null) {
                        LayoutGridEditor(entry, viewport, zh, onChange = { draft = it; error = false })
                        PresetAction(label("保存并应用", "Save and apply"), active = true,
                            enabled = entry.name.isNotBlank()) {
                            val next = book.save(entry.id, entry.name, entry.grid)
                            if (next == null) error = true
                            else if (persist(next)) onDismiss()
                        }
                        if (entry.name.isBlank()) OpalText(label("输入名称后可保存。", "Enter a name to save the layout."),
                            fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    } else {
                        if (previews.isNotEmpty()) {
                            if (!reviewing || !compactPreview) {
                                OpalText(stringResource(R.string.multitask_preview_recommended), fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold)
                            }
                            if (!reviewing) OpalText(stringResource(R.string.multitask_preview_recommended_hint),
                                fontSize = 12.sp, color = OpalPalette.TextSecondary)
                            for (recommendation in previews) key(recommendation.key) {
                                MultitaskPresetChoice(nameOf(recommendation.key), candidateKey == recommendation.key,
                                    Modifier.fillMaxWidth(), recommendation, currentKey == recommendation.key) {
                                    candidateKey = recommendation.key
                                }
                            }
                        }
                        PresetAction(label("＋ 新建布局预设", "+ New layout preset"), active = !reviewing,
                            enabled = book.layouts.size < MultitaskLayoutBook.MAX_LAYOUTS) {
                            draft = LayoutDraft(null, "", MultitaskGrid.fromKey(ui.multitask.requestedKey) ?: MultitaskGrid())
                        }
                        if (book.layouts.isNotEmpty())
                            OpalText(label("我的预设 · 当前槽位", "My presets · current slot"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
                        for (custom in book.layouts.filter { it.id in choices }) key(custom.id) {
                            val preview = choices.getValue(custom.id)
                            val choice: @Composable (Modifier) -> Unit = { modifier ->
                                MultitaskPresetChoice(custom.name, candidateKey == custom.id, modifier, preview,
                                    currentKey == custom.id) { candidateKey = custom.id }
                            }
                            if (stackEditActions) choice(Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                if (!stackEditActions) choice(Modifier.weight(1f))
                                val action = if (stackEditActions) Modifier.weight(1f) else Modifier
                                PresetAction(label("编辑", "Edit"), action) { draft = LayoutDraft(custom.id, custom.name, custom.grid) }
                                PresetAction(label("删除", "Delete"), action) { deleting = custom }
                            }
                        }
                        OpalText(label("内置布局", "Built-in layouts"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
                        if (MultitaskPreset.STACKED in availablePresets)
                            OpalText(stringResource(R.string.multitask_split_hint), fontSize = 12.sp,
                                color = OpalPalette.TextSecondary)
                        // Group before filtering: a missing dual rail must not shift all the following
                        // left/right pairs into unrelated rows on smaller tablets.
                        val builtins = presetLabels.keys
                        val groups = listOf(builtins.take(1)) + builtins.drop(1).chunked(2)
                        val rows = groups.flatMap { group -> group.filter { it.name in choices }.chunked(columns) }
                        for (presets in rows) {
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (preset in presets) key(preset) {
                                    MultitaskPresetChoice(stringResource(presetLabels.getValue(preset)),
                                        candidateKey == preset.name, Modifier.weight(1f).fillMaxHeight(),
                                        choices.getValue(preset.name), currentKey == preset.name) { candidateKey = preset.name }
                                }
                            }
                        }
                        PresetAction(label("恢复自动布局", "Restore automatic layout")) {
                            if (persist(book.copy(selected = MultitaskPreset.AUTO.name))) onDismiss()
                        }
                        WorkspaceMemoryButton(slot.activeSavedSlot, WorkspaceLaunchMode.MULTITASK,
                            modifier = Modifier.fillMaxWidth(), compact = true)
                    }
                    if (error) OpalText(label("未保存。请检查名称是否重复，或槽位是否已切换。",
                        "Not saved. Check for a duplicate name or a slot change."), fontSize = 12.sp, color = OpalPalette.AccentDanger)
                }
                if (draft == null && deleting == null && selected != null) {
                    MultitaskPresetPreviewPanel(nameOf(selected.key), selected, compact = compactPreview) { apply(selected.key) }
                }
            }
        }
    }
}

@Composable
private fun LayoutGridEditor(
    draft: LayoutDraft, viewport: MultitaskPresetViewport, zh: Boolean, onChange: (LayoutDraft) -> Unit,
) {
    fun label(cn: String, en: String) = if (zh) cn else en
    val grid = draft.grid
    fun change(next: MultitaskGrid) = onChange(draft.copy(grid = next))
    val planned = remember(viewport, grid) {
        viewport.preview("draft", MultitaskPreset.AUTO, grid = grid, sample = true)?.plan
    }
    OpalText(label("预设名称", "Preset name"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    BasicTextField(draft.name, { onChange(draft.copy(name = it.take(20))) },
        Modifier.fillMaxWidth().workspaceGlass().padding(12.dp),
        singleLine = true, textStyle = TextStyle(color = OpalPalette.TextPrimary, fontSize = 15.sp),
        cursorBrush = SolidColor(OpalPalette.AccentBlue), decorationBox = { input ->
            Box {
                if (draft.name.isEmpty()) OpalText(label("例如：双主区＋10 格", "For example: Dual + 10"),
                    fontSize = 15.sp, color = OpalPalette.TextSecondary)
                input()
            }
        })
    if (planned != null) MultitaskDiagram(planned, Modifier.fillMaxWidth().height(104.dp)
        .workspaceGlass(OpalShapes.card).padding(8.dp),
        OpalPalette.AccentBlue, keepAspect = true)
    OpalText(label("此屏幕：主区 ${planned?.mainCapacity ?: 0} 格 · 预览栏 ${planned?.railCapacity ?: 0} 格",
        "On this screen: ${planned?.mainCapacity ?: 0} main · ${planned?.railCapacity ?: 0} preview"),
        fontSize = 12.sp, color = OpalPalette.TextSecondary)
    OpalText(label("窄屏会自动减少格数。预览格数不代表实时显示数量。",
        "Smaller screens fit fewer tiles. Preview slots do not increase the live display limit."),
        fontSize = 11.sp, color = OpalPalette.TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PresetAction(label("8 格预览", "8 previews"), Modifier.weight(1f),
            active = grid.railRows == 4 && grid.railColumns == 2) { change(grid.copy(railRows = 4, railColumns = 2)) }
        PresetAction(label("10 格预览", "10 previews"), Modifier.weight(1f),
            active = grid.railRows == 5 && grid.railColumns == 2) { change(grid.copy(railRows = 5, railColumns = 2)) }
    }
    OpalText(label("主区网格", "Main grid"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    GridAxis(label("主区行数", "Main rows"), grid.mainRows, grid.mainColumns) { change(grid.copy(mainRows = it)) }
    GridAxis(label("主区列数", "Main columns"), grid.mainColumns, grid.mainRows) { change(grid.copy(mainColumns = it)) }
    OpalText(label("预览栏网格", "Preview rail grid"), fontSize = 12.sp, color = OpalPalette.TextSecondary)
    GridAxis(label("预览栏行数", "Preview rows"), grid.railRows, grid.railColumns) { change(grid.copy(railRows = it)) }
    GridAxis(label("预览栏列数", "Preview columns"), grid.railColumns, grid.railRows) { change(grid.copy(railColumns = it)) }
    OpalText(label("预览栏位置", "Preview rail position"), fontSize = 12.sp)
    for (pair in MultitaskRailEdge.entries.chunked(2)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pair.forEach { edge ->
                val name = when (edge) {
                    MultitaskRailEdge.LEFT -> label("左侧", "Left")
                    MultitaskRailEdge.RIGHT -> label("右侧", "Right")
                    MultitaskRailEdge.TOP -> label("顶部", "Top")
                    MultitaskRailEdge.BOTTOM -> label("底部", "Bottom")
                }
                PresetAction(name, Modifier.weight(1f), active = edge == grid.edge) { change(grid.copy(edge = edge)) }
            }
        }
    }
}

@Composable
private fun GridAxis(name: String, value: Int, other: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OpalText(name, Modifier.weight(1f), fontSize = 13.sp)
        PresetAction("−", enabled = value > 1) { onChange(value - 1) }
        OpalText(value.toString(), Modifier.padding(horizontal = 12.dp), fontSize = 14.sp)
        PresetAction("+", enabled = value < 5 && (value + 1) * other <= 10) { onChange(value + 1) }
    }
}

@Composable
private fun PresetAction(
    text: String, modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    WorkspaceAction(text, onClick, modifier, primary = active, enabled = enabled)
}
