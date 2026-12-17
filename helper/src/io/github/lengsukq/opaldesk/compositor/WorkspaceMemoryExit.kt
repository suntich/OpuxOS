package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import kotlinx.coroutines.*

/**
 * The dialog is tied to its original desktop, not to an exact canvas size or a ready bit
 * sampled while opening it. A late ACK or a reflow may update the binding within that scope.
 */
internal data class WorkspaceExitOrigin(
    val grant: DesktopRenderGrant?,
    val slot: Int,
    val revision: Long,
    val target: String,
    val mode: WorkspaceLaunchMode,
) {
    fun accepts(binding: WorkspaceBinding, currentMode: WorkspaceLaunchMode): Boolean =
        binding.grant == grant && binding.slot == slot && binding.revision == revision &&
            binding.target == target && currentMode == mode
}

/** The host console and the in-workspace exit modal share the same actual renderer and transaction. */
internal object WorkspaceMemoryExit {
    private var active: WorkspaceMemorySession? by mutableStateOf(null)
    fun currentBinding() = active?.binding

    fun consoleLayoutOwner(): WorkspaceBinding? {
        val session = active ?: return null
        return session.binding?.takeIf { session.current(it) && session.settled() }
    }

    fun consoleWorkspaceMode(owner: WorkspaceBinding): WorkspaceLaunchMode? =
        active?.takeIf { it.binding == owner }?.mode

    fun attach(session: WorkspaceMemorySession) { active = session }

    // Hardware key dispatch may be consumed before Compose receives a preview event.
    fun input(grant: io.github.lengsukq.opaldesk.DesktopRenderGrant?) {
        if (grant != null) active?.takeIf { it.binding?.grant == grant }?.onInput()
    }

    fun detach(session: WorkspaceMemorySession, generation: Long) {
        if (active !== session) return
        active = null
        WorkspaceMemoryActions.release(generation)
    }

    fun recordClose(ids: Set<Int>, allWindows: Boolean) { active?.recordClose(ids, allWindows) }

    /** An ordinary A → B → exit must not turn our A draft into a simulated process crash. */
    private fun settleOthers(ctx: Context, owner: WorkspaceBinding, mode: WorkspaceLaunchMode,
        own: Map<WorkspaceMemoryKey, WorkspaceSnapshot>, promote: Boolean): Boolean {
        for ((key, draft) in own) {
            if (key.slotId != owner.slot || key.mode == mode) continue
            if (!owner.valid()) return false
            // The store compares the exact stamped draft under its write lock. A later clear,
            // policy change or new renderer always wins over this retiring generation.
            if (!WorkspaceMemoryStore.settleDraft(ctx, owner.slot, key.mode, draft, promote)) {
                val current = WorkspaceMemoryStore.stateFlow.value.entry(owner.slot, key.mode)
                if (current.policy == WorkspaceMemoryPolicy.CONTINUE && current.draft == draft) return false
            }
        }
        return true
    }

    suspend fun skip(ctx: Context, expected: WorkspaceBinding?): Boolean {
        if (expected != currentBinding()) return false
        val session = active ?: return expected == null
        val owner = expected ?: return false
        if (!session.current(owner)) return false
        val mode = session.mode
        session.exiting = true
        session.onInput()
        var done = false
        fun valid() = active === session && owner == session.binding && owner.valid() && session.mode == mode
        try {
            session.draftJob?.cancelAndJoin()
            if (!valid()) return false
            WorkspaceMemoryActions.publish(owner.slot, owner.grant.generation, null)
            val own = session.ownDraft.toMap()
            done = withContext(Dispatchers.IO) {
                valid() && WorkspaceMemoryStore.skipOnce(ctx, owner.slot, mode, own[WorkspaceMemoryKey(owner.slot, mode)]) &&
                    settleOthers(ctx, owner, mode, own, promote = false)
            } && valid()
            return done
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        } finally {
            if (!done) session.exiting = false
        }
    }

    suspend fun saveFromDesktop(ctx: Context, target: Int, include: Boolean, session: WorkspaceMemorySession,
        origin: WorkspaceExitOrigin): WorkspaceProfileConfig? {
        val owner = session.binding ?: return failed(ExitSaveFailure.BINDING_NOT_READY, include, origin.mode)
        if (active !== session || !origin.accepts(owner, session.mode))
            return failed(ExitSaveFailure.DIALOG_OWNER_CHANGED, include, origin.mode)
        return save(ctx, target, include, origin.target, owner)
    }

