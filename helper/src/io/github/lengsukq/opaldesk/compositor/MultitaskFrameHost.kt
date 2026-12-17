package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.updateWindowFrameSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The pointer is read by the proxy's draw layer only. Cards observe target changes, not every MOVE. */
@Stable
internal class MultitaskDrag(val layout: MultitaskLayout, val source: Int, private val start: Offset,
    val app: InstalledAppEntry? = null, val window: CompositorWindow? = null,
    val close: MultitaskCloseDrop? = null,
) {
    private fun targetAt(point: Offset) = if (app == null) layout.dropTarget(source, point) else layout.launchTarget(point)
    var point by mutableStateOf(start)
        private set
    // If the capsule appears beneath the starting pointer, require an exit and
    // re-entry before arming it. A short drag near the bottom is never a surprise close.
    private var enteredFromOutside = close?.contains(start) == false
    var target by mutableStateOf(if (close?.contains(start) == true) null else targetAt(start))
        private set
    var closeHovered by mutableStateOf(false)
        private set
    var committed = false
        private set

    fun move(next: Offset) {
        if (!next.x.isFinite() || !next.y.isFinite()) {
            target = null
            closeHovered = false
            return
        }
        point = next
        val inClose = close?.contains(next) == true
        if (!inClose) enteredFromOutside = true
        closeHovered = inClose && enteredFromOutside
        target = if (inClose) null else targetAt(next)
    }

    fun releaseClose(): MultitaskCloseDrop? {
        if (!closeHovered || committed) return null
        return close?.also { committed = true }
    }

    fun release(): MultitaskDrop? {
        if (target == null || committed) return null
        return layout.drop(source, point)?.also { committed = true }
    }

    fun releaseLaunch(): Int? {
        if (app == null || committed || closeHovered) return null
        return target?.also { committed = true }
    }

    fun badgeOrigin(width: Float, height: Float, lift: Float, returnProgress: Float): Offset {
        val src = layout.slots[source]
        val p = returnProgress.coerceIn(0f, 1f)
        val end = src?.let { Offset(it.left + it.width * .5f, it.top + it.height * .5f) } ?: start
        val x = point.x.coerceIn(width / 2f, maxOf(width / 2f, layout.toolbar.right - width / 2f))
        val y = (point.y - lift).coerceIn(height / 2f, maxOf(height / 2f, layout.canvasBottom - height / 2f))
        val offset = Offset(x, y) * (1f - p) + end * p - Offset(width / 2f, height / 2f)
        return Offset(offset.x.coerceIn(0f, maxOf(0f, layout.toolbar.right - width)),
            offset.y.coerceIn(0f, maxOf(0f, layout.canvasBottom - height)))
    }
}

internal data class MultitaskFit(val id: Int, val appKey: String, val area: WindowRect, val generation: Long) {
    fun matches(window: CompositorWindow) = id == window.windowId && appKey == window.appKey
    fun sameBufferAs(other: MultitaskFit): Boolean =
        id == other.id && appKey == other.appKey && generation == other.generation &&
            area.width == other.area.width && area.height == other.area.height
    fun ownedBy(window: CompositorWindow, currentGeneration: Long?) = generation == currentGeneration && matches(window)

    // A remembered request isn't an acknowledgement. The daemon aligns edges to even
    // pixels and may supersample proportionally; neither should trigger another resize.
    fun confirmedBy(window: CompositorWindow): Boolean {
        if (!matches(window) || window.multitaskFrame != true || window.stageFrame) return false
        if (kotlin.math.abs(window.frame.width - area.width) > 1 ||
            kotlin.math.abs(window.frame.height - area.height) > 1) return false
        // WindowSnapGeometry limits the native buffer to 4096px per edge.
        val w = window.frame.width.coerceAtMost(4096)
        val h = window.frame.height.coerceAtMost(4096)
        if (window.contentWidth < w || window.contentHeight < h) return false
        return kotlin.math.abs(window.contentWidth.toLong() * h - window.contentHeight.toLong() * w) <= 2L * (w + h)
    }
}

