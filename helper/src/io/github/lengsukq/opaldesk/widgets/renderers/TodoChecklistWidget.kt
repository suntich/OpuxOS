package io.github.lengsukq.opaldesk.widgets.renderers

import io.github.lengsukq.opaldesk.ui.packText

import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.LocalOpalColors
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalImeFocusTracker
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalPortalDialog
import io.github.lengsukq.opaldesk.ui.OpalGlassCard
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalTextInput
import io.github.lengsukq.opaldesk.ui.OpalPalette
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import io.github.lengsukq.opaldesk.widgets.*
import kotlinx.coroutines.delay

@Composable
fun TodoChecklistWidgetContent(
    instance: DesktopWidgetInstance,
    sizeClass: WidgetSizeClass,
    callbacks: DesktopWidgetCallbacks,
    isZh: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalOpalColors.current
    val hostView = LocalView.current
    val decoded = remember(instance.id, instance.configJson) {
        decodeTodoChecklistConfig(instance.configJson)
    }
    var items by remember(instance.id) { mutableStateOf(decoded.items) }
    var lastSavedJson by remember(instance.id) { mutableStateOf(encodeTodoChecklistConfig(decoded)) }
    var draftText by remember(instance.id) { mutableStateOf("") }
    var draftDue by remember(instance.id) { mutableStateOf(0L) }
    var showDraftPicker by remember(instance.id) { mutableStateOf(false) }
    var editingId by remember(instance.id) { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(draftDue > 0 || items.any { !it.done && it.dueAtMs > 0 }) {
        if (draftDue > 0 || items.any { !it.done && it.dueAtMs > 0 }) while (true) { nowMs = System.currentTimeMillis(); delay(30_000L) }
    }
    var inputFocused by remember(instance.id) { mutableStateOf(false) }
    val curCallbacks by rememberUpdatedState(callbacks)

    LaunchedEffect(instance.configJson) {
        if (instance.configJson != lastSavedJson) {
            val next = decodeTodoChecklistConfig(instance.configJson)
            items = next.items
            lastSavedJson = encodeTodoChecklistConfig(next)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (inputFocused) {
                val dispId = hostView.display?.displayId ?: Display.DEFAULT_DISPLAY
                OpalImeFocusTracker.setLocalTextFieldFocused(false, dispId)
            }
        }
    }

    fun updateItems(nextItems: List<TodoItemConfig>) {
        items = nextItems
        val encoded = encodeTodoChecklistConfig(TodoChecklistConfig(items = nextItems))
        lastSavedJson = encoded
        curCallbacks.onUpdateWidgetConfig(instance.id, encoded)
    }

    fun addDraftItem() {
        val trimmed = draftText.trim()
        if (trimmed.isEmpty()) return
        if (draftDue != 0L && draftDue <= System.currentTimeMillis()) { showDraftPicker = true; return }
        val newItem = TodoItemConfig(
            id = "t_${System.currentTimeMillis()}_${items.size}",
            text = trimmed,
            done = false,
            dueAtMs = draftDue,
        )
        draftText = ""
        draftDue = 0L
        updateItems(items + newItem)
    }

    val todoConfig = remember(instance.configJson) { instance.options() }
    val visibleItems = if (todoConfig.optBoolean("hideDone",false)) items.filterNot { it.done } else items
    val doneCount = items.count { it.done }
    val totalCount = items.size
    val allDone = totalCount > 0 && doneCount == totalCount
    val progressAccent = if (allDone) colors.accentEmerald else colors.accentBlue

    Box(modifier = modifier.fillMaxSize()) {
        WidgetAmbientGlow(
            accent = progressAccent,
            centerFractionX = 0.85f,
            centerFractionY = 0.14f,
            radiusFraction = 0.72f,
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top progress capsule + Clear Completed button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                WidgetGlassBadge(
                    text = todoConfig.optString("customTitle").ifBlank { packText("ui.todo_checklist_widget.tasks.be17390c", "Tasks", "待办", isZh) } + " $doneCount/$totalCount",
                    accent = progressAccent,
                    dotColor = progressAccent,
                )
                if (doneCount > 0) {
                    WidgetGlassActionButton(
                        onClick = { updateItems(items.filterNot { it.done }) },
                        label = packText("ui.todo_checklist_widget.clear_done.a6f7a3e5", "Clear Done", "清理已完成", isZh),
                        accent = colors.accentEmerald,
                        circular = false,
                        size = 26.dp,
                    )
                }
            }

            // Scrollable checklist body
            if (visibleItems.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    WidgetEmptyState(
                        title = packText("ui.todo_checklist_widget.no_tasks_yet.aa2c925b", "No Tasks Yet", "暂无待办事项", isZh),
                        subtitle = packText("ui.todo_checklist_widget.add_a_task_below_to.18ec435f", "Add a task below to get started", "在下方输入并点击 + 快速添加", isZh),
                        accent = colors.accentBlue,
                        icon = { tint -> WidgetGlyphIcon(WidgetGlyph.CHECK, tint, 16.dp) },
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    visibleItems.forEach { item ->
                        TodoRowItem(
                            item = item,
                            compact = sizeClass == WidgetSizeClass.COMPACT,
                            isZh = isZh,
                            nowMs = nowMs,
                            onEdit = { editingId = item.id },
                            onToggle = { updateItems(items.map { if (it.id == item.id) it.copy(done = !it.done) else it }) },
                            onDelete = { updateItems(items.filterNot { it.id == item.id }) },
                        )
                    }
                }
            }

            if (draftDue > 0L) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OpalText(formatWidgetDeadline(draftDue, isZh), color = if (draftDue <= nowMs) colors.accentAmber else colors.accentBlue, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f).clickable { showDraftPicker = true })
                    OpalText(if (isZh) "移除时间" else "Remove", color = colors.textSecondary, fontSize = 10.sp, modifier = Modifier.clickable { draftDue = 0L })
                }
            }
            // Bottom quick-add input bar
            val inputShape = RoundedCornerShape(12.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f).height(32.dp)
                        .clip(inputShape)
                        .background(colors.inputBg)
                        .border(0.85.dp, if (inputFocused) colors.accentBlue.copy(alpha = 0.65f) else colors.borderSubtle, inputShape)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draftText.isEmpty()) {
                        OpalText(
                            text = packText("ui.todo_checklist_widget.add_a_task.b27c20b0", "Add a task…", "添加待办事项…", isZh),
                            color = colors.textMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = draftText,
                        onValueChange = { next ->
                            if (next.contains('\n')) {
                                draftText = next.replace("\n", "")
                                addDraftItem()
                            } else {
                                draftText = next
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { addDraftItem() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { st ->
                                inputFocused = st.isFocused
                                val dispId = hostView.display?.displayId ?: Display.DEFAULT_DISPLAY
                                OpalImeFocusTracker.setLocalTextFieldFocused(st.isFocused, dispId)
                            },
                        textStyle = TextStyle(
                            color = colors.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        cursorBrush = SolidColor(colors.accentBlue),
                    )
                }
                WidgetGlassActionButton(
                    onClick = { showDraftPicker = true },
                    accent = colors.accentBlue,
                    active = draftDue > 0L,
                    circular = false,
                    size = 32.dp,
                    contentDescription = packText("ui.todo_checklist_widget.choose_deadline.334f675e", "Choose deadline", "选择截止日期和时间", isZh),
                    icon = { tint -> WidgetGlyphIcon(WidgetGlyph.CLOCK, tint, 15.dp) },
                )
                WidgetGlassActionButton(
                    onClick = { addDraftItem() },
                    accent = colors.accentBlue,
                    filled = true,
                    circular = false,
                    size = 32.dp,
                    enabled = draftText.isNotBlank(),
                    contentDescription = packText("ui.todo_checklist_widget.add_task.46f2b790", "Add Task", "添加待办", isZh),
                    modifier = Modifier.width(34.dp),
                    icon = { tint -> WidgetGlyphIcon(WidgetGlyph.PLUS, tint, 14.dp) },
                )
            }
        }
    }
    if (showDraftPicker) WidgetFutureDateTimePicker("todo-draft-${instance.id}", draftDue, isZh, onConfirm = { draftDue = it }, onDismiss = { showDraftPicker = false })
    items.firstOrNull { it.id == editingId }?.let { target ->
        TodoTaskEditor(instance.id, target, isZh, onSave = { edited ->
            updateItems(items.map { if (it.id == edited.id) edited.copy(done = it.done) else it })
            editingId = null
        }, onDismiss = { editingId = null })
    }
}

