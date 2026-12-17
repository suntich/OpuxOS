package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.performWindowActionSync
import io.github.lengsukq.opaldesk.sendWindowActionAsyncImpl
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.SpotlightDragController
import io.github.lengsukq.opaldesk.ui.spotlightDragGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keep the command lifetime with its workspace, not with a popup dismissed on selection. */
@Composable
internal fun rememberMultitaskLauncher(ui: WorkspaceUiState): MultitaskLauncher {
    val ctx = LocalContext.current
    val scope = rememberDesktopCommandScope()
    val grant = LocalDesktopRenderGrant.current
    return remember(ui, ctx, scope, grant) { MultitaskLauncher(ui, ctx, scope, grant) }
}

internal class MultitaskLauncher(
    private val ui: WorkspaceUiState,
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val grant: DesktopRenderGrant?,
) {
    private val state get() = ui.multitask

    private fun canDrop(layout: MultitaskLayout): Boolean =
        ui.multitaskRequested && state.currentLayout == layout && !state.launchInProgress &&
            !ui.memory.busy && !ui.memory.switching && !ui.memory.exiting &&
            grant != null && DesktopSessionCoordinator.isCurrent(grant)

    fun beginDrag(
        layout: MultitaskLayout, point: Offset, density: Float,
        window: CompositorWindow?, app: InstalledAppEntry? = null, exactWindow: Boolean = true,
    ): MultitaskDrag? {
        if (!canDrop(layout) || state.interacting || !point.x.isFinite() || !point.y.isFinite()) return null
        val source = window?.windowId?.takeIf { it in layout.slots }
        if (source == null && app == null) return null
        val profile = ProfileConfigStore.stateFlow.value
        val scene = BridgeClient.sceneFlow.value
        // An app-picker icon for multiple instances is not an unambiguous close command.
        val task = window?.takeIf { exactWindow }?.let(MultitaskCloseWindow::forWindow)?.takeIf { it.currentIn(scene) }
        val close = task?.let {
            MultitaskCloseDrop.zone(layout, density)?.let { bounds ->
                MultitaskCloseDrop(task, bounds, state.modeGeneration, profile.activeSlotId, profile.loadRevision)
            }
        }
        ui.dexSettingsFocused = false
        return MultitaskDrag(layout, source ?: -1, point, app.takeIf { source == null }, window, close)
            .also { state.drag = it }
    }

    /** Null is cancellation, not the last hovered destination. Both sources use the actual UP location. */
    fun finishDrag(drag: MultitaskDrag, release: Offset?) {
        if (state.drag !== drag) return
        state.drag = null
        if (release == null || !canDrop(drag.layout)) return
        val latest = BridgeClient.sceneFlow.value
        val layout = drag.layout
        if (latest.visibleWindows.any { it.isFullscreen } || state.order != layout.order ||
            layout.reconcile(latest, state.lastMainFocus) != layout.order) return
        drag.move(release)
        val profile = ProfileConfigStore.stateFlow.value
        drag.releaseClose()?.let { drop ->
            if (drop.isCurrent(state.modeGeneration, profile, latest)) {
                ui.dismissAllPopovers()
                BridgeClient.sendWindowActionAsyncImpl(drop.window.id, BridgeProtocol.WinAction.CLOSE, grant,
                    stillTargets = drop.window::currentIn)
            }
            return
        }
        if (drag.app != null) drag.releaseLaunch()?.let { place(drag.app, drag.window, it) }
        else apply(drag.release())
    }

    fun place(app: InstalledAppEntry?, window: CompositorWindow?, target: Int? = null): Boolean {
        val layout = state.currentLayout ?: return false
        if (!ui.multitaskRequested || state.interacting || state.launchInProgress || ui.memory.busy || grant == null ||
            !DesktopSessionCoordinator.isCurrent(grant)) return false
        val before = BridgeClient.sceneFlow.value
        if (before.visibleWindows.any { it.isFullscreen } || state.order != layout.order ||
            layout.reconcile(before, state.lastMainFocus) != layout.order) return false
        if (target != null && target !in layout.slots &&
            !(target == 0 && layout.order.isEmpty()) &&
            !(target == MultitaskLayout.NEW_RAIL_TARGET && (layout.newAppRail != null || layout.hasRail))) return false
        val key = window?.appKey ?: app?.appKey ?: return false
        val existing = if (window == null) before.windows.lastOrNull { it.appKey == key }
            else before.windows.firstOrNull { it.windowId == window.windowId && it.appKey == key } ?: return false
        ui.dismissAllPopovers()
        ui.dexSettingsFocused = false
        if (existing != null && existing.windowId in layout.order) {
            if (target == null || target == existing.windowId) WorkspaceWindowActions.focus(ui, existing)
            else apply(layout.placeExisting(existing.windowId, target))
            return true
        }
        if (existing != null && target == null) {
            WorkspaceWindowActions.focus(ui, existing)
            return true
        }
        if (existing == null && app == null) return false
        val oldMain = before.focusedWindow
        val toRail = oldMain != null && layout.isRailDestination(target)
        val slot = ProfileConfigStore.stateFlow.value
        val preset = state.requestedKey
        val modeGeneration = state.modeGeneration
        state.launchInProgress = true
        state.launchHoldPrimary = oldMain?.windowId?.takeIf { toRail || layout.hasMultipleMains }
        if (existing == null) AppPrefs.recordAppLaunch(ctx, key)
        scope.launch {
            try {
                val (id, opened) = withContext(Dispatchers.IO) {
                    val id = if (existing != null) {
                        val valid = BridgeClient.sceneFlow.value.windows.any {
                            it.windowId == existing.windowId && it.appKey == key
                        }
                        if (valid && BridgeClient.performWindowActionSync(existing.windowId,
                            BridgeProtocol.WinAction.FOCUS, grant)) existing.windowId else -1
                    } else {
                        val launch = requireNotNull(app)
                        BridgeClient.openWindow(launch.pkg, launch.activityClass, userId = launch.userId)
                    }
                    id to BridgeClient.refreshSceneSnapshot()
                }
                val currentSlot = ProfileConfigStore.stateFlow.value
                if (id <= 0 || !ui.multitaskRequested || !DesktopSessionCoordinator.isCurrent(grant) ||
                    state.modeGeneration != modeGeneration || preset != state.requestedKey ||
                    currentSlot.activeSlotId != slot.activeSlotId || currentSlot.loadRevision != slot.loadRevision ||
                    opened.focusedWindow?.windowId != id || opened.focusedWindow?.appKey != key) return@launch
                if (toRail && target != null && opened.visibleWindows.any {
                        it.windowId == oldMain.windowId && it.appKey == oldMain.appKey
                    }) {
                    // Opening an Android task grants it focus. Restore only the same previously
                    // focused task, and only if no other pointer/key action changed focus meanwhile.
                    state.order = MultitaskLayoutPolicy.insertLaunchedApp(layout.order, id, target, layout.mainIds.size)
                    if (target == MultitaskLayout.NEW_RAIL_TARGET) state.page = 0
                    withContext(Dispatchers.IO) {
                        val latest = BridgeClient.sceneFlow.value
                        if (latest.focusedWindow?.windowId == id && latest.focusedWindow?.appKey == key &&
                            latest.visibleWindows.any { it.windowId == oldMain.windowId && it.appKey == oldMain.appKey } &&
                            DesktopSessionCoordinator.isCurrent(grant))
                            BridgeClient.performWindowActionSync(oldMain.windowId, BridgeProtocol.WinAction.FOCUS, grant)
                        BridgeClient.refreshSceneSnapshot()
                    }
                } else if (layout.hasMultipleMains && target != null) {
                    val index = layout.mainIds.indexOf(target)
                    if (index >= 0) state.pendingMainTarget = MultitaskDrop.Activate(id, index)
                }
            } finally {
                if (state.modeGeneration == modeGeneration) {
                    state.launchHoldPrimary = null
                    state.launchInProgress = false
                }
            }
        }
        return true
    }

    private fun apply(result: MultitaskDrop?) {
        when (result) {
            is MultitaskDrop.Reorder -> state.order = result.order
            is MultitaskDrop.Activate -> BridgeClient.sceneFlow.value.visibleWindows
                .firstOrNull { it.windowId == result.id }?.let {
                    state.pendingMainTarget = result.takeIf { it.mainIndex != null }
                    WorkspaceWindowActions.focus(ui, it)
                }
            null -> Unit
        }
    }
}