// Suppress repeated refusals only while this exact display/task and geometry are unchanged.
// Title, z-order and focus changes do not create work.
internal data class MultitaskFitAttempt(
    val fit: MultitaskFit, val displayId: Int, val displayUniqueId: String, val taskId: Int,
    val verified: Boolean, val applied: Boolean?, val frame: WindowRect, val contentW: Int, val contentH: Int,
) {
    constructor(fit: MultitaskFit, w: CompositorWindow) : this(fit, w.displayId, w.displayUniqueId, w.taskId,
        w.taskVerified, w.multitaskFrame, w.frame, w.contentWidth, w.contentHeight)
}

internal data class MultitaskOriginal(val fit: MultitaskFit, val frame: WindowRect, val presentation: String,
    val hasDesktopFrame: Boolean = true)

@Stable
internal class MultitaskState {
    var order by mutableStateOf(emptyList<Int>())
    var page by mutableIntStateOf(0)
    var overrideKey by mutableStateOf<String?>(null)
    var restoredSplitPermille by mutableStateOf<Int?>(null)
    var splitToolsOpen by mutableStateOf(false)
    var splitKeyHandler by mutableStateOf<((android.view.KeyEvent) -> Boolean)?>(null)
    var splitDrag by mutableStateOf<MultitaskSplitDrag?>(null)
    val interacting get() = drag != null || splitDrag != null

    fun beginSplit(layout: MultitaskLayout): MultitaskSplitDrag? {
        if (interacting || launchInProgress || layout != currentLayout || layout.split == null) return null
        splitToolsOpen = false
        return MultitaskSplitDrag(layout).also { splitDrag = it }
    }

    fun endSplit(owner: MultitaskSplitDrag?, commit: Boolean): Int? {
        if (owner == null || owner !== splitDrag) return null
        splitDrag = null
        if (!commit || currentLayout != owner.layout || order != owner.layout.order) return null
        return owner.result()
    }
    var requestedKey by mutableStateOf(MultitaskPreset.AUTO.name)
    val requestedPreset get() = MultitaskPreset.entries.firstOrNull { it.name == requestedKey } ?: MultitaskPreset.AUTO
    var pickerOpen by mutableStateOf(false)
    var pickerBack: (() -> Unit)? = null

    fun applyPreset(key: String) {
        overrideKey = key
        requestedKey = key
        restoredSplitPermille = null
        splitDrag = null
        splitToolsOpen = false
        page = 0
        drag = null
        pendingMainTarget = null
    }
    var currentLayout by mutableStateOf<MultitaskLayout?>(null)
    var restoredMain by mutableStateOf<Int?>(null)
    var drag by mutableStateOf<MultitaskDrag?>(null)
    var originals by mutableStateOf<Map<Int, MultitaskOriginal>>(emptyMap())
    var busy by mutableStateOf(false)
    var modeGeneration = 0L
        private set
    fun leaveMode() {
        modeGeneration++
        splitToolsOpen = false
        splitDrag = null
        launchInProgress = false
        launchHoldPrimary = null
        pendingMainTarget = null
        drag = null
    }
    var launchInProgress by mutableStateOf(false)
    var launchHoldPrimary by mutableStateOf<Int?>(null)
    var lastMainFocus by mutableStateOf<Int?>(null)
    var pendingMainTarget by mutableStateOf<MultitaskDrop.Activate?>(null)
    val ownsFrame: Boolean get() = originals.isNotEmpty() || busy

    /** A transient working area must never become a saved DeX window, including an explicit slot save. */
    fun desktopScene(scene: CompositorScene): CompositorScene {
        if (originals.isEmpty()) return scene
        return scene.copy(windows = scene.windows.mapNotNull { window ->
            val saved = originals[window.windowId]?.takeIf { it.fit.matches(window) }
            when {
                saved == null -> window
                !saved.hasDesktopFrame -> null // only the daemon knows pre-replay bounds
                else -> window.copy(frame = saved.frame, presentation = saved.presentation)
            }
        })
    }
}

