package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.performWindowActionSync
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.WorkspaceMemoryActions
import io.github.lengsukq.opaldesk.prefs.WorkspaceMemoryStore
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class WorkspaceQuickExecutor(
    private val ui: WorkspaceUiState,
    private val ctx: Context,
    private val launcher: MultitaskLauncher,
    private val boundary: WorkspaceQuickBoundary,
    private val live: () -> Boolean,
) {
    private val scene get() = BridgeClient.sceneFlow.value
    private val grant get() = boundary.workspace.grant

    suspend fun execute(op: WorkspaceQuickOp, selected: WorkspaceQuickSelection, remote: Boolean): WorkspaceQuickState {
        if (remote && !remotePermitted(selected)) return WorkspaceQuickState.UNSUPPORTED
        val fullscreen = scene.visibleWindows.firstOrNull { it.isFullscreen }
        if (fullscreen != null && op != WorkspaceQuickOp.FOCUS) return WorkspaceQuickState.BUSY
        ui.memory.onInput()
        return when (selected) {
            is WorkspaceQuickSelection.App -> launch(selected.entry)
            is WorkspaceQuickSelection.Window -> window(selected, op == WorkspaceQuickOp.MINIMIZE, fullscreen)
            is WorkspaceQuickSelection.Group -> switchGroup(selected.group)
            is WorkspaceQuickSelection.Layout -> restoreLayout(selected.template)
        }
    }

    private fun remotePermitted(selected: WorkspaceQuickSelection): Boolean {
        fun CompositorWindow.privateProfile() = AppProfileKey.normalizeProfileType(profileType, userId) == AppProfileKey.PROFILE_PRIVATE
        return when (selected) {
            is WorkspaceQuickSelection.App -> AppProfileKey.normalizeProfileType(selected.entry.profileType,
                selected.entry.userId) != AppProfileKey.PROFILE_PRIVATE
            is WorkspaceQuickSelection.Window -> selected.find(scene)?.privateProfile() != true
            is WorkspaceQuickSelection.Group -> scene.windows.none { it.windowId in selected.group.windows && it.privateProfile() } &&
                selected.group.deferred.none { it.userId != 0 }
            is WorkspaceQuickSelection.Layout -> true // Only eligible layouts are issued, and the value is matched below.
        }
    }

    private suspend fun launch(entry: InstalledAppEntry): WorkspaceQuickState {
        if (ui.allApps.none { it == entry }) return WorkspaceQuickState.STALE
        WorkspaceWindowActions.preferredInstance(scene.windows, entry.appKey, ui.stage.groups.takeIf { ui.stageRequested })
            ?.let { return focus(it) }
        return when (ui.workMode) {
            WorkspaceMode.STAGE -> {
                if (ui.stage.groups == null || ui.stage.workArea == null) return WorkspaceQuickState.BUSY
                StageLaunchPolicy.enqueue(ui, entry)
                awaitWindow { candidate -> candidate.windows.any { actualApp(it, entry.appKey) } && !ui.stage.busy }
            }
            WorkspaceMode.MULTITASK -> {
                if (!launcher.place(entry, null)) return WorkspaceQuickState.BUSY
                awaitWindow { candidate -> candidate.windows.any { actualApp(it, entry.appKey) } && !ui.multitask.launchInProgress }
            }
            WorkspaceMode.DESKTOP -> {
                val id = withContext(Dispatchers.IO) {
                    if (!live()) return@withContext -1
                    BridgeClient.openWindow(entry.pkg, entry.activityClass, userId = entry.userId)
                        .also { if (it > 0) BridgeClient.refreshSceneSnapshot() }
                }
                if (id <= 0) return WorkspaceQuickState.FAILED
                val result = awaitWindow { candidate -> candidate.windows.any { it.windowId == id && actualApp(it, entry.appKey) } }
                if (result == WorkspaceQuickState.OK) AppPrefs.recordAppLaunch(ctx, entry.appKey)
                result
            }
        }
    }

    private suspend fun window(selected: WorkspaceQuickSelection.Window, minimize: Boolean,
        fullscreen: CompositorWindow?): WorkspaceQuickState {
        val target = selected.find(scene) ?: return WorkspaceQuickState.STALE
        if (fullscreen != null && fullscreen.windowId != target.windowId) return WorkspaceQuickState.BUSY
        if (!minimize) return focus(target)
        if (ui.stageRequested) return WorkspaceQuickState.UNSUPPORTED
        if (target.isMinimized) return WorkspaceQuickState.OK
        val accepted = withContext(Dispatchers.IO) {
            live() && selected.find(BridgeClient.sceneFlow.value) != null &&
                BridgeClient.performWindowActionSync(target.windowId, BridgeProtocol.WinAction.MINIMIZE, grant)
        }
        if (!accepted) return WorkspaceQuickState.FAILED
        return awaitWindow { selected.find(it)?.isMinimized == true }
    }

    private suspend fun focus(target: CompositorWindow): WorkspaceQuickState {
        val id = target.windowId
        if (actualApp(target, target.appKey)) return WorkspaceQuickState.OK
        WorkspaceWindowActions.focus(ui, target)
        return awaitWindow { candidate -> candidate.windows.any {
            it.windowId == id && actualApp(it, target.appKey)
        } && !ui.stage.busy }
    }

    private suspend fun switchGroup(group: StageTaskGroup): WorkspaceQuickState {
        val groups = ui.stage.groups ?: return WorkspaceQuickState.STALE
        if (groups.groups.none { it == group }) return WorkspaceQuickState.STALE
        if (groups.activeId == group.id && group.deferred.isEmpty()) return WorkspaceQuickState.OK
        ui.stage.switchRequest = StageGroupSwitchRequest(group.id)
        val result = awaitWindow {
            val selected = ui.stage.groups?.active?.takeIf { it.id == group.id }
            selected != null && !ui.stage.busy && ui.stage.switchRequest == null &&
                (selected.deferred.isEmpty() || ui.stage.failedRestoreGroup == group.id)
        }
        return if (result == WorkspaceQuickState.OK && ui.stage.groups?.active?.deferred?.isNotEmpty() == true)
            WorkspaceQuickState.PARTIAL else result
    }

    private suspend fun restoreLayout(layout: io.github.lengsukq.opaldesk.prefs.SavedTaskLayoutPreset): WorkspaceQuickState {
        if (layout.snapshot.mode != ui.memory.mode || WorkspaceMemoryStore.stateFlow.value.templates.none { it == layout })
            return WorkspaceQuickState.STALE
        val completed = CompletableDeferred<Boolean>()
        if (!WorkspaceMemoryActions.request(boundary.workspace.slot, layout.snapshot, grant.generation,
                expectedMode = layout.snapshot.mode, expectedRevision = boundary.workspace.revision,
                completion = { completed.complete(it) })) return WorkspaceQuickState.BUSY
        return if (completed.await()) WorkspaceQuickState.OK else WorkspaceQuickState.PARTIAL
    }

    private fun actualApp(window: CompositorWindow, appKey: String): Boolean =
        window.appKey == appKey && window.focused && !window.isMinimized && window.isLive && window.taskVerified &&
            StageLaunchController.confirmed(scene, window.windowId, appKey)

    private suspend fun awaitWindow(confirmed: (CompositorScene) -> Boolean): WorkspaceQuickState =
        withTimeoutOrNull(11_000L) {
            while (live()) {
                if (confirmed(scene)) return@withTimeoutOrNull WorkspaceQuickState.OK
                delay(60L)
            }
            WorkspaceQuickState.STALE
        } ?: WorkspaceQuickState.PARTIAL
}
