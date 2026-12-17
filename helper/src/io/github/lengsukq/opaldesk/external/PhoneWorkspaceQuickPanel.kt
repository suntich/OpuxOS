package io.github.lengsukq.opaldesk.external

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.compositor.AppCatalogRepository
import io.github.lengsukq.opaldesk.compositor.WorkspaceMode
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickAccess
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickActions
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickCommand
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickOp
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickRow
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickSnapshot
import io.github.lengsukq.opaldesk.compositor.WorkspaceQuickState
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.HostSurface
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalTextInput
import io.github.lengsukq.opaldesk.ui.WorkspaceAction
import io.github.lengsukq.opaldesk.ui.hostSurface
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.ui.workspaceGlass
import kotlinx.coroutines.launch

@Composable
internal fun PhoneWorkspaceQuickPanel(access: WorkspaceQuickAccess, output: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val job = rememberCoroutineScope()
    var snapshot by remember(access) { mutableStateOf<WorkspaceQuickSnapshot?>(null) }
    var pending by remember(access) { mutableStateOf<WorkspaceQuickOp?>(null) }
    var issue by remember(access) { mutableStateOf<WorkspaceQuickState?>(null) }
    var restore by remember(access) { mutableStateOf<Pair<String, WorkspaceQuickRow>?>(null) }
    var query by remember(access) { mutableStateOf("") }
    fun runAction(op: WorkspaceQuickOp, row: WorkspaceQuickRow? = null, confirmed: Boolean = false) {
        if (pending != null || (op != WorkspaceQuickOp.SNAPSHOT && snapshot == null)) return
        val request = WorkspaceQuickCommand(op, snapshot?.scope.orEmpty(), row?.id.orEmpty(), confirmed)
        pending = op
        issue = null
        job.launch {
            val result = WorkspaceQuickActions.onPhone(access, request)
            snapshot = result.snapshot
            pending = null
            if (result.state == WorkspaceQuickState.OK && op != WorkspaceQuickOp.SNAPSHOT && op != WorkspaceQuickOp.MINIMIZE) {
                Toast.makeText(ctx, R.string.workspace_quick_success, Toast.LENGTH_SHORT).show()
                onDismiss()
            } else issue = result.state.takeUnless { it == WorkspaceQuickState.OK }
        }
    }
    LaunchedEffect(access) { runAction(WorkspaceQuickOp.SNAPSHOT) }
    Dialog(onDismissRequest = { if (restore != null) restore = null else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PhoneWorkspaceQuickSheet(output, snapshot, pending, issue, query, onQuery = { query = it.take(64) },
            restore = restore?.second, onDismiss = onDismiss, onRefresh = { runAction(WorkspaceQuickOp.SNAPSHOT) },
            onCancelRestore = { restore = null }, onConfirmRestore = {
                val target = restore
                restore = null
                if (target != null && snapshot?.scope == target.first) runAction(WorkspaceQuickOp.RESTORE_LAYOUT, target.second, true)
            },
            onAction = { op, row ->
                if (op == WorkspaceQuickOp.RESTORE_LAYOUT) restore = snapshot?.scope?.let { it to row }
                else runAction(op, row)
            })
    }
}

@Composable
internal fun PhoneWorkspaceQuickSheet(
    output: String, snapshot: WorkspaceQuickSnapshot?, pending: WorkspaceQuickOp?, issue: WorkspaceQuickState?,
    query: String, onQuery: (String) -> Unit, restore: WorkspaceQuickRow?,
    onDismiss: () -> Unit, onRefresh: () -> Unit, onCancelRestore: () -> Unit,
    onConfirmRestore: () -> Unit, onAction: (WorkspaceQuickOp, WorkspaceQuickRow) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        val wide = maxWidth >= 580.dp
        val paneHeight = maxHeight * if (wide) .94f else .86f
        Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = null, onClick = onDismiss))
        Column(
            Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter).padding(12.dp)
                .widthIn(max = if (wide) 450.dp else 520.dp).fillMaxWidth()
                .heightIn(max = paneHeight)
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                .hostSurface(OpalShapes.panel, HostSurface.SESSION)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickHeading(output, snapshot, pending != null || restore != null, onRefresh, onDismiss)
            if (restore != null) {
                QuickRestoreConfirmation(restore.label, onCancelRestore, onConfirmRestore)
            } else {
                if (snapshot != null) OpalTextInput(query, onQuery, stringResource(R.string.workspace_quick_search),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    leading = { OpalGlyphIcon(ChromeGlyph.SEARCH, OpalPalette.TextSecondary, 16.dp) })
                QuickFeedback(pending, issue)
                if (snapshot != null) QuickContents(snapshot, query, pending == null, onAction)
            }
        }
    }
}

