package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import io.github.lengsukq.opaldesk.*
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import kotlinx.coroutines.Job

/** No cached scene can establish ownership. Only bind after target matching and renderer ACK. */
internal data class WorkspaceBinding(
    val grant: DesktopRenderGrant,
    val slot: Int,
    val revision: Long,
    val target: String,
    val local: Boolean,
    val width: Int,
    val height: Int,
) {
    fun valid(): Boolean {
        val profile = ProfileConfigStore.stateFlow.value
        val remote = BridgeClient.remoteStatusFlow.value
        return profile.activeSlotId == slot && profile.loadRevision == revision &&
            BridgeClient.statusFlow.value.connected && DesktopSessionCoordinator.isCurrent(grant) &&
            (!local || !remote.connected && !remote.moonlightActive)
    }

    suspend fun fresh() = WorkspaceReplay.fresh(grant, width, height)
}

/** Only a close covering the last observed members may turn a fresh empty scene into a tombstone. */
internal data class WorkspaceCloseEvidence(val mode: WorkspaceLaunchMode, val ids: Set<Int>, val expiresAt: Long) {
    fun confirms(mode: WorkspaceLaunchMode, scene: CompositorScene, now: Long): Boolean =
        this.mode == mode && ids.isNotEmpty() && scene.windows.isEmpty() && now <= expiresAt

    companion object {
        fun record(mode: WorkspaceLaunchMode, all: Set<Int>, closing: Set<Int>, now: Long): WorkspaceCloseEvidence? =
            if (all.isNotEmpty() && closing.containsAll(all)) WorkspaceCloseEvidence(mode, all, now + 5_000L) else null
    }
}

/** Read-only reattachment is temporary, not a permanent veto on layout changes. */
internal class WarmWorkspace(private val mode: WorkspaceMode, scene: CompositorScene) {
    private val width = scene.canvasWidth
    private val height = scene.canvasHeight
    private data class Member(val key: String, val independent: Boolean, val display: Int, val task: Int,
        val parked: Boolean, val minimized: Boolean, val sleeping: Boolean)
    private fun member(w: CompositorWindow) = Member(WorkspaceSnapshotPolicy.key(w), w.independentTask,
        w.displayId, w.taskId, w.stageParked, w.isMinimized, w.isHibernated)
    private val windows = scene.windows.associate { it.windowId to member(it) }
    fun matches(current: WorkspaceMode, scene: CompositorScene): Boolean =
        mode == current && scene.canvasWidth == width && scene.canvasHeight == height &&
            scene.windows.size == windows.size && scene.windows.all { windows[it.windowId] == member(it) }
}

@Stable
internal class WorkspaceMemorySession(val ui: WorkspaceUiState) {
    var readyGrant by mutableStateOf<DesktopRenderGrant?>(null)
    var ackAttempt = 0L
    var binding by mutableStateOf<WorkspaceBinding?>(null)
    var busy by mutableStateOf(false)
    var switching by mutableStateOf(false)
    var exiting by mutableStateOf(false)
    var authoritative by mutableStateOf(false)
    var close by mutableStateOf<WorkspaceCloseEvidence?>(null)
    var epoch = 0L
    var operation = 0L
    private var slot: Int? = null
    private val closing = mutableMapOf<Int, Long>()
    fun moveToSlot(next: Int) {
        if (slot != null && slot != next) {
            ui.multitask.order = emptyList()
            ui.multitask.page = 0
            ui.multitask.overrideKey = null
            ui.multitask.restoredSplitPermille = null
            ui.multitask.leaveMode()
            ui.multitask.lastMainFocus = null
            ui.multitask.pickerOpen = false
            ui.multitask.restoredMain = null
            ui.stage.clearTransientRequests()
            ui.stage.slotRestore = null
            closing.clear()
            // Groups may contain private deferred entries from the previous slot. The daemon
            // keeps its live windows; bind them afresh instead of carrying over old memberships.
            ui.stage.groups = null
            ui.stage.savedLayouts.clear()
            ui.stage.layoutStamps.clear()
            ui.stage.layoutFailures.clear()
        }
        slot = next
    }
    val ownDraft = mutableStateMapOf<WorkspaceMemoryKey, WorkspaceSnapshot>()
    var activeLease: WorkspaceReplay.Lease? = null
    var draftJob: Job? = null
    private var warm by mutableStateOf<WarmWorkspace?>(null)
    var lastOwner: WorkspaceBinding? = null
    private val previousDrafts = mutableMapOf<WorkspaceMemoryKey, WorkspaceSnapshot>()
    private val loadedKeys = mutableSetOf<WorkspaceMemoryKey>()
    fun protectPriorDrafts(owner: WorkspaceBinding, state: WorkspaceMemoryState) {
        for (mode in WorkspaceLaunchMode.entries) {
            val key = WorkspaceMemoryKey(owner.slot, mode)
            if (loadedKeys.add(key)) state.entry(owner.slot, mode).draft?.let { previousDrafts[key] = it }
        }
    }
    private val protected = mutableStateMapOf<WorkspaceMemoryKey, Long>()
    val dormant = mutableStateMapOf<WorkspaceMemoryKey, List<SavedLayoutWindow>>()
    val mode: WorkspaceLaunchMode get() = WorkspaceLaunchMode.valueOf(ui.workMode.name)

