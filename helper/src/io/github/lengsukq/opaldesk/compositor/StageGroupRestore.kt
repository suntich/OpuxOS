package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.WorkspaceReplay
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job

/** A tap on a dormant group is a new explicit request. Never revive a minimized or hibernated member. */
internal suspend fun restoreStageGroup(ui: WorkspaceUiState, groups: StageTaskGroups, area: WindowRect, onPartial: () -> Unit) {
    val session = ui.memory
    val owner = session.binding ?: return
    val group = groups.active
    val epoch = session.epoch
    val job = currentCoroutineContext().job
    val key = session.key()
    fun current() = job.isActive && session.epoch == epoch && session.current(owner) && !session.busy &&
        ui.stageRequested && ui.stage.workArea == area && ui.stage.groups?.activeId == group.id
    if (!current()) return
    val lease = WorkspaceReplay.begin(owner.grant, owner.width, owner.height, allowNonEmpty = true)
    if (lease == null || !current()) {
        lease?.let(WorkspaceReplay::cancel)
        if (current()) { ui.stage.failedRestoreGroup = group.id; onPartial() }
        return
    }
    session.activeLease = lease
    var complete = false
    try {
        val entries = group.deferred.sortedBy { it.zOrder }.filter(WorkspaceSnapshotPolicy::launchable)
        val missing = entries.filter { e -> lease.initial.windows.none { WorkspaceReplay.sameSlot(it, e) } }
        val old = ui.stage.savedLayouts[group.id]
        val frames = old?.frames?.mapValues { StageWorkspaceLayout.remap(it.value, old.area, area) }.orEmpty().toMutableMap()
        var focusId = old?.focusId
        val accepted = session.replayMissing(lease, missing, { StageSlotPolicy.frame(it, area) }, ::current) { entry, id, frame ->
            val latest = ui.stage.groups ?: return@replayMissing
            val active = latest.active
            frames[id] = frame
            if (StageSlotPolicy.key(entry) == group.deferredFocusKey) focusId = id
            ui.stage.managedWindows.add(id)
            ui.stage.groups = latest.copy(groups = latest.groups.map {
                if (it.id == active.id) it.copy(windows = it.windows + id, deferred = it.deferred - entry) else it
            })
            ui.stage.savedLayouts[group.id] = StageSavedLayout(area, frames.toMap(), focusId, true)
        }
        if (!current()) return
        val scene = owner.fresh() ?: return
        if (!current()) return
        val visible = scene.visibleWindows.filter { it.windowId in frames }.map { it.windowId }.toSet()
        if (visible.isNotEmpty()) ui.stage.layoutStamps[group.id] = StageLayoutStamp(area, visible)
        if (lease.initial.windows.isEmpty() && focusId != null) WorkspaceReplay.focus(lease, requireNotNull(focusId))
        complete = accepted && missing.size == entries.size
    } finally {
        WorkspaceReplay.cancel(lease)
        if (session.activeLease === lease) session.activeLease = null
        if (!complete) {
            session.guard(key, true)
            if (current()) {
                ui.stage.failedRestoreGroup = group.id
                onPartial()
            }
        }
    }
}
