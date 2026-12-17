package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.sendWindowActionAsyncImpl
import kotlin.math.roundToInt

/** One moving window, one visible target, one destructive decision at the actual UP point. */
@Stable
internal class WindowCloseDrag(val bounds: WindowRect, start: Offset) {
    private var enteredFromOutside = !windowCloseContains(bounds, start)
    var armed by mutableStateOf(false)
        private set

    fun update(point: Offset): Boolean {
        if (!point.x.isFinite() || !point.y.isFinite()) {
            armed = false
            return false
        }
        val inside = windowCloseContains(bounds, point)
        armed = inside && enteredFromOutside
        if (!inside) enteredFromOutside = true
        return inside
    }
}

internal data class MinimalCloseScope(
    val binding: WorkspaceBinding,
    val mode: WorkspaceMode,
    val modeRevision: Long,
    val groupId: Int?,
) {
    fun isCurrent(ui: WorkspaceUiState, windowId: Int): Boolean =
        ui.workMode == mode && ui.workspaceModeRevision == modeRevision && ui.memory.current(binding) &&
            !ui.memory.busy && !ui.memory.switching && !ui.stage.busy && ui.stage.switchRequest == null &&
            ui.stage.moveRequest == null && ui.stage.mergeRequest == null &&
            (mode == WorkspaceMode.DESKTOP || ui.stage.groups?.let {
                it.activeId == groupId && windowId in it.active.windows && ui.stage.slotRevision == binding.revision
            } == true)

    companion object {
        fun capture(ui: WorkspaceUiState, grant: DesktopRenderGrant, windowId: Int): MinimalCloseScope? {
            if (ui.multitaskRequested) return null
            val binding = ui.memory.binding?.takeIf { it.grant == grant } ?: return null
            return MinimalCloseScope(binding, ui.workMode, ui.workspaceModeRevision, ui.stage.groups?.activeId)
                .takeIf { it.isCurrent(ui, windowId) }
        }
    }
}

@Stable
internal class MinimalWindowCloseHost(
    private val ui: WorkspaceUiState,
    private val grant: DesktopRenderGrant,
    private val bounds: WindowRect?,
    private val canvasOrigin: () -> Offset,
) {
    private data class Session(val source: MultitaskCloseWindow, val scope: MinimalCloseScope, val drag: WindowCloseDrag)
    private var active by mutableStateOf<Session?>(null)
    val target: WindowCloseDrag? get() = active?.drag

    private fun exactWindow(scene: CompositorScene, target: MultitaskCloseWindow): Boolean =
        scene.visibleWindows.none { it.isFullscreen } && scene.visibleWindows.any {
            it.windowId == target.id && it.isLive && MultitaskCloseWindow.forWindow(it) == target
        }

    fun start(window: CompositorWindow, point: Offset) {
        if (active != null || bounds == null || !point.x.isFinite() || !point.y.isFinite() ||
            BridgeClient.statusFlow.value.restartRequired || !window.isLive) return
        val source = MultitaskCloseWindow.forWindow(window) ?: return
        val scope = MinimalCloseScope.capture(ui, grant, window.windowId) ?: return
        if (source.verifiedTarget() == null || !exactWindow(BridgeClient.sceneFlow.value, source)) return
        active = Session(source, scope, WindowCloseDrag(bounds, point - canvasOrigin()))
    }

    fun move(id: Int, point: Offset): Boolean = active?.takeIf { it.source.id == id }?.let {
        val over = it.drag.update(point - canvasOrigin())
        if (!it.scope.isCurrent(ui, id)) { active = null; false } else over
    } ?: false

    /** A claimed capsule never also moves/snaps the window, even when owner revalidation fails. */
    fun release(id: Int, point: Offset): Boolean {
        val session = active?.takeIf { it.source.id == id } ?: return false
        active = null
        if (!session.drag.update(point - canvasOrigin())) return false
        if (session.drag.armed && session.scope.isCurrent(ui, id)) {
            fun stillTargets(scene: CompositorScene) = session.scope.isCurrent(ui, id) &&
                !BridgeClient.statusFlow.value.restartRequired && exactWindow(scene, session.source)
            val identity = session.source.verifiedTarget()
            if (identity != null && stillTargets(BridgeClient.sceneFlow.value)) {
                ui.dismissAllPopovers()
                BridgeClient.sendWindowActionAsyncImpl(id, BridgeProtocol.WinAction.CLOSE, grant,
                    verifiedClose = identity, stillTargets = ::stillTargets)
            }
        }
        return true
    }

    fun cancel(id: Int) {
        if (active?.source?.id == id) active = null
    }
}

internal fun minimalCloseArea(area: WindowRect, rail: StageRailPlan?, density: Float): WindowRect? {
    val safeArea = if (rail?.overlay != true) area else {
        val reserve = ((rail.depthDp + 6f) * density).roundToInt()
        when (rail.edge) {
            StageRailPosition.TOP, StageRailPosition.AUTO -> area.copy(top = maxOf(area.top, rail.safe.top + reserve))
            StageRailPosition.BOTTOM -> area.copy(bottom = minOf(area.bottom, rail.safe.bottom - reserve))
            StageRailPosition.LEFT -> area.copy(left = maxOf(area.left, rail.safe.left + reserve))
            StageRailPosition.RIGHT -> area.copy(right = minOf(area.right, rail.safe.right - reserve))
        }
    }
    return windowCloseBounds(safeArea, density)
}

@Composable
internal fun rememberMinimalWindowCloseHost(
    ui: WorkspaceUiState, grant: DesktopRenderGrant?, bounds: WindowRect?,
    geometry: WindowVisualGeometryRegistry, enabled: Boolean,
): MinimalWindowCloseHost? {
    if (!enabled || grant == null) return null
    val binding = ui.memory.binding
    return remember(ui, grant, binding, ui.workMode, ui.stage.groups?.activeId, bounds, geometry) {
        MinimalWindowCloseHost(ui, grant, bounds) { geometry.canvasOrigin }
    }
}

@Composable
internal fun MinimalWindowCloseOverlay(host: MinimalWindowCloseHost?) {
    val target = host?.target ?: return
    WindowCloseDropTarget(target.armed, Modifier.multitaskSlot(target.bounds).zIndex(10_020f))
}
