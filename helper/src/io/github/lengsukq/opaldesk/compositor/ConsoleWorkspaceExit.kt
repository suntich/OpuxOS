package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import io.github.lengsukq.opaldesk.DesktopExitSession
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ConsoleExitOrigin(
    val desktop: DesktopExitSession,
    val workspace: WorkspaceExitOrigin,
    val canSaveLayout: Boolean,
)

/** Console window records alone do not authorize taking a new layout snapshot. */
internal object ConsoleWorkspaceExit {
    fun origin(targetKey: String, profile: ProfileStoreState = ProfileConfigStore.stateFlow.value): ConsoleExitOrigin {
        val desktop = DesktopSessionCoordinator.exitSession()
        val owner = WorkspaceMemoryExit.consoleLayoutOwner()?.takeIf { it.grant == desktop.grant }
        val mode = owner?.let(WorkspaceMemoryExit::consoleWorkspaceMode)
            ?: DesktopSessionCoordinator.liveWorkspaceMode.value ?: profile.workingConfig.startupMode
        return ConsoleExitOrigin(desktop,
            WorkspaceExitOrigin(desktop.grant, profile.activeSlotId, profile.loadRevision, owner?.target ?: targetKey, mode),
            canSaveLayout = owner != null)
    }

    suspend fun save(
        ctx: Context, target: Int, includeLayout: Boolean, expected: ConsoleExitOrigin, displayKey: () -> String,
    ): Boolean {
        fun isUnchanged() = expected == origin(displayKey())
        if (!isUnchanged()) return rejected(ExitSaveFailure.DIALOG_OWNER_CHANGED, includeLayout, expected)
        if (expected.canSaveLayout) {
            val owner = WorkspaceMemoryExit.consoleLayoutOwner()
                ?: return rejected(ExitSaveFailure.RENDERER_NOT_READY, includeLayout, expected)
            val mode = WorkspaceMemoryExit.consoleWorkspaceMode(owner)
            if (mode == null || !expected.workspace.accepts(owner, mode))
                return rejected(ExitSaveFailure.DIALOG_OWNER_CHANGED, includeLayout, expected)
            return WorkspaceMemoryExit.save(ctx, target, includeLayout, expected.workspace.target, owner) != null
        }
        if (includeLayout) return rejected(ExitSaveFailure.LAYOUT_WITHOUT_RENDERER, true, expected)
        return saveConfiguration(ctx, target, expected, ::isUnchanged)
    }

    private suspend fun saveConfiguration(
        ctx: Context, target: Int, expected: ConsoleExitOrigin, isUnchanged: () -> Boolean,
    ): Boolean = try {
        withContext(Dispatchers.IO) {
            ProfileConfigStore.saveWorkingToSlot(ctx, target, saveCurrentLayout = false,
                bindTargetKey = expected.workspace.target, workspaceMode = expected.workspace.mode,
                preserveSavedWorkspace = true, confirmBeforePersist = { if (!isUnchanged()) throw ExitOriginChanged() })
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: ExitOriginChanged) {
        rejected(ExitSaveFailure.DIALOG_OWNER_CHANGED, false, expected)
    } catch (_: Exception) {
        rejected(ExitSaveFailure.PROFILE_SAVE_FAILED, false, expected)
    }

    suspend fun skip(ctx: Context, expected: ConsoleExitOrigin, targetKey: String): Boolean {
        if (expected != origin(targetKey)) return rejected(ExitSaveFailure.DIALOG_OWNER_CHANGED, false, expected)
        if (!expected.canSaveLayout) return true // Do not touch another renderer's draft.
        return WorkspaceMemoryExit.consoleLayoutOwner()?.let { WorkspaceMemoryExit.skip(ctx, it) } == true
    }

    private fun rejected(reason: ExitSaveFailure, include: Boolean, expected: ConsoleExitOrigin): Boolean {
        WorkspaceExitSaveLog.failure(reason, include, expected.workspace.mode)
        return false
    }
    private class ExitOriginChanged : IllegalStateException()
}
