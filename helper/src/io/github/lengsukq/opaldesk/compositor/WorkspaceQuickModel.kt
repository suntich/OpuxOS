package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.SavedTaskLayoutPreset
import io.github.lengsukq.opaldesk.prefs.WorkspaceMemoryStore
import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class WorkspaceQuickOp(val wire: String) {
    SNAPSHOT("snapshot"), LAUNCH("launch"), FOCUS("focus"), SWITCH_GROUP("switch_group"),
    RESTORE_LAYOUT("restore_layout"), MINIMIZE("minimize")
}

internal enum class WorkspaceQuickState(val wire: String) {
    OK("ok"), BUSY("busy"), STALE("stale"), UNSUPPORTED("unsupported"), FAILED("failed"), PARTIAL("partial")
}

internal data class WorkspaceQuickCommand(
    val op: WorkspaceQuickOp,
    val scope: String = "",
    val id: String = "",
    val confirmed: Boolean = false,
)

internal data class WorkspaceQuickRow(
    val id: String,
    val label: String,
    val detail: String = "",
    val active: Boolean = false,
    val app: InstalledAppEntry? = null,
    val diagram: List<List<Float>> = emptyList(),
) {
    fun json() = JSONObject().put("id", id).put("label", label).put("detail", detail).put("active", active)
        .apply { if (diagram.isNotEmpty()) put("diagram", JSONArray(diagram.map { JSONArray(it) })) }
}

internal data class WorkspaceQuickSnapshot(
    val scope: String,
    val mode: WorkspaceMode,
    val slotLabel: String,
    val apps: List<WorkspaceQuickRow>,
    val windows: List<WorkspaceQuickRow>,
    val groups: List<WorkspaceQuickRow>,
    val layouts: List<WorkspaceQuickRow>,
) {
    fun json() = JSONObject().put("scope", scope)
        .put("mode", when (mode) {
            WorkspaceMode.DESKTOP -> "dex"
            WorkspaceMode.STAGE -> "stage"
            WorkspaceMode.MULTITASK -> "multitask"
        })
        .put("slotLabel", slotLabel).put("apps", apps.json()).put("windows", windows.json())
        .put("groups", groups.json()).put("layouts", layouts.json())

    private fun List<WorkspaceQuickRow>.json() = JSONArray(map(WorkspaceQuickRow::json))
}

internal data class WorkspaceQuickResult(val state: WorkspaceQuickState, val snapshot: WorkspaceQuickSnapshot? = null) {
    fun json(requestId: String): String = JSONObject().put("requestId", requestId)
        .put("status", state.wire).apply { snapshot?.let { put("snapshot", it.json()) } }.toString()
}

internal sealed interface WorkspaceQuickSelection {
    data class App(val entry: InstalledAppEntry) : WorkspaceQuickSelection
    data class Window(val id: Int, val appKey: String, val instanceSlot: Int) : WorkspaceQuickSelection {
        fun find(scene: CompositorScene): CompositorWindow? = scene.windows.firstOrNull {
            it.windowId == id && it.appKey == appKey && it.geometryInstanceSlot == instanceSlot
        }
    }
    data class Group(val group: StageTaskGroup) : WorkspaceQuickSelection
    data class Layout(val template: SavedTaskLayoutPreset) : WorkspaceQuickSelection
}

internal data class WorkspaceQuickBoundary(val workspace: WorkspaceBinding, val mode: WorkspaceMode, val modeRevision: Long)

internal class WorkspaceQuickIssued(
    val snapshot: WorkspaceQuickSnapshot,
    val boundary: WorkspaceQuickBoundary,
    private val selections: Map<String, WorkspaceQuickSelection>,
) {
    fun select(command: WorkspaceQuickCommand, current: WorkspaceQuickBoundary): WorkspaceQuickSelection? {
        if (boundary != current || snapshot.scope != command.scope) return null
        return selections[command.id]?.takeIf {
            when (command.op) {
                WorkspaceQuickOp.LAUNCH -> it is WorkspaceQuickSelection.App
                WorkspaceQuickOp.FOCUS, WorkspaceQuickOp.MINIMIZE -> it is WorkspaceQuickSelection.Window
                WorkspaceQuickOp.SWITCH_GROUP -> boundary.mode == WorkspaceMode.STAGE && it is WorkspaceQuickSelection.Group
                WorkspaceQuickOp.RESTORE_LAYOUT -> command.confirmed && it is WorkspaceQuickSelection.Layout
                WorkspaceQuickOp.SNAPSHOT -> false
            }
        }
    }
}