    /** An unavailable, partial or stale renderer never replaces the last good snapshot. */
    internal suspend fun save(ctx: Context, target: Int, include: Boolean, targetKey: String,
        expected: WorkspaceBinding): WorkspaceProfileConfig? {
        if (expected != currentBinding()) return failed(ExitSaveFailure.RENDERER_CHANGED, include, active?.mode)
        val session = active
        val owner = session?.binding
        if (session == null || owner == null) return failed(ExitSaveFailure.RENDERER_CHANGED, include, null)
        val mode = session.mode
        fun reject(reason: ExitSaveFailure): Nothing? = failed(reason, include, mode)
        if (!session.current(owner)) return reject(ExitSaveFailure.RENDERER_NOT_READY)
        if (!session.settled()) return reject(ExitSaveFailure.WORKSPACE_NOT_SETTLED)
        if (include && session.protected()) return reject(ExitSaveFailure.PRIOR_DRAFT_PROTECTED)
        val key = session.key()
        val epoch = session.epoch
        val before = if (include) session.capture(ctx, BridgeClient.sceneFlow.value) else null
        session.exiting = true
        var committed = false
        fun valid() = active === session && session.binding == owner && owner.valid() &&
            session.mode == mode && session.epoch == epoch && !session.busy &&
            !session.ui.stage.busy && !session.ui.multitask.busy
        try {
            session.draftJob?.cancelAndJoin()
            if (!valid()) return reject(ExitSaveFailure.WORKSPACE_CHANGED_DURING_SAVE)
            val scene: CompositorScene? = if (include)
                owner.fresh() ?: return reject(ExitSaveFailure.FRESH_SCENE_UNAVAILABLE) else null
            if (!valid()) return reject(ExitSaveFailure.WORKSPACE_CHANGED_DURING_SAVE)
            val captured = scene?.let { session.capture(ctx, it) }
            if (before != captured) return reject(ExitSaveFailure.SNAPSHOT_CHANGED)
            if (scene != null && scene.windows.isNotEmpty() && captured == null)
                return reject(ExitSaveFailure.SNAPSHOT_INCOMPLETE)
            val empty = scene != null && session.close?.confirms(mode, scene, SystemClock.elapsedRealtime()) == true &&
                captured == null && session.ui.stage.groups?.groups.orEmpty().none { it.deferred.isNotEmpty() }
            val snapshot = captured?.copy(savedAtMs = System.currentTimeMillis())
            val own = session.ownDraft.toMap()
            val result = withContext(Dispatchers.IO) {
                BridgeClient.pullDaemonWindowBoundsSync()
                if (!valid()) return@withContext reject(ExitSaveFailure.WORKSPACE_CHANGED_DURING_SAVE)
                val expectedDraft = own[WorkspaceMemoryKey(target, mode)]
                val written = when {
                    !include -> WorkspaceMemoryStore.skipOnce(ctx, target, mode, expectedDraft)
                    empty && target == owner.slot -> WorkspaceMemoryStore.clear(ctx, target, mode)
                    snapshot != null -> WorkspaceMemoryStore.saveExplicit(ctx, target, snapshot, expectedDraft)
                    else -> true
                }
                if (!written) return@withContext reject(ExitSaveFailure.MEMORY_WRITE_REJECTED)
                if (!valid()) return@withContext reject(ExitSaveFailure.WORKSPACE_CHANGED_DURING_SAVE)
                if (target != owner.slot) own[key]?.let {
                    WorkspaceMemoryStore.settleDraft(ctx, owner.slot, mode, it, promote = false)
                }
                if (!settleOthers(ctx, owner, mode, own, promote = include))
                    return@withContext reject(ExitSaveFailure.OTHER_MODE_DRAFT_NOT_SETTLED)
                if (!valid()) return@withContext reject(ExitSaveFailure.WORKSPACE_CHANGED_DURING_SAVE)
                ProfileConfigStore.saveWorkingToSlot(ctx = ctx, targetSlotId = target,
                    scene = scene.takeIf { mode == WorkspaceLaunchMode.DESKTOP },
                    saveCurrentLayout = include && snapshot != null, bindTargetKey = owner.target.ifBlank { targetKey },
                    stageSnapshot = snapshot?.stage, workspaceMode = mode)
            }
            committed = result != null
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return reject(ExitSaveFailure.UNEXPECTED_SAVE_FAILURE)
        } finally {
            if (!committed) session.exiting = false
        }
    }

    private fun failed(reason: ExitSaveFailure, include: Boolean, mode: WorkspaceLaunchMode?): Nothing? {
        WorkspaceExitSaveLog.failure(reason, include, mode)
        return null
    }
}

/** Legacy Stage controls may read the live layout, never an old group's cached fallback. */
internal fun captureStageSlot(ui: WorkspaceUiState, scene: CompositorScene, ctx: Context): SavedStageWorkspace? =
    if (ui.stageRequested && ui.memory.settled()) ui.memory.capture(ctx, scene)?.stage else null