@Composable
private fun QuickHeading(output: String, snapshot: WorkspaceQuickSnapshot?, pending: Boolean,
    onRefresh: () -> Unit, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(42.dp).workspaceGlass(OpalShapes.compact, selected = true),
            contentAlignment = Alignment.Center) {
            OpalGlyphIcon(ChromeGlyph.APPS_GRID, OpalPalette.AccentBlue, 20.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            OpalText(stringResource(R.string.workspace_quick_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2)
            val meta = snapshot?.let { listOf(stringResource(it.mode.titleRes()), it.slotLabel).filter(String::isNotBlank) }.orEmpty()
            OpalText((listOf(output) + meta).joinToString("  ·  "), fontSize = 12.sp, maxLines = 2,
                color = OpalPalette.TextSecondary)
        }
        QuickIcon(ChromeGlyph.RELOAD, stringResource(R.string.workspace_quick_refresh), !pending, onRefresh)
        QuickIcon(ChromeGlyph.CLOSE, stringResource(R.string.trackpad_done), true, onDismiss)
    }
}

@Composable
private fun QuickFeedback(pending: WorkspaceQuickOp?, issue: WorkspaceQuickState?) {
    val message = when {
        pending == WorkspaceQuickOp.SNAPSHOT -> R.string.workspace_quick_loading
        pending != null -> R.string.workspace_quick_pending
        issue == WorkspaceQuickState.BUSY -> R.string.workspace_quick_busy
        issue == WorkspaceQuickState.STALE -> R.string.workspace_quick_stale
        issue == WorkspaceQuickState.UNSUPPORTED -> R.string.workspace_quick_unavailable
        issue == WorkspaceQuickState.PARTIAL -> R.string.workspace_quick_partial
        issue == WorkspaceQuickState.FAILED -> R.string.workspace_quick_failed
        else -> return
    }
    OpalText(stringResource(message), fontSize = 13.sp, color = OpalPalette.TextSecondary,
        modifier = Modifier.fillMaxWidth().workspaceGlass().padding(12.dp))
}

