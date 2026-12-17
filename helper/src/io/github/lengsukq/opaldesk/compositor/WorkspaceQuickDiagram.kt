package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.WorkspaceSnapshot
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

private const val MAX_DIAGRAM_TILES = 10
private const val GROUP_SPACING_DP = 8

internal fun workspaceQuickLayoutDiagram(snapshot: WorkspaceSnapshot, owner: WorkspaceBinding, density: Float,
    topInsetDp: Float, stageArea: WindowRect? = null): List<List<Float>> {
    if (snapshot.mode == WorkspaceLaunchMode.MULTITASK) {
        val preset = MultitaskPreset.entries.firstOrNull { it.name == snapshot.preset } ?: MultitaskPreset.AUTO
        val layout = MultitaskLayoutPolicy.plan(owner.width, owner.height, density, topInsetDp,
            (1..snapshot.members.size).toList(), snapshot.page, preset, custom = MultitaskGrid.fromKey(snapshot.preset),
            splitPermille = snapshot.splitPermille)
        return layout?.slots?.values.orEmpty().map { it.normalized(owner) }.checked()
    }
    if (snapshot.mode != WorkspaceLaunchMode.STAGE) return snapshot.windows.map { it.normalized() }.checked()
    val stage = snapshot.stage ?: return emptyList()
    val area = stageArea ?: return emptyList()
    val group = stage.groups.firstOrNull { it.id == stage.activeGroupId } ?: stage.groups.firstOrNull()
    return group?.windows.orEmpty().map { StageSlotPolicy.frame(it, area).normalized(owner) }.checked()
}

internal fun workspaceQuickGroupDiagram(
    group: StageTaskGroup, scene: CompositorScene, owner: WorkspaceBinding, area: WindowRect?,
    remembered: StageSavedLayout?, density: Float, active: Boolean,
): List<List<Float>> {
    if (area == null || area.isEmpty || !density.isFinite() || density <= 0) return emptyList()
    val windows = scene.windows.filter { it.windowId in group.windows }
    val visible = windows.filterNot { it.isMinimized || it.isHibernated }
    val committed = active && visible.isNotEmpty() && visible.all(StageLaunchPolicy::owns)
    val frames = if (committed) visible.map { it.frame }
        else StageWorkspaceLayout.planRemembered(windows.map { it.windowId }.sorted(),
            area, (GROUP_SPACING_DP * density).roundToInt(), remembered).values.toList()
    // Saved Stage ratios belong to its usable area, not the whole receiver canvas.
    return (frames + group.deferred.map { StageSlotPolicy.frame(it, area) })
        .map { it.normalized(owner) }.checked()
}

private fun SavedLayoutWindow.normalized() = listOf(leftRatio, topRatio, rightRatio, bottomRatio)

private fun WindowRect.normalized(owner: WorkspaceBinding) = listOf(
    left / owner.width.toFloat(), top / owner.height.toFloat(),
    right / owner.width.toFloat(), bottom / owner.height.toFloat(),
)

/** This field carries coarse geometry only; no window IDs, pixels or app metadata. */
private fun List<List<Float>>.checked() = asSequence().filter { rect -> rect.all(Float::isFinite) }
    .map { rect -> rect.map { (it.coerceIn(0f, 1f) * 100).roundToInt() / 100f } }
    .filter { it[2] > it[0] && it[3] > it[1] }.distinct().take(MAX_DIAGRAM_TILES).toList()

internal data class WorkspaceQuickRecent(val groups: List<Int> = emptyList(), val layouts: List<String> = emptyList()) {
    fun record(selection: WorkspaceQuickSelection): WorkspaceQuickRecent = when (selection) {
        is WorkspaceQuickSelection.Group -> copy(groups = groups.promote(selection.group.id))
        is WorkspaceQuickSelection.Layout -> copy(layouts = layouts.promote(selection.template.id))
        else -> this
    }

    private fun <T> List<T>.promote(id: T) = (listOf(id) + filterNot { it == id }).take(4)
}

internal fun <T> List<T>.rank(id: T) = indexOf(id).takeIf { it >= 0 } ?: Int.MAX_VALUE
