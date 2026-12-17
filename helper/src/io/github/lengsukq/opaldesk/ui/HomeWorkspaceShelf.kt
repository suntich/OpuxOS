package io.github.lengsukq.opaldesk.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.WorkspaceHomeShortcuts
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val HOME_COMBINATION_LIMIT = 3

@Composable
internal fun HomeWorkspaceShelf(slot: Int, launch: (HomeWorkspaceChoice) -> Unit) {
    val context = LocalContext.current
    val state by WorkspaceMemoryStore.stateFlow.collectAsState()
    LaunchedEffect(context) { withContext(Dispatchers.IO) { WorkspaceMemoryStore.hydrate(context) } }
    val last = WorkspaceLaunchMode.entries.mapNotNull { HomeWorkspaceChoice.last(state, slot, it) }
        .maxByOrNull { it.savedAtMs }
    val templates = state.templates.filter { it.sourceSlot == slot }.take(HOME_COMBINATION_LIMIT)
    var selected by remember(slot) { mutableStateOf<HomeWorkspaceChoice?>(null) }
    if (last == null && templates.isEmpty()) return
    Column(Modifier.fillMaxWidth().hostSurface(OpalShapes.panel, HostSurface.GROUP).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (last != null) {
            HomeSnapshotRow(last, stringResource(R.string.wm_continue_last, hostWorkspaceModeLabel(last.mode)), recent = true) {
                selected = HomeWorkspaceChoice(slot, last.mode, expected = last)
            }
        }
        if (templates.isNotEmpty()) {
            SectionLabel(stringResource(R.string.wm_frequent))
            for (item in templates) key(item.id) {
                HomeSnapshotRow(item.snapshot, item.name) {
                    selected = HomeWorkspaceChoice(slot, item.snapshot.mode, item.id)
                }
            }
        }
    }
    val choice = selected ?: return
    val snapshot = choice.resolve(slot, state)
    if (snapshot != null) {
        val title = templates.firstOrNull { it.id == choice.templateId }?.name
            ?: hostWorkspaceModeLabel(choice.mode)
        RestoreHomeDialog(title, snapshot, { selected = null }) {
            selected = null
            launch(choice)
        }
    }
}

@Composable
private fun HomeSnapshotRow(
    snapshot: WorkspaceSnapshot, title: String, recent: Boolean = false, open: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().workspaceGlass(selected = recent).clickable(role = Role.Button, onClick = open)
        .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        MemoryPreview(snapshot, title, Modifier.weight(1f))
        val degrees = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -90f else 90f
        Box(Modifier.padding(start = 5.dp).rotate(degrees)) {
            OpalGlyphIcon(ChromeGlyph.CHEVRON_DOWN, OpalPalette.TextSecondary, 15.dp)
        }
    }
}

@Composable
internal fun WorkspaceShortcutPrompt(id: String?, dismiss: () -> Unit, launch: (HomeWorkspaceChoice) -> Unit) {
    if (id == null) return
    val ctx = LocalContext.current
    val memory by WorkspaceMemoryStore.stateFlow.collectAsState()
    val profiles by ProfileConfigStore.stateFlow.collectAsState()
    val status by BridgeClient.statusFlow.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val lock = observeDesktopStartupModeLock()
    var loaded by remember(id) { mutableStateOf(false) }
    LaunchedEffect(id) {
        withContext(Dispatchers.IO) {
            ProfileConfigStore.hydrate(ctx)
            WorkspaceMemoryStore.hydrate(ctx)
            WorkspaceHomeShortcuts.sync(ctx, WorkspaceMemoryStore.stateFlow.value)
        }
        loaded = true
    }
    if (!loaded) return
    val localTarget = remember { ProfileConfigStore.resolveDisplayTarget(isExternalMonitor = false, remoteConnected = false) }
    val slotId = if (profiles.autoMatchTargetSlot) ProfileConfigStore.resolveSlotIdForTarget(localTarget, profiles)
        else profiles.activeSlotId
    val item = memory.templates.singleOrNull { it.id == id && it.sourceSlot == slotId }
    if (item == null || lock.locked || remote.connected || !status.engineReady) {
        Dialog(onDismissRequest = dismiss) {
            WorkspaceDialogCard {
                Hint(stringResource(if (item == null) R.string.wm_shortcut_missing else R.string.wm_unavailable))
                WorkspaceAction(stringResource(R.string.common_cancel), onClick = dismiss)
            }
        }
        return
    }
    RestoreHomeDialog(item.name, item.snapshot, dismiss) {
        dismiss()
        launch(HomeWorkspaceChoice(slotId, item.snapshot.mode, item.id))
    }
}

@Composable
private fun RestoreHomeDialog(title: String, snapshot: WorkspaceSnapshot, dismiss: () -> Unit, restore: () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        WorkspaceDialogCard {
            SectionLabel(stringResource(R.string.wm_confirm_restore))
            MemoryPreview(snapshot, title)
            Hint(stringResource(R.string.wm_home_restore_hint))
            ActionRow {
                WorkspaceAction(stringResource(R.string.common_cancel), onClick = dismiss)
                WorkspaceAction(stringResource(R.string.wm_load), onClick = restore, primary = true)
            }
        }
    }
}

@Composable
private fun WorkspaceDialogCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()
        .liquidGlassSurface(OpalShapes.panel, fill = OpalPalette.LiquidPopoverFill,
            rim = OpalPalette.LiquidGlassRim, elevation = 18.dp).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

internal fun pinWorkspaceShortcut(context: android.content.Context, item: SavedTaskLayoutPreset) {
    if (!WorkspaceHomeShortcuts.pin(context, item))
        Toast.makeText(context, R.string.wm_shortcut_unavailable, Toast.LENGTH_SHORT).show()
}