private class Lift {
    var drag: MultitaskDrag? = null
}

/** Source-independent gesture relay. Only the badge's GPU layer follows raw pointer movement. */
@Composable
internal fun rememberMultitaskDragController(
    ui: WorkspaceUiState, launcher: MultitaskLauncher, fixed: CompositorWindow? = null, origin: () -> Offset,
): SpotlightDragController {
    val controller = remember(ui, launcher, fixed?.windowId, fixed?.appKey) { SpotlightDragController(holdForContext = true) }
    val lift = remember(controller) { Lift() }
    val state = ui.multitask
    val density = LocalDensity.current.density
    fun finish(point: Offset?) {
        val drag = lift.drag ?: return
        lift.drag = null
        launcher.finishDrag(drag, point?.minus(origin()))
    }
    SideEffect {
        controller.onStart = start@{ item ->
            val layout = state.currentLayout ?: return@start
            val candidates = BridgeClient.sceneFlow.value.windows.filter { it.appKey == item.appKey }
            val window = if (fixed == null) candidates.lastOrNull()
                else candidates.firstOrNull { it.windowId == fixed.windowId } ?: return@start
            val entry = ui.allApps.firstOrNull { it.appKey == item.appKey }
                ?: window?.let { InstalledAppEntry(it.pkg, "", item.title, it.userId, it.profileType) } ?: return@start
            val unambiguous = if (fixed == null) candidates.size == 1 else
                MultitaskCloseWindow.forWindow(fixed)?.currentIn(BridgeClient.sceneFlow.value) == true
            lift.drag = launcher.beginDrag(layout, item.start - origin(), density, window, entry,
                exactWindow = unambiguous)
        }
        controller.onMove = { point ->
            lift.drag?.takeIf { state.drag === it }?.move(point - origin())
        }
        controller.onDrop = { finish(it.position) }
        controller.onCancel = { finish(null) }
    }
    DisposableEffect(controller) {
        onDispose { controller.cancel() }
    }
    return controller
}

