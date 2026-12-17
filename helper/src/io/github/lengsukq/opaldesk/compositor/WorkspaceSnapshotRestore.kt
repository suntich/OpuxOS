package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.*
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import kotlinx.coroutines.*

/** Sequential reservations. The lease, never a package lookup or a "normal" launch, is the authority. */
internal suspend fun WorkspaceMemorySession.replayMissing(
    lease: WorkspaceReplay.Lease,
    entries: List<SavedLayoutWindow>,
    frame: (SavedLayoutWindow) -> WindowRect?,
    current: () -> Boolean,
    confirmed: (SavedLayoutWindow, Int, WindowRect) -> Unit,
): Boolean {
    var complete = true
    for (entry in entries) {
        if (!current()) return false
        if (!WorkspaceSnapshotPolicy.launchable(entry)) continue
        val occupied = lease.initial.windows.filter { WorkspaceReplay.sameSlot(it, entry) }
        if (occupied.isNotEmpty()) {
            if (occupied.size != 1 || !StageSlotPolicy.matchesInstance(occupied.first(), entry)) complete = false
            continue
        }
        val rect = frame(entry)?.takeUnless { it.isEmpty } ?: return false
        val presentation = when (mode) {
            WorkspaceLaunchMode.STAGE -> BridgeProtocol.Presentation.STAGE_AREA
            WorkspaceLaunchMode.MULTITASK -> BridgeProtocol.Presentation.MULTITASK_AREA
            WorkspaceLaunchMode.DESKTOP -> entry.presentation
        }
        val result = WorkspaceReplay.create(lease, entry.copy(presentation = presentation), rect, current)
        val id = result.windowId
        if (id <= 0) {
            complete = false
            if (result.reason in setOf("changed", "unavailable", "budget", "inactive")) break
            continue
        }
        var accepted = false
        try {
            accepted = WorkspaceReplay.awaitConfirmed(lease, id, current)
            if (accepted && current()) confirmed(entry, id, rect) else complete = false
        } finally {
            if (!accepted) withContext(NonCancellable) { WorkspaceReplay.discard(lease, id) }
        }
    }
    return complete && current()
}

private fun WorkspaceMemorySession.multiPlan(snapshot: WorkspaceSnapshot, owner: WorkspaceBinding,
    density: Float, ids: List<Int>, page: Int, focus: Int? = null) =
    MultitaskLayoutPolicy.plan(owner.width, owner.height, density, ui.windowTopInsetDp, ids, page,
        MultitaskPreset.entries.firstOrNull { it.name == snapshot.preset } ?: MultitaskPreset.AUTO, focus,
        custom = MultitaskGrid.fromKey(snapshot.preset), splitPermille = snapshot.splitPermille)

private fun WorkspaceMemorySession.restoreMulti(snapshot: WorkspaceSnapshot, owner: WorkspaceBinding,
    density: Float, scene: CompositorScene, warm: Boolean) {
    val state = ui.multitask
    val ids = WorkspaceSnapshotPolicy.restoreOrder(snapshot, scene)
    fun id(key: String?) = scene.windows.singleOrNull { WorkspaceSnapshotPolicy.key(it) == key && it.windowId in ids }?.windowId
    val focus = if (warm) scene.focusedWindow?.windowId else id(snapshot.focusKey)
    val page = WorkspaceSnapshotPolicy.anchoredPage(snapshot, id(snapshot.pageAnchor)) {
        multiPlan(snapshot, owner, density, ids, it, focus)
    }
    val plan = multiPlan(snapshot, owner, density, ids, page, focus) ?: return
    state.order = ids
    state.applyPreset(plan.custom?.key() ?: snapshot.preset?.takeIf(MultitaskLayoutBook::isBuiltin) ?: MultitaskPreset.AUTO.name)
    if (state.requestedPreset.isStacked) state.restoredSplitPermille = snapshot.splitPermille
    state.page = plan.page
    state.lastMainFocus = plan.primary
    // Preserve both primaries even when the last-created task in the daemon is a rail app.
    state.restoredMain = if (warm) null else plan.primary
}