@Composable
internal fun rememberMultitaskLayout(
    ui: WorkspaceUiState, scene: CompositorScene, connected: Boolean, fullscreen: Boolean,
    canvasW: Int, canvasH: Int, density: Float, topInsetDp: Float,
): MultitaskLayout? {
    val state = ui.multitask
    val ctx = LocalContext.current
    val marked = scene.windows.firstOrNull { it.multitaskFrame == true }
    if (!ui.multitaskRequested && !state.ownsFrame && marked == null) return null
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val legacy = remember(ctx) {
        io.github.lengsukq.opaldesk.prefs.AppPrefs.sharedPrefs(ctx)?.getString("multitask_layout_preset", null)
    }
    val book = profile.workingConfig.multitaskLayouts
    val requestedKey = state.overrideKey ?: remember(book, legacy) { book.selectedKey(legacy) }
    val preset = MultitaskPreset.entries.firstOrNull { it.name == requestedKey } ?: MultitaskPreset.AUTO
    val splitPermille = state.restoredSplitPermille ?: book.splitFor(preset)
    val grid = remember(requestedKey) { MultitaskGrid.fromKey(requestedKey) }
    val grant = LocalDesktopRenderGrant.current
    // During a direct Stage → Multitask switch let Stage finish unparking its own windows first.
    val ready = ui.multitaskRequested && connected && !fullscreen && !ui.stage.busy &&
        ui.stage.groups == null && ui.stage.managedWindows.isEmpty() && scene.windows.none { it.stageParked }
    val capacity = remember(canvasW, canvasH, density, topInsetDp, preset, grid) {
        MultitaskLayoutPolicy.plan(canvasW, canvasH, density, topInsetDp,
            emptyList(), 0, preset, custom = grid)?.mainCapacity ?: 1
    }
    val requested = state.pendingMainTarget
    val held = state.launchHoldPrimary ?: state.restoredMain
    val focus = held ?: scene.focusedWindow?.windowId
    val order = if (ready) remember(scene.windows, state.order, held, capacity, state.lastMainFocus, requested, preset) {
        MultitaskLayoutPolicy.reconcilePanes(state.order, scene, capacity, state.lastMainFocus, held, requested,
            pinFirst = preset.isStacked)
    } else emptyList()
    val layout = if (ready) remember(canvasW, canvasH, density, topInsetDp, order, state.page, preset, focus, grid, splitPermille) {
        MultitaskLayoutPolicy.plan(canvasW, canvasH, density, topInsetDp, order, state.page, preset, focus, grid, splitPermille)
    } else null
    SideEffect {
        state.requestedKey = requestedKey
        state.currentLayout = layout
        if (layout != null && !ui.memory.busy) {
            state.order = layout.order
            state.page = layout.page
            state.lastMainFocus = layout.primary
        }
        if (capacity <= 1 || requested?.id == scene.focusedWindow?.windowId) state.pendingMainTarget = null
        val drag = state.drag
        if (drag != null && (drag.layout != layout ||
                drag.close?.isCurrent(state.modeGeneration, profile, scene) == false)) state.drag = null
        if (state.splitDrag?.layout != layout) state.splitDrag = null
        if (layout?.split == null) state.splitToolsOpen = false
    }
    LaunchedEffect(requested) {
        if (requested != null) {
            delay(1500)
            if (state.pendingMainTarget == requested) state.pendingMainTarget = null
        }
    }
    key(grant) { MultitaskFrameEffect(ui, scene, connected, layout, grant) }
    return layout
}

/**
 * Equal-sized panes share a native working area, so focus/page swaps are GPU-only.
 * Stacked mode has two intentionally different aspect ratios: fit only its two mains
 * after a committed change; never resize the entire preview rail on divider release.
 * Prepare visible live windows serially, never wake a hibernated window to prewarm it.
 */