    fun key(mode: WorkspaceLaunchMode = this.mode) = WorkspaceMemoryKey(binding?.slot ?: -1, mode)
    fun guard(key: WorkspaceMemoryKey, value: Boolean) {
        if (value) protected[key] = WorkspaceMemoryStore.draftTicket(key.slotId, key.mode) else protected.remove(key)
    }
    /** Waiting for a scene alone cannot damage a snapshot, so it must not lock normal saving. */
    fun guardInterrupted(key: WorkspaceMemoryKey, attempted: WorkspaceSnapshot?) {
        if (attempted != null && attempted.mode == key.mode) guard(key, true)
    }
    fun protected(current: WorkspaceMemoryKey = key()): Boolean {
        val entry = WorkspaceMemoryStore.stateFlow.value.entry(current.slotId, current.mode)
        val interrupted = protected[current]?.let { ticket ->
            !entry.cleared || ticket == WorkspaceMemoryStore.draftTicket(current.slotId, current.mode)
        } == true
        val draft = entry.draft
        return interrupted || draft != null && draft == previousDrafts[current] && draft != ownDraft[current]
    }
    fun current(owner: WorkspaceBinding) = !exiting && binding == owner && readyGrant == owner.grant && owner.valid()

    fun onInput() {
        epoch++
        unfreeze()
        ui.multitask.restoredMain = null
        activeLease?.let(WorkspaceReplay::cancel)
    }

    fun changingMode() {
        if (!switching) onInput()
        close = null
        closing.clear()
        warm = null
        ui.multitask.restoredMain = null
        ui.stage.deferredPermit = null
    }

    fun freeze(scene: CompositorScene) {
        val previous = lastOwner
        val next = binding
        // Resizing an existing renderer must reflow its live layout, not freeze old dimensions.
        warm = if (previous != null && next != null && previous.grant == next.grant &&
            (previous.width != next.width || previous.height != next.height)) null else WarmWorkspace(ui.workMode, scene)
    }

    fun reconcileWarm(scene: CompositorScene) {
        if (!busy && warm?.matches(ui.workMode, scene) == false) unfreeze()
    }

    fun holdFrames(ui: WorkspaceUiState, scene: CompositorScene, owner: WorkspaceMode): Boolean {
        if (binding == null) return true
        // Let only the *outgoing* host release its own temporary frames during an explicit switch.
        if (busy) return !switching || ui.workMode == owner
        if (!authoritative) return true
        return warm?.matches(ui.workMode, scene) == true
    }

    fun unfreeze() { warm = null }

    fun settled(): Boolean = authoritative && !busy && !switching && !exiting &&
        !ui.stage.busy && ui.stage.slotRestore == null && ui.stage.linkedPreview.isEmpty() &&
        !ui.multitask.busy && !ui.multitask.launchInProgress && !ui.multitask.interacting &&
        (ui.stageRequested || ui.stage.groups == null) && (ui.multitaskRequested || !ui.multitask.ownsFrame)

    fun capture(ctx: Context, scene: CompositorScene): WorkspaceSnapshot? {
        val stage = if (ui.stageRequested) {
            val groups = ui.stage.groups ?: return null
            val area = ui.stage.workArea?.takeIf { it.width >= 260 && it.height >= 260 } ?: return null
            val ids = groups.groups.flatMap { it.windows }
            if (!groups.coversScene(scene.windows.mapTo(mutableSetOf()) { it.windowId },
                    scene.visibleWindows.mapTo(mutableSetOf()) { it.windowId })) return null
            StageSlotPolicy.capture(groups, scene, area, ui.stage.savedLayouts, StageModePrefs.current(ctx))
                .takeIf { it.windowCount == ids.size + groups.groups.sumOf { g -> g.deferred.size } } ?: return null
        } else null
        val layout = ui.multitask.currentLayout.takeIf { ui.multitaskRequested }
        if (ui.multitaskRequested && scene.visibleWindows.isNotEmpty() && (layout == null ||
            layout.order.toSet() != scene.visibleWindows.map { it.windowId }.toSet())) return null
        return WorkspaceSnapshotPolicy.capture(scene, mode, stage, ui.multitask.requestedPreset, layout, dormant[key()].orEmpty())
    }

    fun recordClose(ids: Set<Int>, allWindows: Boolean) {
        if (!authoritative || exiting || binding?.valid() != true) return
        val all = BridgeClient.sceneFlow.value.windows.map { it.windowId }.toSet()
        val now = SystemClock.elapsedRealtime()
        closing.entries.removeAll { it.key !in all || it.value < now }
        for (id in if (allWindows) all else ids) if (id in all) closing[id] = now + 3_000L
        close = WorkspaceCloseEvidence.record(mode, all, closing.keys, now)
    }
}