/** Bind surviving tasks to fresh IDs without applying a transition or resurrecting missing apps. */
private fun WorkspaceMemorySession.bindStage(snapshot: SavedStageWorkspace?, scene: CompositorScene, warm: Boolean) {
    val stage = ui.stage
    val area = stage.workArea ?: return
    val surviving = scene.windows.map { it.windowId }.toSet()
    val prior = stage.groups
    if (warm && prior != null && prior.coversScene(surviving, scene.visibleWindows.mapTo(mutableSetOf()) { it.windowId })) return
    val plan = StageSlotPolicy.prepare(snapshot ?: SavedStageWorkspace(), scene, area, prior,
        preserveDormant = true) { "Group $it" }
    val groups = plan.groups
    val visible = scene.visibleWindows.map { it.windowId }.toSet()
    val activeId = if (warm) groups.groups.firstOrNull { scene.focusedWindow?.windowId in it.windows }?.id
        ?: groups.activeId else groups.activeId
    val rebound = if (!warm) groups else groups.copy(activeId = activeId, groups = groups.groups.map { group ->
        // What is actually on screen wins over the snapshot, including manually added extras.
        group.copy(windows = if (group.id == activeId) group.windows + visible else group.windows - visible,
            deferred = emptyList())
    }.filter { it.hasMembers || it.id == activeId })
    stage.clearTransientRequests()
    stage.groups = rebound
    stage.savedLayouts.clear()
    stage.layoutStamps.clear()
    stage.layoutFailures.clear()
    stage.managedWindows.clear()
    stage.managedWindows.addAll(scene.windows.filter { it.stageFrame || it.stageParked }.map { it.windowId })
    rebound.groups.forEach { group ->
        val frames = scene.windows.filter { it.windowId in group.windows }.associate { it.windowId to it.frame }
        stage.savedLayouts[group.id] = StageSavedLayout(area, frames,
            scene.focusedWindow?.windowId?.takeIf { it in group.windows } ?: plan.layouts[group.id]?.focusId, true)
    }
    stage.layoutStamps[activeId] = StageLayoutStamp(area, visible intersect rebound.active.windows)
}

/** Explicit templates may reposition only exact, still-live instances. No automatic traffic on warm attach. */
private suspend fun applyDesktopTemplate(snapshot: WorkspaceSnapshot, initial: CompositorScene,
    owner: WorkspaceBinding, current: () -> Boolean): Boolean {
    for (entry in WorkspaceSnapshotPolicy.requests(snapshot)) {
        val original = initial.windows.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) } ?: continue
        if (!original.isLive || original.isMinimized || original.isFullscreen || !original.taskVerified) continue
        val scene = owner.fresh() ?: return false
        val win = scene.windows.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) } ?: return false
        if (!current() || win.windowId != original.windowId || win.taskId != original.taskId ||
            win.displayId != original.displayId || !win.taskVerified || !win.isLive || win.isMinimized ||
            win.stageFrame || win.multitaskFrame == true || win.isFullscreen) return false
        val frame = WorkspaceSnapshotPolicy.desktopFrame(entry, scene)
        if (frame == win.frame && entry.presentation == win.presentation) continue
        val ok = withContext(Dispatchers.IO) {
            BridgeClient.updateWindowFrameSync(win.windowId, frame.left, frame.top, frame.right, frame.bottom,
                entry.presentation, owner.grant)
        }
        if (!ok) return false
    }
    return current()
}