internal fun multitaskFitTargets(
    scene: CompositorScene, layout: MultitaskLayout?, generation: Long,
): List<MultitaskFit> {
    if (layout == null || layout.main.width < 260 || layout.main.height < 260) return emptyList()
    // Layout capacity is independent of native display quota. Never wake a suspended task or
    // prewarm past the current count; protect the focused pane when the budget is reduced.
    val quota = minOf(scene.maxVdCount, scene.softVdBudget).coerceAtLeast(1)
    val allowPrewarm = layout.split == null && !scene.resourceProtected && scene.memoryPressure < 2 &&
        layout.main.width.toLong() * layout.main.height * minOf(layout.slots.size, quota) <= 14_000_000L
    val live = scene.visibleWindows.asSequence()
        .filter { it.windowId in layout.slots && it.multitaskFrame != null && !it.stageFrame && it.isLive &&
            !it.renderResolutionPinned && !it.isFullscreen && (allowPrewarm || layout.isMain(it.windowId)) }
        .associateBy { it.windowId }
    return layout.slots.keys.sortedBy { if (it == layout.primary) 0 else if (layout.isMain(it)) 1 else 2 }
        .asSequence().mapNotNull(live::get).take(quota).map { window ->
            // An incomplete final row can have a wider last pane. Single-pixel remainders do not
            // merit a new VirtualDisplay size when the task later moves to an adjacent cell.
            val cell = layout.slots.getValue(window.windowId)
            val area = if (layout.isMain(window.windowId) &&
                (kotlin.math.abs(cell.width - layout.main.width) > 1 ||
                    kotlin.math.abs(cell.height - layout.main.height) > 1)) cell else layout.main
            MultitaskFit(window.windowId, window.appKey, area, generation)
        }.sortedBy { it.id }.toList()
}

