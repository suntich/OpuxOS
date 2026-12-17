package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect

/** Resolve the same target before allocation that the post-launch Stage layout will own. */
internal object StageLaunchPolicy {
    // New daemon IDs are monotonic. The placeholder participates only in the local sorted plan.
    private const val NEXT_ID = Int.MAX_VALUE

    fun firstFrame(
        members: Collection<Int>, area: WindowRect, gap: Int, saved: StageSavedLayout?, vacancy: WindowRect?,
    ): WindowRect = vacancy ?: StageWorkspaceLayout.planRemembered(
        members.sorted() + NEXT_ID, area, gap, saved,
    ).getValue(NEXT_ID)

    fun owns(window: CompositorWindow): Boolean = window.stageFrame && window.multitaskFrame != true

    fun fitted(window: CompositorWindow, frame: WindowRect): Boolean =
        owns(window) && window.frame == frame

    /** Direct launches normally create a group; the drawer explicitly selects its destination. */
    fun directTarget(groups: StageTaskGroups): Int =
        if (groups.active.hasMembers && groups.groups.size < 16) StageTaskGroups.NEW_GROUP_TARGET
        else groups.activeId

    fun enqueue(ui: WorkspaceUiState, entry: InstalledAppEntry) {
        val stage = ui.stage
        val groups = stage.groups ?: return
        if (stage.busy || stage.catalogDrop != null || stage.catalogLaunch != null) return
        stage.catalogDrop = StageCatalogDrop(entry.appKey, directTarget(groups), directEntry = entry)
    }

    fun selectForRestore(
        planned: StageTransition, members: Set<Int>, existing: Set<Int>, visible: Set<Int>,
        selectedId: Int?, explicit: Boolean,
    ): StageTransition {
        val selected = selectedId?.takeIf { it in members && it in existing && it !in visible }
        return when {
            selected != null -> planned.copy(restore = planned.restore + selected)
            explicit && planned.restore.isEmpty() && members.none { it in visible } ->
                planned.copy(restore = members intersect existing)
            else -> planned
        }
    }
}