internal suspend fun WorkspaceMemorySession.applySnapshot(owner: WorkspaceBinding, lease: WorkspaceReplay.Lease,
    snapshot: WorkspaceSnapshot?, manual: Boolean, density: Float, current: () -> Boolean): Boolean {
    val initial = lease.initial
    if (!current()) return false
    if (!manual && initial.windows.isNotEmpty()) {
        // Do not run any window command, not even focus, when reconnecting to a live workspace.
        freeze(initial)
        if (ui.stageRequested) bindStage(snapshot?.stage, initial, warm = true)
        if (ui.multitaskRequested) {
            // Adopt native transient ownership in place. Without this, the first touch after
            // renderer recreation would restore and resize every live app unnecessarily.
            val state = ui.multitask
            val adopted = initial.windows.filter { it.multitaskFrame == true && !it.stageFrame }.associate { w ->
                val fit = MultitaskFit(w.windowId, w.appKey, w.frame, owner.grant.generation)
                val prior = state.originals[w.windowId]?.takeIf { it.fit.ownedBy(w, owner.grant.generation) }
                w.windowId to (prior ?: MultitaskOriginal(fit, w.frame, w.presentation, hasDesktopFrame = false))
            }
            state.originals = adopted
            if (snapshot != null && state.order.isEmpty()) restoreMulti(snapshot, owner, density, initial, warm = true)
        }
        return true
    }
    if (snapshot == null) return !manual
    if (mode != snapshot.mode || !lease.canCreate) return false
    val entries = WorkspaceSnapshotPolicy.requests(snapshot)
    val budget = minOf(initial.softVdBudget, initial.maxVdCount) - initial.activeVdCount
    val expected = initial.visibleWindows.size + entries.count { entry ->
        initial.windows.none { WorkspaceReplay.sameSlot(it, entry) }
    }.coerceAtMost(budget.coerceAtLeast(0))
    val multi = if (ui.multitaskRequested)
        multiPlan(snapshot, owner, density, (1..expected).toList(), snapshot.page) else null
    val area = ui.stage.workArea
    val focus = snapshot.stage?.let { stage -> stage.groups.firstOrNull { it.id == stage.activeGroupId }?.focusAppKey }
    var focusId: Int? = null
    var complete = replayMissing(lease, entries, frame = { entry ->
        when (snapshot.mode) {
            WorkspaceLaunchMode.STAGE -> area?.let { StageSlotPolicy.frame(entry, it) }
            WorkspaceLaunchMode.MULTITASK -> {
                // Requests are in saved pane order. Do not briefly launch a lower-pane app
                // at the pinned video's aspect before restoring its actual fit.
                if (multi?.split != null && entry != entries.firstOrNull()) multi.slots[2] ?: multi.main else multi?.main
            }
            WorkspaceLaunchMode.DESKTOP -> WorkspaceSnapshotPolicy.desktopFrame(entry, initial)
        }
    }, current = current) { entry, id, rect ->
        if (entry.geometryMemoryKey == snapshot.focusKey || StageSlotPolicy.key(entry) == focus ||
            snapshot.focusKey == null && focus == null && (focusId == null || !ui.multitaskRequested)) focusId = id
        if (ui.stageRequested) ui.stage.managedWindows.add(id)
        if (ui.multitaskRequested) {
            val fit = MultitaskFit(id, StageSlotPolicy.key(entry), rect, owner.grant.generation)
            ui.multitask.originals += id to MultitaskOriginal(fit, rect, BridgeProtocol.Presentation.FLOATING, hasDesktopFrame = false)
        }
    }
    if (!current()) return false
    val scene = owner.fresh() ?: return false
    if (!current()) return false
    if (snapshot.mode != WorkspaceLaunchMode.STAGE)
        dormant[key()] = snapshot.windows.filterNot(WorkspaceSnapshotPolicy::launchable)
    when (snapshot.mode) {
        WorkspaceLaunchMode.DESKTOP -> if (manual && initial.windows.isNotEmpty() &&
            !applyDesktopTemplate(snapshot, initial, owner, current)) complete = false
        WorkspaceLaunchMode.MULTITASK -> restoreMulti(snapshot, owner, density, scene, warm = false)
        WorkspaceLaunchMode.STAGE -> {
            if (manual && initial.windows.isNotEmpty()) {
                // Existing Stage transition owns park/unpark and rollback. Missing entries were
                // already reserved against the original scene; never launch a second time here.
                ui.stage.slotRestore = snapshot.stage
                val done = withTimeoutOrNull(6_000L) {
                    while (current() && (ui.stage.slotRestore != null || ui.stage.busy)) delay(32)
                    current() && ui.stage.failedSlotRevision == null
                } == true
                if (!done) complete = false
            } else bindStage(snapshot.stage, scene, warm = false)
        }
    }
    if (current() && initial.windows.isEmpty()) focusId?.let { WorkspaceReplay.focus(lease, it) }
    return complete && current()
}
