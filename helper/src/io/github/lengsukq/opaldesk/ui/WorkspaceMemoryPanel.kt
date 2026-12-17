package io.github.lengsukq.opaldesk.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.compositor.WorkspaceLayoutDiagram
import io.github.lengsukq.opaldesk.compositor.rememberCatalogAppIcon
import io.github.lengsukq.opaldesk.prefs.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.lengsukq.opaldesk.l10n.packString

private val policyNames = listOf(R.string.wm_position, R.string.wm_resume, R.string.wm_template)

@Composable
internal fun WorkspaceMemoryButton(slot: WorkspaceProfileConfig, initialMode: WorkspaceLaunchMode = slot.startupMode,
    modifier: Modifier = Modifier, compact: Boolean = false) {
    val ctx = LocalContext.current
    val memory by WorkspaceMemoryStore.stateFlow.collectAsState()
    var open by remember(slot.id) { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { WorkspaceMemoryStore.hydrate(ctx) } }
    if (open) WorkspaceMemoryPanel(slot, initialMode) { open = false }
    if (compact) {
        MemoryAction(stringResource(R.string.wm_short), modifier) { open = true }
        return
    }
    val policy = memory.entry(slot.id, initialMode).policy
    Row(modifier.fillMaxWidth().clip(OpalShapes.control).background(OpalPalette.ChipFill)
        .border(.75.dp, OpalPalette.BorderHairline, OpalShapes.control)
        .semantics { role = Role.Button }.desktopMotionClick { open = true }.padding(13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OpalGlyphIcon(ChromeGlyph.RESTORE, tint = OpalPalette.AccentBlue, size = 21.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(stringResource(R.string.wm_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Hint(stringResource(R.string.wm_from_mode, hostWorkspaceModeLabel(initialMode), stringResource(policyNames[policy.ordinal])))
        }
        OpalText(stringResource(R.string.wm_edit), color = OpalPalette.AccentBlue, fontSize = 13.sp)
    }
}

/** Same in-tree sheet on the phone, desktop, and external Presentation. No Activity dialogs. */
@Composable
internal fun MemorySheet(id: String, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    OpalPortalDialog(modalKey = id, onDismissRequest = dismiss) {
        Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor)
            .clickable(remember { MutableInteractionSource() }, null) { }.imePadding().padding(14.dp),
            contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 490.dp).fillMaxWidth()
                .liquidGlassSurface(OpalShapes.panel, fill = OpalPalette.LiquidPopoverFill,
                    rim = OpalPalette.LiquidGlassRim, elevation = 18.dp)
                .desktopVerticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
private fun WorkspaceMemoryPanel(slot: WorkspaceProfileConfig, initial: WorkspaceLaunchMode, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by WorkspaceMemoryStore.stateFlow.collectAsState()
    val owner by WorkspaceMemoryActions.active.collectAsState()
    val live by WorkspaceMemoryActions.live.collectAsState()
    var mode by remember(slot.id) { mutableStateOf(initial) }
    val entry = state.entry(slot.id, mode)
    val active = owner?.first == slot.id
    val current = live?.takeIf {
        active && it.slotId == slot.id && it.generation == owner?.second && it.snapshot.mode == mode
    }?.snapshot
    val templates = state.templates.filter { it.snapshot.mode == mode }
    var choose by remember(mode) { mutableStateOf(false) }
    var confirm by remember(mode) { mutableStateOf<Decision?>(null) }
    var editor by remember(mode) { mutableStateOf<Editor?>(null) }
    var expanded by remember(mode) { mutableStateOf<String?>(null) }
    val policyWrites = remember(slot.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun policy(next: WorkspaceMemoryPolicy, id: String? = null) {
        val selected = mode
        if (next == WorkspaceMemoryPolicy.TEMPLATE && id == null) { choose = true; return }
        choose = false
        // Preserve tap order even if IO dispatches the second write first.
        val previous = policyWrites.value
        policyWrites.value = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            val ok = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                previous?.join()
                WorkspaceMemoryStore.setPolicy(ctx, slot.id, selected, next, id)
            }
            if (!ok) ctx.memoryError()
        }
    }
    MemorySheet("workspace-memory", dismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                OpalText(stringResource(R.string.wm_title), Modifier.semantics { heading() },
                    fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Hint(stringResource(R.string.wm_slot, slot.id + 1, slot.name))
            }
            MemoryAction(stringResource(R.string.wm_done), onClick = dismiss)
        }
        MemoryTabs(HostWorkspaceEntry.entries.map { stringResource(it.title) }, mode.ordinal) {
            mode = WorkspaceLaunchMode.entries[it]
        }
        SectionLabel(stringResource(R.string.wm_restore_later))
        MemoryTabs(policyNames.map { stringResource(it) }, if (choose) -1 else entry.policy.ordinal) {
            policy(WorkspaceMemoryPolicy.entries[it])
        }
        Hint(stringResource(when {
            choose -> R.string.wm_pickfirst
            entry.skipOnce -> R.string.wm_skip
            entry.policy == WorkspaceMemoryPolicy.CONTINUE -> R.string.wm_resume_note
            entry.policy == WorkspaceMemoryPolicy.TEMPLATE -> R.string.wm_template_note
            else -> R.string.wm_position_note
        }))
        if (entry.policy != WorkspaceMemoryPolicy.POSITION) Hint(stringResource(R.string.wm_guard))
        if (!active) Hint(stringResource(R.string.wm_offline))
        if (!choose) {
            SectionLabel(stringResource(R.string.wm_last))
            // A previous session's pending recovery must stay actionable even after opening an app.
            val draft = entry.draft?.takeIf { current == null || live?.protectedDraft == true }
            if (draft != null) {
                MemoryPreview(draft, stringResource(R.string.wm_draft))
                ActionRow {
                    if (active) MemoryAction(stringResource(R.string.wm_restore)) { confirm = Decision.Load(draft) }
                    MemoryAction(stringResource(R.string.wm_discard), danger = true) { confirm = Decision.Discard(draft) }
                }
            }
            val last = entry.snapshot
            if (last != null) {
                MemoryPreview(last, hostWorkspaceModeLabel(mode))
                ActionRow {
                    if (active) MemoryAction(stringResource(R.string.wm_restore)) { confirm = Decision.Load(last) }
                    MemoryAction(stringResource(R.string.wm_clear), danger = true) { confirm = Decision.Clear }
                }
            } else if (draft == null) Hint(stringResource(if (entry.cleared) R.string.wm_cleared else R.string.wm_missing))
            // A manual slot save remains available, but never as a fallback for auto-restore.
            val manual = remember(slot, mode) { slot.savedSnapshot(mode) }
            if (manual != null && !entry.cleared && manual != last?.copy(savedAtMs = 0)) {
                MemoryPreview(manual, stringResource(R.string.wm_saved))
                ActionRow {
                    if (active) MemoryAction(stringResource(R.string.wm_restore)) { confirm = Decision.Load(manual) }
                    MemoryAction(stringResource(R.string.wm_save_slot)) { editor = Editor(manual) }
                }
            }
        }
        SectionLabel(stringResource(R.string.wm_library))
        if (current != null || entry.snapshot != null) {
            val source = current ?: entry.snapshot!!
            if (state.templates.size >= TaskLayoutPresetCodec.MAX_PRESETS) Hint(stringResource(R.string.wm_limit))
            else MemoryAction(stringResource(if (current != null) R.string.wm_new else R.string.wm_save_slot),
                Modifier.fillMaxWidth()) { editor = Editor(source) }
        } else Hint(stringResource(R.string.wm_blank))
        if (templates.isEmpty()) Hint(stringResource(R.string.wm_no_templates))
        templates.forEach { item ->
            key(item.id) {
                val chosen = item.id == entry.templateId && entry.policy == WorkspaceMemoryPolicy.TEMPLATE
                Column(Modifier.fillMaxWidth().clip(OpalShapes.control)
                    .background(if (chosen) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MemoryPreview(item.snapshot, item.name,
                        Modifier.semantics { role = Role.Button }.desktopMotionClick {
                            expanded = if (expanded == item.id) null else item.id
                        })
                    ActionRow {
                        if (chosen) Hint(stringResource(R.string.wm_chosen))
                        else MemoryAction(stringResource(R.string.wm_choose)) { policy(WorkspaceMemoryPolicy.TEMPLATE, item.id) }
                        if (active) MemoryAction(stringResource(R.string.wm_load)) { confirm = Decision.Load(item.snapshot) }
                        MemoryAction(stringResource(R.string.wm_edit)) {
                            expanded = if (expanded == item.id) null else item.id
                        }
                    }
                    if (expanded == item.id) ActionRow {
                        MemoryAction(stringResource(R.string.wm_rename)) { editor = Editor(item.snapshot, item) }
                        if (item.sourceSlot == slot.id) {
                            MemoryAction(stringResource(R.string.wm_pin_shortcut)) { pinWorkspaceShortcut(ctx, item) }
                        }
                        MemoryAction(stringResource(R.string.wm_delete), danger = true) { confirm = Decision.Delete(item) }
                    }
                }
            }
        }
    }
    confirm?.let { action ->
        DecisionDialog(slot.id, mode, action, onDismiss = { confirm = null }) {
            confirm = null
            if (action is Decision.Load) dismiss()
        }
    }
    editor?.let { edit ->
        MemoryNameEditor(slot.id, edit) { editor = null }
    }
}

private data class Editor(val snapshot: WorkspaceSnapshot, val existing: SavedTaskLayoutPreset? = null)

@Composable
private fun MemoryNameEditor(slotId: Int, edit: Editor, dismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(edit) { mutableStateOf(edit.existing?.name.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    MemorySheet("workspace-template-editor", dismiss) {
        MemoryPreview(edit.snapshot, stringResource(if (edit.existing == null) R.string.wm_new else R.string.wm_rename))
        OpalTextInput(name, { name = it.take(TaskLayoutPresetCodec.MAX_NAME_LEN) },
            stringResource(R.string.wm_name), Modifier.fillMaxWidth())
        ActionRow {
            MemoryAction(stringResource(R.string.common_cancel), onClick = dismiss)
            if (name.isNotBlank() && !saving) MemoryAction(stringResource(R.string.wm_save)) {
                saving = true
                scope.launch {
                    val ok = if (edit.existing == null) saveWorkspaceTemplate(ctx, slotId, edit.snapshot, name)
                    else withContext(Dispatchers.IO) { WorkspaceMemoryStore.renameTemplate(ctx, edit.existing.id, name) }
                    if (ok) {
                        if (edit.existing != null) withContext(Dispatchers.IO) {
                            io.github.lengsukq.opaldesk.WorkspaceHomeShortcuts.sync(ctx, WorkspaceMemoryStore.stateFlow.value)
                        }
                        dismiss()
                    } else if (edit.existing != null) ctx.memoryError()
                    saving = false
                }
            }
        }
    }
}

internal suspend fun saveWorkspaceTemplate(ctx: Context, slotId: Int, snapshot: WorkspaceSnapshot?, name: String): Boolean {
    val item = withContext(Dispatchers.IO) { snapshot?.let { WorkspaceMemoryStore.saveTemplate(ctx, slotId, it, name) } }
    if (item == null) {
        ctx.memoryError(if (WorkspaceMemoryStore.stateFlow.value.templates.size >= TaskLayoutPresetCodec.MAX_PRESETS)
            R.string.wm_limit else R.string.wm_failed)
        return false
    }
    Toast.makeText(ctx, ctx.packString(R.string.workspace_task_layout_saved_toast, item.name, item.windows.size), Toast.LENGTH_SHORT).show()
    return true
}

private sealed interface Decision {
    data class Load(val snapshot: WorkspaceSnapshot) : Decision
    data class Delete(val item: SavedTaskLayoutPreset) : Decision
    object Clear : Decision
    data class Discard(val expected: WorkspaceSnapshot) : Decision
}

@Composable
internal fun WorkspaceTemplateConfirm(item: SavedTaskLayoutPreset, delete: Boolean, onDismiss: () -> Unit,
    onDone: () -> Unit) {
    val slot = remember(item.id) { ProfileConfigStore.stateFlow.value.activeSlotId }
    DecisionDialog(slot, item.snapshot.mode, if (delete) Decision.Delete(item) else Decision.Load(item.snapshot),
        onDismiss, onDone)
}

@Composable
private fun DecisionDialog(slotId: Int, mode: WorkspaceLaunchMode, action: Decision,
    onDismiss: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val owner = remember(action) { WorkspaceMemoryActions.active.value }
    val (headline, hint, verb) = when (action) {
        is Decision.Load -> Triple(R.string.wm_confirm_restore, R.string.wm_merge, R.string.wm_load)
        is Decision.Delete -> Triple(R.string.wm_confirm_delete, R.string.wm_delete_hint, R.string.wm_delete)
        Decision.Clear -> Triple(R.string.wm_confirm_clear, R.string.wm_clear_hint, R.string.wm_clear)
        is Decision.Discard -> Triple(R.string.wm_confirm_discard, R.string.wm_clear_hint, R.string.wm_discard)
    }
    MemorySheet("workspace-memory-confirm", onDismiss) {
        SectionLabel(stringResource(headline))
        when (action) {
            is Decision.Load -> MemoryPreview(action.snapshot, hostWorkspaceModeLabel(mode))
            is Decision.Delete -> MemoryPreview(action.item.snapshot, action.item.name)
            else -> Unit
        }
        Hint(stringResource(hint))
        ActionRow {
            MemoryAction(stringResource(R.string.common_cancel), onClick = onDismiss)
            if (!busy) MemoryAction(stringResource(verb), danger = action !is Decision.Load) {
                busy = true
                scope.launch {
                    val ok = if (action is Decision.Load) {
                        owner != null && WorkspaceMemoryActions.active.value == owner &&
                            ProfileConfigStore.stateFlow.value.activeSlotId == slotId &&
                            WorkspaceMemoryActions.request(slotId, action.snapshot, owner.second)
                    } else withContext(Dispatchers.IO) {
                        when (action) {
                            Decision.Clear -> WorkspaceMemoryStore.clear(ctx, slotId, mode)
                            is Decision.Discard -> WorkspaceMemoryStore.settleDraft(ctx, slotId, mode, action.expected, promote = false)
                            is Decision.Delete -> WorkspaceMemoryStore.deleteTemplate(ctx, action.item.id)
                            else -> false
                        }
                    }
                    if (ok && action is Decision.Delete) withContext(Dispatchers.IO) {
                        io.github.lengsukq.opaldesk.WorkspaceHomeShortcuts.sync(ctx, WorkspaceMemoryStore.stateFlow.value)
                    }
                    if (ok) onDone() else ctx.memoryError(if (action is Decision.Load) R.string.wm_unavailable else R.string.wm_failed)
                    busy = false
                }
            }
        }
    }
}

private fun Context.memoryError(res: Int = R.string.wm_failed) {
    Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun MemoryPreview(snapshot: WorkspaceSnapshot, label: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val date = remember(snapshot.savedAtMs, ctx) {
        if (snapshot.savedAtMs == 0L) "" else android.text.format.DateUtils.formatDateTime(ctx, snapshot.savedAtMs,
            android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME)
    }
    val count = snapshot.stage?.let { stringResource(R.string.wm_groups, it.groups.size, it.windowCount) }
        ?: packPluralStringResource(R.plurals.wm_apps, snapshot.windows.size, snapshot.windows.size)
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WorkspaceLayoutDiagram(snapshot)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OpalText(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Hint(if (date.isEmpty()) count else stringResource(R.string.wm_from_mode, count, date))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                snapshot.members.distinctBy { it.pkg to it.userId }.take(4).forEach { entry ->
                    rememberCatalogAppIcon(entry.pkg, entry.userId)?.let { bitmap ->
                        Image(bitmap, null, Modifier.size(18.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)))
                    }
                }
            }
        }
    }
}

/** No hard text height: a large system font can wrap without clipping or overlapping targets. */
@Composable
private fun MemoryTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth.value >= 246f * androidx.compose.ui.platform.LocalDensity.current.fontScale) {
            MemoryTabBar(options, selected, onSelect)
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                options.forEachIndexed { index, label ->
                    val picked = index == selected
                    Box(Modifier.fillMaxWidth().clip(OpalShapes.control)
                        .background(if (picked) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
                        .selectable(picked, role = Role.Tab) { onSelect(index) }
                        .heightIn(min = 44.dp).padding(10.dp), contentAlignment = Alignment.Center) {
                        OpalText(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            color = if (picked) OpalPalette.AccentBlue else OpalPalette.TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryTabBar(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup().clip(OpalShapes.control)
        .background(OpalPalette.ChipFill).padding(3.dp).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { index, label ->
            val picked = index == selected
            Box(Modifier.weight(1f).fillMaxHeight().clip(OpalShapes.control)
                .then(if (picked) Modifier.background(OpalPalette.ChipActiveFill)
                    .border(.8.dp, OpalPalette.AccentBlue.copy(alpha = .40f), OpalShapes.control) else Modifier)
                .selectable(picked, role = Role.Tab) { onSelect(index) }
                .heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center) {
                OpalText(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    color = if (picked) OpalPalette.AccentBlue else OpalPalette.TextSecondary)
            }
        }
    }
}

@Composable
internal fun ActionRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

@Composable
internal fun MemoryAction(label: String, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val tone = if (danger) OpalPalette.AccentDanger else OpalPalette.AccentBlue
    Box(modifier.clip(OpalShapes.control).background(tone.copy(alpha = .09f))
        .semantics { role = Role.Button }.desktopMotionClick(onClick = onClick)
        .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center) {
        OpalText(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tone, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun SectionLabel(text: String) {
    OpalText(text, Modifier.padding(top = 4.dp).semantics { heading() }, fontSize = 15.sp, fontWeight = FontWeight.Bold)
}

@Composable
internal fun Hint(text: String) {
    OpalText(text, fontSize = 12.sp, lineHeight = 17.sp, color = OpalPalette.TextSecondary)
}