internal object WorkspaceQuickCatalog {
    private const val MAX_APPS = 64
    private const val MAX_WINDOWS = 24
    private const val LABEL_LIMIT = 64
    private const val MAX_GROUPS_AND_LAYOUTS = 16
    private fun privateProfile(type: String, userId: Int) =
        AppProfileKey.normalizeProfileType(type, userId) == AppProfileKey.PROFILE_PRIVATE

    fun snapshot(ui: WorkspaceUiState, boundary: WorkspaceQuickBoundary, scene: CompositorScene,
        remote: Boolean, openCounts: Map<String, Int>, recent: WorkspaceQuickRecent, density: Float, profileBadge: (InstalledAppEntry) -> String): WorkspaceQuickIssued {
        val rows = linkedMapOf<String, WorkspaceQuickSelection>()
        val catalog = ui.allApps.filterNot { remote && privateProfile(it.profileType, it.userId) }.associateBy { it.appKey }
        val pinned = AppPrefs.dockPinnedFlow.value.mapNotNull(catalog::get)
        val windows = scene.windows.sortedWith(compareByDescending<CompositorWindow> { it.focused }.thenByDescending { it.zOrder })
            .filterNot { remote && privateProfile(it.profileType, it.userId) }.take(MAX_WINDOWS)
        val visible = windows.mapNotNull { catalog[it.appKey] }
        val familiar = catalog.values.filter { (openCounts[it.appKey] ?: 0) > 0 }.sortedByDescending { openCounts[it.appKey] }
        val apps = (pinned + visible + familiar + catalog.values).distinctBy { it.appKey }.take(MAX_APPS)
        val appRows = apps.mapIndexed { index, app ->
            val id = "a_$index"
            rows[id] = WorkspaceQuickSelection.App(app)
            WorkspaceQuickRow(id, safeLabel(app.label), safeLabel(profileBadge(app)), app = app)
        }
        val windowRows = windows.map { window ->
            val id = "w_${window.windowId}"
            val app = catalog[window.appKey]
            rows[id] = WorkspaceQuickSelection.Window(window.windowId, window.appKey, window.geometryInstanceSlot)
            WorkspaceQuickRow(id, safeLabel(app?.label ?: window.pkg.substringAfterLast('.')),
                app?.let { safeLabel(profileBadge(it)) }.orEmpty(), active = window.focused && !window.isMinimized, app = app)
        }
        val stage = ui.stage.groups.takeIf { boundary.mode == WorkspaceMode.STAGE }
        val groups = stage?.groups.orEmpty().filter { group ->
            group.hasMembers && (!remote || (group.deferred.none { it.userId != 0 } &&
                scene.windows.none { it.windowId in group.windows && privateProfile(it.profileType, it.userId) }))
        }.sortedBy { recent.groups.rank(it.id) }.take(MAX_GROUPS_AND_LAYOUTS).map {
            val id = "g_${it.id}"
            rows[id] = WorkspaceQuickSelection.Group(it)
            val active = it.id == stage?.activeId
            WorkspaceQuickRow(id, safeLabel(it.name), active = active,
                diagram = workspaceQuickGroupDiagram(it, scene, boundary.workspace, ui.stage.workArea,
                    ui.stage.savedLayouts[it.id], density, active))
        }
        val layouts = WorkspaceMemoryStore.stateFlow.value.templates.asSequence()
            .filter { it.snapshot.mode == ui.memory.mode && (!remote || !it.snapshot.requiresLocalProfile()) }
            .sortedBy { recent.layouts.rank(it.id) }.take(MAX_GROUPS_AND_LAYOUTS).mapIndexed { index, preset ->
                val id = "l_$index"
                rows[id] = WorkspaceQuickSelection.Layout(preset)
                WorkspaceQuickRow(id, safeLabel(preset.name), diagram = workspaceQuickLayoutDiagram(
                    preset.snapshot, boundary.workspace, density, ui.windowTopInsetDp, ui.stage.workArea))
            }.toList()
        val slot = ProfileConfigStore.stateFlow.value.activeSavedSlot
        val snapshot = WorkspaceQuickSnapshot(UUID.randomUUID().toString(), boundary.mode, safeLabel(slot.name),
            appRows, windowRows, groups, layouts)
        return WorkspaceQuickIssued(snapshot, boundary, rows)
    }

    private fun io.github.lengsukq.opaldesk.prefs.WorkspaceSnapshot.requiresLocalProfile(): Boolean = members.any { it.userId != 0 }

    private fun safeLabel(value: String): String = value.take(LABEL_LIMIT).filterNot(Char::isISOControl).trim()
}