@Composable
private fun QuickContents(snapshot: WorkspaceQuickSnapshot, query: String,
    enabled: Boolean, onAction: (WorkspaceQuickOp, WorkspaceQuickRow) -> Unit) {
    val filter = query.trim()
    val apps = remember(snapshot.apps, filter) {
        if (filter.isEmpty()) snapshot.apps.take(6)
        else snapshot.apps.filter { it.label.contains(filter, true) || it.detail.contains(filter, true) }
    }
    BoxWithConstraints {
        val columns = if (maxWidth >= 380.dp) 4 else 3
        LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { QuickTitle(if (filter.isEmpty()) R.string.workspace_quick_apps else R.string.workspace_quick_results) }
            if (apps.isEmpty()) item {
                OpalText(stringResource(R.string.workspace_quick_empty), fontSize = 13.sp,
                    color = OpalPalette.TextSecondary, modifier = Modifier.padding(vertical = 7.dp))
            }
            items(apps.chunked(columns), key = { group -> group.first().id }) { chunk ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    chunk.forEach { row -> QuickAppTile(row, enabled) { onAction(WorkspaceQuickOp.LAUNCH, row) } }
                    repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (filter.isEmpty()) {
                if (snapshot.windows.isNotEmpty()) {
                    item { QuickTitle(R.string.workspace_quick_windows) }
                    items(snapshot.windows, key = WorkspaceQuickRow::id) { row ->
                        QuickListRow(row, ChromeGlyph.EXPOSE, enabled, { onAction(WorkspaceQuickOp.FOCUS, row) },
                            onMinimize = if (row.active && snapshot.mode != WorkspaceMode.STAGE) {
                                { onAction(WorkspaceQuickOp.MINIMIZE, row) }
                            } else null)
                    }
                }
                if (snapshot.groups.isNotEmpty()) {
                    item { QuickTitle(R.string.workspace_quick_groups) }
                    items(snapshot.groups, key = WorkspaceQuickRow::id) { row ->
                        QuickListRow(row, ChromeGlyph.STAGE_MANAGER, enabled, { onAction(WorkspaceQuickOp.SWITCH_GROUP, row) })
                    }
                }
                if (snapshot.layouts.isNotEmpty()) {
                    item { QuickTitle(R.string.workspace_quick_layouts) }
                    items(snapshot.layouts, key = WorkspaceQuickRow::id) { row ->
                        QuickListRow(row, ChromeGlyph.RESTORE, enabled, { onAction(WorkspaceQuickOp.RESTORE_LAYOUT, row) })
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTitle(res: Int) {
    OpalText(stringResource(res), modifier = Modifier.padding(top = 5.dp), fontSize = 13.sp,
        color = OpalPalette.TextSecondary, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun RowScope.QuickAppTile(app: WorkspaceQuickRow, enabled: Boolean, onClick: () -> Unit) {
    Column(Modifier.weight(1f).workspaceGlass()
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(vertical = 9.dp, horizontal = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        QuickAppIcon(app, ChromeGlyph.APPS_GRID)
        OpalText(app.label, fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1)
        if (app.detail.isNotEmpty()) OpalText(app.detail, fontSize = 10.sp, maxLines = 1,
            color = OpalPalette.TextSecondary)
    }
}

@Composable
private fun QuickListRow(row: WorkspaceQuickRow, glyph: ChromeGlyph, enabled: Boolean,
    onClick: () -> Unit, onMinimize: (() -> Unit)? = null) {
    val diagramInk = OpalPalette.TextSecondary
    Row(Modifier.fillMaxWidth().workspaceGlass(selected = row.active),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (row.diagram.isEmpty()) QuickAppIcon(row, glyph) else
                androidx.compose.foundation.Canvas(Modifier.size(36.dp, 28.dp)) {
                    row.diagram.forEach { (left, top, right, bottom) ->
                        drawRect(diagramInk,
                            androidx.compose.ui.geometry.Offset(left * size.width, top * size.height),
                            androidx.compose.ui.geometry.Size((right - left) * size.width, (bottom - top) * size.height),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                    }
                }
            Column(Modifier.weight(1f)) {
                OpalText(row.label, fontSize = 14.sp, maxLines = 1)
                if (row.detail.isNotEmpty()) OpalText(row.detail, fontSize = 11.sp, color = OpalPalette.TextSecondary)
            }
            if (row.active) OpalText(stringResource(R.string.workspace_quick_active), fontSize = 11.sp,
                color = OpalPalette.TextPrimary, modifier = Modifier.clip(RoundedCornerShape(8.dp))
                    .background(OpalPalette.ChipActiveFill).padding(horizontal = 6.dp, vertical = 3.dp))
        }
        if (onMinimize != null) QuickIcon(ChromeGlyph.MINIMIZE, stringResource(R.string.workspace_quick_minimize), enabled, onMinimize)
    }
}

@Composable
private fun QuickAppIcon(row: WorkspaceQuickRow, fallback: ChromeGlyph) {
    val ctx = LocalContext.current
    val app = row.app
    val icon by key(app?.appKey) {
        produceState<ImageBitmap?>(app?.let { AppCatalogRepository.getCachedIcon(it.pkg, it.userId) }, app) {
            if (value == null && app != null) value = AppCatalogRepository.loadAppIconAsync(ctx, app.pkg, app.userId, app.profileType)
        }
    }
    Box(Modifier.size(29.dp), contentAlignment = Alignment.Center) {
        val bitmap = icon
        if (bitmap != null) Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize())
        else OpalGlyphIcon(fallback, OpalPalette.AccentBlue, 20.dp)
    }
}

@Composable
private fun QuickIcon(glyph: ChromeGlyph, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).workspaceGlass(OpalShapes.capsule)
        .semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        OpalGlyphIcon(glyph, if (enabled) OpalPalette.TextPrimary else OpalPalette.TextMuted, 16.dp)
    }
}

@Composable
private fun QuickRestoreConfirmation(name: String, cancel: () -> Unit, confirm: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OpalText(stringResource(R.string.workspace_quick_restore_title, name),
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        OpalText(stringResource(R.string.workspace_quick_restore_notice),
            fontSize = 13.sp, color = OpalPalette.TextSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkspaceAction(stringResource(android.R.string.cancel), cancel, Modifier.weight(1f))
            WorkspaceAction(stringResource(R.string.workspace_quick_restore), confirm, Modifier.weight(1f), primary = true)
        }
    }
}

private fun WorkspaceMode.titleRes() = when (this) {
    WorkspaceMode.DESKTOP -> R.string.workspace_quick_mode_dex
    WorkspaceMode.STAGE -> R.string.workspace_quick_mode_stage
    WorkspaceMode.MULTITASK -> R.string.workspace_quick_mode_multitask
}