/** Only an actual move lifts a pane. Preserve click and Android scroll behavior until slop. */
@Composable
internal fun rememberMultitaskSource(
    ui: WorkspaceUiState, layout: MultitaskLayout, window: CompositorWindow,
    launcher: MultitaskLauncher = rememberMultitaskLauncher(ui),
): Modifier {
    val geometry = LocalWindowVisualGeometry.current
    val latestWindow by rememberUpdatedState(window)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return Modifier.onGloballyPositioned { coordinates = it }
        .pointerInput(layout, window.windowId, window.appKey, launcher, geometry) {
            fun canvas(point: Offset): Offset? = coordinates?.takeIf { it.isAttached }
                ?.let { it.localToRoot(point) - (geometry?.canvasOrigin ?: Offset.Zero) }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val mouse = down.type == PointerType.Mouse
                val buttons = currentEvent.buttons
                if (currentEvent.changes.size != 1 || mouse &&
                    (!buttons.isPrimaryPressed || buttons.isSecondaryPressed || buttons.isTertiaryPressed)) return@awaitEachGesture
                val start = canvas(down.position) ?: return@awaitEachGesture
                val slop = if (mouse) viewConfiguration.touchSlop * .5f else viewConfiguration.touchSlop
                var drag: MultitaskDrag? = null
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed || event.type == PointerEventType.Scroll ||
                            mouse && (event.buttons.isSecondaryPressed || event.buttons.isTertiaryPressed)) break
                        val point = canvas(change.position) ?: break
                        if (!change.pressed) {
                            if (event.type == PointerEventType.Release) drag?.let {
                                change.consume()
                                launcher.finishDrag(it, point)
                            }
                            break
                        }
                        if (drag == null && (point - start).getDistance() > slop) {
                            drag = launcher.beginDrag(layout, start, density, latestWindow) ?: break
                        }
                        val owner = drag
                        if (owner != null) {
                            if (ui.multitask.drag !== owner) break
                            change.consume()
                            owner.move(point)
                        } else if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                    }
                } finally {
                    drag?.let { launcher.finishDrag(it, null) }
                }
            }
        }
}

@Composable
internal fun Modifier.multitaskAppActions(
    ui: WorkspaceUiState, launcher: MultitaskLauncher, title: String,
    app: InstalledAppEntry? = null, window: CompositorWindow? = null,
): Modifier {
    val key = window?.appKey ?: requireNotNull(app).appKey
    val geometry = LocalWindowVisualGeometry.current
    val controller = rememberMultitaskDragController(ui, launcher, window) { geometry?.canvasOrigin ?: Offset.Zero }
    return spotlightDragGesture(key, title, null, controller, onSecondaryTap = { point ->
        if (ui.multitaskRequested && !ui.multitask.interacting && !ui.multitask.launchInProgress) {
            ui.dismissAllPopovers()
            ui.contextMenuTarget = Triple(key, window, point)
        }
    }) { launcher.place(app, window) }
}
