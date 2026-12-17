package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import kotlin.math.roundToInt

/** Scene IDs and transient frames never cross the persistence boundary. */
internal object WorkspaceSnapshotPolicy {
    // A live daemon owns its windows. Even a parked, minimized or hibernated one makes this
    // a reattachment. Only an explicit manual restore may add missing instances.
    fun reattachMode(scene: CompositorScene, requested: WorkspaceLaunchMode, manual: Boolean): WorkspaceLaunchMode? =
        when {
            manual || scene.windows.isEmpty() -> null
            scene.windows.any { it.stageFrame || it.stageParked } -> WorkspaceLaunchMode.STAGE
            scene.windows.any { it.multitaskFrame == true } -> WorkspaceLaunchMode.MULTITASK
            else -> requested
        }

    data class Entry(val mode: WorkspaceLaunchMode, val attached: WorkspaceLaunchMode?) {
        val switchesOwner: Boolean get() = attached != null && attached != mode
    }

    fun entry(scene: CompositorScene, currentMode: WorkspaceLaunchMode, desired: WorkspaceLaunchMode,
        manual: Boolean, explicitMode: Boolean): Entry {
        val actual = reattachMode(scene, if (explicitMode) currentMode else desired, manual)
        return Entry(if (explicitMode) desired else actual ?: desired, actual)
    }

    fun key(w: CompositorWindow): String =
        w.appKey + if (w.geometryInstanceSlot > 0) "#w" + w.geometryInstanceSlot else ""

    fun launchable(entry: SavedLayoutWindow) = !entry.minimized && !entry.hibernated

    fun requests(snapshot: WorkspaceSnapshot): List<SavedLayoutWindow> {
        val entries = when (snapshot.mode) {
            WorkspaceLaunchMode.STAGE -> snapshot.stage?.let { stage ->
                stage.groups.firstOrNull { it.id == stage.activeGroupId }?.windows
            }.orEmpty()
            WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.MULTITASK -> snapshot.windows
        }
        val sorted = entries.sortedBy { it.zOrder }.filter(::launchable)
        if (snapshot.mode != WorkspaceLaunchMode.MULTITASK) return sorted
        val keys = sorted.associateBy { it.geometryMemoryKey }
        // Reserve the primary/twin before the rail if the new device has fewer VDs.
        return (snapshot.order.mapNotNull(keys::get) + sorted).distinctBy { it.geometryMemoryKey }
    }

    fun desktopFrame(entry: SavedLayoutWindow, scene: CompositorScene): WindowRect {
        val w = scene.canvasWidth
        val h = scene.canvasHeight
        val width = ((entry.rightRatio - entry.leftRatio) * w).roundToInt().coerceIn(minOf(260, w), w)
        val height = ((entry.bottomRatio - entry.topRatio) * h).roundToInt().coerceIn(minOf(260, h), h)
        val left = (entry.leftRatio * w).roundToInt().coerceIn(0, w - width)
        val top = (entry.topRatio * h).roundToInt().coerceIn(0, h - height)
        return WindowRect(left, top, left + width, top + height)
    }

    fun stable(scene: CompositorScene, mode: WorkspaceLaunchMode): Boolean =
        scene.windows.all { w ->
            (w.isHibernated || w.isMinimized && !w.stageParked || w.isLive && w.taskVerified) &&
                (mode == WorkspaceLaunchMode.STAGE || !w.stageParked && !w.stageFrame) &&
                (mode == WorkspaceLaunchMode.MULTITASK || w.multitaskFrame != true)
        }

    fun capture(scene: CompositorScene, mode: WorkspaceLaunchMode, stage: SavedStageWorkspace? = null,
        preset: MultitaskPreset? = null, layout: MultitaskLayout? = null,
        dormant: List<SavedLayoutWindow> = emptyList()): WorkspaceSnapshot? {
        if (!stable(scene, mode)) return null
        if (mode == WorkspaceLaunchMode.STAGE)
            return WorkspaceSnapshot(mode, stage = stage, savedAtMs = 0).checked()
        if (scene.windows.isEmpty()) return null
        val multi = mode == WorkspaceLaunchMode.MULTITASK
        val windows = ProfileConfigCodec.captureSceneLayoutWindows(scene).map { w ->
            // A thumbnail, rail slot or transient full-height main is NOT a DeX bound.
            if (!multi) w else w.copy(leftRatio = 0f, topRatio = 0f, rightRatio = 1f, bottomRatio = 1f,
                presentation = BridgeProtocol.Presentation.FLOATING)
        }
        val keys = scene.windows.associate { it.windowId to key(it) }
        val order = layout?.order.orEmpty().mapNotNull(keys::get)
        val anchor = layout?.slots?.keys?.firstOrNull { it !in layout.mainIds }?.let(keys::get)
        val rest = dormant.filter { it.geometryMemoryKey !in keys.values && !launchable(it) }
        return WorkspaceSnapshot(mode, windows = windows + rest,
            focusKey = scene.focusedWindow?.let(::key), order = order,
            preset = if (multi) layout?.custom?.key() ?: (preset ?: MultitaskPreset.AUTO).name else null,
            page = layout?.page ?: 0, pageAnchor = anchor, savedAtMs = 0,
            splitPermille = layout?.splitPermille ?: 0).checked()
    }

    fun restoreOrder(snapshot: WorkspaceSnapshot, scene: CompositorScene): List<Int> {
        val live = scene.visibleWindows.filterNot { it.isHibernated }
        val ids = snapshot.windows.mapNotNull { entry ->
            live.singleOrNull { StageSlotPolicy.matchesInstance(it, entry) }
                ?.let { entry.geometryMemoryKey to it.windowId }
        }.toMap()
        return (snapshot.order.mapNotNull(ids::get) + live.asReversed().map { it.windowId }).distinct()
    }

    /** A saved numeric page is only a fallback. The same app stays visible after adapting rail capacity. */
    fun anchoredPage(snapshot: WorkspaceSnapshot, anchorId: Int?, plan: (Int) -> MultitaskLayout?): Int {
        val first = plan(snapshot.page) ?: return 0
        if (anchorId == null || first.isMain(anchorId)) return first.page
        return (0 until first.pages).firstOrNull { plan(it)?.slots?.containsKey(anchorId) == true } ?: first.page
    }
}