@Composable
private fun MultitaskFrameEffect(
    ui: WorkspaceUiState, scene: CompositorScene, connected: Boolean, layout: MultitaskLayout?,
    grant: DesktopRenderGrant?,
) {
    val state = ui.multitask
    val scope = rememberDesktopCommandScope()
    val active = ui.multitaskRequested
    val latestLayout by rememberUpdatedState(layout)
    val latestActive by rememberUpdatedState(active)
    val saved = state.originals
    // UI-only changes (drag, clock, menus) do not change native fit decisions.
    // Keep the later live checks before dispatch: a resize can race a new scene or renderer.
    val targets = remember(layout, grant?.generation, scene.windows, scene.maxVdCount,
        scene.softVdBudget, scene.memoryPressure, scene.resourceProtected) {
        if (grant == null) emptyList() else multitaskFitTargets(scene, layout, grant.generation)
    }
    val failed = remember { mutableMapOf<Int, MultitaskFitAttempt>() }
    val liveOriginals = remember(saved, scene.windows, grant?.generation) {
        saved.filterValues { entry -> scene.windows.any { entry.fit.ownedBy(it, grant?.generation) } }
    }
    val restore = remember(scene.windows, active, liveOriginals) {
        scene.windows.filter { it.multitaskFrame == true && (!active || liveOriginals[it.windowId] == null) }
            .sortedBy { it.windowId }
    }
    val restoreKeys = remember(restore) { restore.map { it.windowId to it.appKey } }
    val attempts = remember(targets, scene.windows, liveOriginals) {
        targets.mapNotNull { fit ->
            val w = scene.windows.firstOrNull { fit.matches(it) } ?: return@mapNotNull null
            if (liveOriginals[fit.id]?.fit?.sameBufferAs(fit) == true && fit.confirmedBy(w)) null
            else MultitaskFitAttempt(fit, w)
        }
    }
    val dragging = state.interacting || state.launchInProgress
    val held = ui.memory.holdFrames(ui, scene, WorkspaceMode.MULTITASK)
    LaunchedEffect(active, connected, grant, state.busy, liveOriginals, restoreKeys, attempts, dragging, held) {
        if (state.busy || held) return@LaunchedEffect
        if (!connected || grant == null || !DesktopSessionCoordinator.isCurrent(grant)) {
            state.originals = emptyMap()
            state.order = emptyList()
            state.page = 0
            failed.clear()
            if (active) ui.multitaskRequested = false
            return@LaunchedEffect
        }
        state.originals = liveOriginals
        failed.entries.removeAll { it.value !in attempts }
        val pending = attempts.filterNot { failed[it.fit.id] == it }
        // Restore every original on exit, including off-page/minimized apps; also recover
        // daemon markers after a UI restart. No restore on ordinary focus swaps.
        val release = restore.firstOrNull()
        if (release == null && (!active || dragging || pending.isEmpty())) return@LaunchedEffect
        if (release == null) delay(110L) // coalesce geometry changes and leave gestures alone
        val current = BridgeClient.sceneFlow.value
        val request = if (release == null) {
            val allowed = multitaskFitTargets(current, latestLayout, grant.generation)
            pending.filter { it.fit in allowed }.let { candidates ->
                candidates.firstOrNull { it.fit.id == latestLayout?.primary } ?: candidates.firstOrNull()
            } ?: return@LaunchedEffect
        } else null
        val target = request?.fit
        if (target != null && (!latestActive || state.interacting || state.launchInProgress)) return@LaunchedEffect
        val window = if (release != null) current.windows.firstOrNull {
            it.windowId == release.windowId && it.appKey == release.appKey && it.multitaskFrame == true
        } else current.windows.firstOrNull { target?.matches(it) == true }
        if (window == null) return@LaunchedEffect
        if (request != null && request != MultitaskFitAttempt(request.fit, window)) return@LaunchedEffect
        val previous = state.originals[window.windowId]?.takeIf { it.fit.ownedBy(window, grant.generation) }
        state.busy = true
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                // Prepare a bounded visual bridge before an actual resize. No captures on focus-only swaps.
                val frozen = LiveWindowPreviewRegistry.armMultitaskResizeBridge(window.windowId)
                if (target != null && (!latestActive || state.interacting || state.launchInProgress || !DesktopSessionCoordinator.isCurrent(grant) ||
                    target !in multitaskFitTargets(BridgeClient.sceneFlow.value, latestLayout, grant.generation))) {
                    if (frozen) LiveWindowPreviewRegistry.clearUnusedMultitaskResizeBridge(window.windowId)
                    return@launch
                }
                if (release != null && latestActive && state.originals[window.windowId]?.fit?.ownedBy(window, grant.generation) == true) {
                    if (frozen) LiveWindowPreviewRegistry.clearUnusedMultitaskResizeBridge(window.windowId)
                    return@launch
                }
                if (target != null) state.originals = state.originals + (target.id to (
                    previous?.copy(fit = target) ?: MultitaskOriginal(target, window.frame, window.presentation)))
                val ok = withContext(Dispatchers.IO) {
                    val result = updateMultitaskFrame(grant, window.windowId, target?.area)
                    BridgeClient.refreshSceneSnapshot()
                    result
                }
                val after = BridgeClient.sceneFlow.value.windows.firstOrNull {
                    it.windowId == window.windowId && it.appKey == window.appKey
                }
                if (frozen && (after == null || (after.contentWidth == window.contentWidth &&
                    after.contentHeight == window.contentHeight))) {
                    LiveWindowPreviewRegistry.clearUnusedMultitaskResizeBridge(window.windowId)
                }
                if (release != null) {
                    if (ok || after?.multitaskFrame != true) state.originals = state.originals - window.windowId
                    else delay(500L) // bound recovery retries; preserve the original until confirmed
                } else if (request != null && (!ok || after == null || !request.fit.confirmedBy(after))) {
                    failed[request.fit.id] = request
                    if (!ok && after?.multitaskFrame != true) state.originals = state.originals - request.fit.id
                    else if (!ok && previous != null) state.originals = state.originals + (request.fit.id to previous)
                }
                // Do not issue a burst of simultaneous native resizes to six live displays.
                if (target != null) delay(100L)
            } finally {
                state.busy = false
            }
        }
    }
}

private fun updateMultitaskFrame(grant: DesktopRenderGrant, id: Int, frame: WindowRect?): Boolean {
    val presentation = if (frame == null) BridgeProtocol.Presentation.MULTITASK_RESTORE
        else BridgeProtocol.Presentation.MULTITASK_AREA
    val r = frame ?: WindowRect(0, 0, 0, 0)
    repeat(2) {
        if (!DesktopSessionCoordinator.isCurrent(grant)) return false
        if (BridgeClient.updateWindowFrameSync(id, r.left, r.top, r.right, r.bottom, presentation, grant)) return true
    }
    return false
}