@Composable
private fun TodoTaskEditor(widgetId: String, item: TodoItemConfig, isZh: Boolean, onSave: (TodoItemConfig) -> Unit, onDismiss: () -> Unit) {
    var text by remember(item.id) { mutableStateOf(item.text) }
    var due by remember(item.id) { mutableStateOf(item.dueAtMs) }
    var picking by remember(item.id) { mutableStateOf(false) }
    OpalPortalDialog("todo-editor-$widgetId-${item.id}", onDismissRequest = onDismiss) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } })
            OpalGlassCard(modifier = Modifier.padding(12.dp).widthIn(max = 400.dp).fillMaxWidth().heightIn(max = (maxHeight - 24.dp).coerceAtLeast(1.dp))
                .pointerInput(Unit) { detectTapGestures {} }, cornerRadius = 18.dp, fillColor = OpalPalette.GlassPopover.copy(alpha = 1f), contentPadding = PaddingValues(14.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpalText(packText("ui.todo_checklist_widget.edit_task.d17138c9", "Edit task", "编辑待办", isZh), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    OpalTextInput(text, { text = it.take(500) }, packText("ui.todo_checklist_widget.task_title.600e2317", "Task title", "待办内容", isZh), Modifier.fillMaxWidth())
                    OpalButton(label = if (due > 0L) formatWidgetDeadline(due, isZh) else packText("ui.todo_checklist_widget.choose_deadline.334f675e", "Choose deadline", "选择截止时间", isZh),
                        filled = false, onClick = { picking = true }, modifier = Modifier.fillMaxWidth())
                    if (due > 0L) OpalButton(label = if (isZh) "清除截止时间" else "Remove deadline", compact = true, filled = false, onClick = { due = 0L })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OpalButton(label = packText("ui.todo_checklist_widget.cancel.7068e043", "Cancel", "取消", isZh), filled = false, onClick = onDismiss, modifier = Modifier.weight(1f))
                        OpalButton(label = packText("ui.todo_checklist_widget.save.39ed569e", "Save", "保存", isZh), enabled = text.isNotBlank(), onClick = {
                            if (due != item.dueAtMs && due != 0L && due <= System.currentTimeMillis()) picking = true
                            else onSave(item.copy(text = text.trim(), dueAtMs = due))
                        }, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
    if (picking) WidgetFutureDateTimePicker("todo-deadline-$widgetId-${item.id}", due, isZh, onConfirm = { due = it }, onDismiss = { picking = false })
}

@Composable
private fun TodoRowItem(
    item: TodoItemConfig,
    compact: Boolean,
    isZh: Boolean,
    nowMs: Long,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalOpalColors.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (item.done) colors.chipFill.copy(alpha = if (colors.isDark) 0.10f else 0.08f) else if (colors.isDark) Color(0x1CFFFFFF) else Color(0x74FFFFFF),
            )
            .border(0.75.dp, colors.borderHairline, shape)
            .padding(horizontal = 9.dp, vertical = if (compact) 6.dp else 7.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp).clip(CircleShape).clickable(onClick = onToggle)
                .background(if (item.done) colors.accentEmerald else Color.Transparent)
                .border(1.2.dp, if (item.done) colors.accentEmerald else colors.textMuted.copy(alpha = 0.65f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (item.done) WidgetGlyphIcon(WidgetGlyph.CHECK, tint = Color.White, size = 11.dp)
        }
        Column(Modifier.weight(1f).clickable(onClick = onEdit), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(
            text = item.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = if (item.done) colors.textMuted else colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = if (item.done) FontWeight.Normal else FontWeight.Medium,
                textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
            ),
        )
        if (item.dueAtMs > 0L) {
            val overdue = !item.done && item.dueAtMs <= nowMs
            OpalText((if (overdue) packText("ui.todo_checklist_widget.overdue.b59faa81", "Overdue · ", "已逾期 · ", isZh) else "") + formatWidgetDeadline(item.dueAtMs, isZh), fontSize = 10.sp, maxLines = 1, color = if (overdue) colors.accentAmber else colors.textMuted)
        } else if (!compact && !item.done) OpalText(packText("ui.todo_checklist_widget.tap_to_edit.d5c54b3d", "Tap to edit", "点击编辑时间", isZh), fontSize = 10.sp, color = colors.textMuted)
        }
        Box(
            modifier = Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            OpalGlyphIcon(glyph = ChromeGlyph.CLOSE, tint = colors.textMuted.copy(alpha = 0.78f), size = 10.dp)
        }
    }
}
