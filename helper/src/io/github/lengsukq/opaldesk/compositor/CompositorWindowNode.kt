package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.ui.OpalShapes

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyleStore
import io.github.lengsukq.opaldesk.protocol.OpalWindowPinStore
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.ResizeEdge
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.desktopTitleBarFilm
import io.github.lengsukq.opaldesk.ui.WindowTrafficLightPolicy
import io.github.lengsukq.opaldesk.bar.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Unified Single-RenderNode macOS-styled Window Container:
 * Traffic-light header chrome, squircle-like rounded clip, layered elevation shadow,
 * 8-way live resize handles, and hardware `TextureView` move & resize in strict GPU lockstep.
 */
@Composable
internal fun CompositorWindowFrameNode(
    window: CompositorWindow,
    workspaceMode: WorkspaceMode,
    canvasW: Int,
    canvasH: Int,
    dockInsetDp: Float = CompositorGeometry.DOCK_INSET_DP,
    topBarDp: Float = CompositorGeometry.TOP_BAR_DP,
    occludedByFullscreen: Boolean = false,
    onSnapPreviewChanged: (WindowRect?) -> Unit,
    modifier: Modifier = Modifier,
    onWindowInteraction: () -> Unit = {},
    onOpenAppDpi: (() -> Unit)? = null,
    onOpenHeaderMenu: (WindowHeaderMenuRequest) -> Unit = {},
    onStageDrop: (Offset) -> Boolean = { false },
    onStageHover: (Offset?) -> Boolean = { false },
    stageCenterSnap: Boolean = false,
    stageWorkArea: WindowRect? = null,
    onStageMinimize: (() -> Unit)? = null,
    onStageSnap: (String, WindowRect) -> Unit = { _, _ -> },
    topCropPreviewDp: Int? = null,
    animateEntrance: Boolean = false,
    restoringWindow: Boolean = false,
    suppressWindowMotion: Boolean = false,
    leftDockInsetDp: Float = 0f,
    rightDockInsetDp: Float = 0f,
    multitaskArea: WindowRect? = null,
    multitaskPreview: Boolean = false,
    multitaskChrome: (@Composable () -> Unit)? = null,
    minimalChromeRequested: Boolean = false,
    minimalKeys: MinimalWindowKeys? = null,
    minimalCloseHost: MinimalWindowCloseHost? = null,
    minimalScope: MinimalChromeRenderScope? = null,
) {
    val ctx = LocalContext.current
    val visualGeometry = LocalWindowVisualGeometry.current
    androidx.compose.runtime.DisposableEffect(visualGeometry, window.windowId) {
        onDispose { visualGeometry?.remove(window.windowId) }
    }
    val density = LocalDensity.current
    val densityVal = density.density
    val currentWin by rememberUpdatedState(window)
    val closeToken = WindowCloseMotion.token(window.windowId)
    val currentCloseToken by rememberUpdatedState(closeToken)
    val currentWindowInteraction by rememberUpdatedState(onWindowInteraction)
    val currentStageDrop by rememberUpdatedState(onStageDrop)
    val currentStageHover by rememberUpdatedState(onStageHover)
    val currentStageCenterSnap by rememberUpdatedState(stageCenterSnap)
    val currentStageArea by rememberUpdatedState(stageWorkArea)
    val currentOnStageSnap by rememberUpdatedState(onStageSnap)
    val currentDockInsetDp by rememberUpdatedState(dockInsetDp)
    val currentTopBarDp by rememberUpdatedState(topBarDp)
    val currentLeftDockDp by rememberUpdatedState(leftDockInsetDp)
    val currentRightDockDp by rememberUpdatedState(rightDockInsetDp)

    var isInteracting by remember(window.windowId) { mutableStateOf(false) }
    var liveFrame by remember(window.windowId) { mutableStateOf(window.frame) }
    var pendingCommitFrame by remember(window.windowId) { mutableStateOf<WindowRect?>(null) }
    var resizeCommitToken by remember(window.windowId) { mutableLongStateOf(0L) }
    var resizeCommitShrink by remember(window.windowId) { mutableStateOf(false) }

    fun armResizeBridge(shrinking: Boolean) {
        LiveWindowPreviewRegistry.armResizeBridgeSync(currentWin.windowId, preserveAspect = currentWin.stageFrame)
        resizeCommitShrink = shrinking
        resizeCommitToken += 1L
    }

    fun snapFrame(presentation: String): WindowRect =
        currentStageArea?.let { StageWorkspaceLayout.snap(it, presentation, (8 * densityVal).roundToInt()) }
            ?: CompositorGeometry.computeSnapPreviewRect(presentation, canvasW, canvasH, densityVal, currentDockInsetDp, currentTopBarDp,
                currentLeftDockDp, currentRightDockDp)

    fun commitStageFrame(frame: WindowRect) {
        armResizeBridge(shrinking = frame.width < currentWin.frame.width || frame.height < currentWin.frame.height)
        liveFrame = frame
        pendingCommitFrame = frame
        BridgeClient.updateWindowFrameAsync(currentWin.windowId, frame.left, frame.top, frame.right, frame.bottom, BridgeProtocol.Presentation.STAGE_AREA)
    }

    var stageRestoreFrame by remember(window.windowId) { mutableStateOf<WindowRect?>(null) }
    fun toggleStageFill(): Boolean {
        val area = currentStageArea ?: return false
        if (currentWin.isFullscreen) return false
        // A second double-tap can arrive before Compose has rendered the daemon's ACK.
        // Prefer the exact pending local frame, then the newest scene for the same task.
        val win = currentWin
        val current = pendingCommitFrame ?: BridgeClient.sceneFlow.value.visibleWindows.firstOrNull {
            it.windowId == win.windowId && it.appKey == win.appKey && it.taskId == win.taskId &&
                it.displayId == win.displayId && it.displayUniqueId == win.displayUniqueId && it.stageFrame
        }?.frame ?: win.frame
        val frame = if (current == area) {
            stageRestoreFrame?.let { StageWorkspaceLayout.clamp(it, area) }?.takeIf { it != area }
                ?: StageWorkspaceLayout.fit(WindowRect(0, 0, (area.width * .78f).toInt(), (area.height * .78f).toInt()), area, true).let { StageWorkspaceLayout.clamp(it, area) }
        } else {
            stageRestoreFrame = current
            area
        }
        commitStageFrame(frame)
        return true
    }

    // Keep displaying locally committed frame until daemon confirms it (eliminates drop flicker)
    LaunchedEffect(window.frame, window.isFullscreen, isInteracting, pendingCommitFrame) {
        if (isInteracting && !window.isFullscreen) return@LaunchedEffect
        val pending = pendingCommitFrame
        if (window.isFullscreen || pending == null || window.frame == pending) {
            pendingCommitFrame = null
            liveFrame = window.frame
        } else {
            delay(360L)
            pendingCommitFrame = null
            liveFrame = currentWin.frame
        }
    }

    val managed = multitaskArea != null
    val contentScales = remember(window.windowId) { WindowGeometryScales() }
    val activeFrame = when {
        window.isFullscreen -> window.frame
        multitaskArea != null -> multitaskArea
        isInteracting || pendingCommitFrame != null -> liveFrame
        else -> window.frame
    }
    val minEdge = if (managed) 1 else 220
    val isFullscreen = window.isFullscreen
    val minimal = minimalChromeRequested && !managed && !isFullscreen && workspaceMode != WorkspaceMode.MULTITASK &&
        (workspaceMode != WorkspaceMode.STAGE || stageWorkArea != null)
    val winShape = RoundedCornerShape(
        when {
            isFullscreen -> 0.dp
            managed -> 0.dp
            window.isMaximized -> OpalShapes.compactRadius
            else -> OpalShapes.windowRadius
        },
    )
    val appearance = LocalDesktopChromeAppearance.current
    val borderColor by animateColorAsState(if (window.focused) OpalPalette.BorderFocused else OpalPalette.BorderHairline,
        DesktopMotionStyle.FOCUS.spec(appearance), label = "windowBorder")
    val headerBg by animateColorAsState(if (window.focused) OpalPalette.GlassHeaderFocused else OpalPalette.GlassHeaderUnfocused,
        DesktopMotionStyle.FOCUS.spec(appearance), label = "windowHeader")
    val appIcon = if (minimal) null else rememberCatalogAppIcon(window.pkg, window.userId, window.profileType)

    val frameWidthDp = with(density) { activeFrame.width.coerceAtLeast(minEdge).toDp() }
    val frameHeightDp = with(density) { activeFrame.height.coerceAtLeast(minEdge).toDp() }
    val headerHeightPx = when {
        isFullscreen || managed -> 0
        minimal -> LocalWorkspaceWindowChrome.current.captionPx(density)
        else -> with(density) { CompositorGeometry.HEADER_HEIGHT_DP.dp.roundToPx() }
    }
    val currentHeaderHeightPx by rememberUpdatedState(headerHeightPx)
    val managedChrome by rememberUpdatedState(managed)
    val previewChrome by rememberUpdatedState(multitaskPreview)
    val swapHeaderButtons by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()
    val barLayouts by BarLayoutStore.observe(ctx).collectAsState()
    val customHeader = barLayouts[BarKind.WINDOW] ?: BarComponentRegistry.default(BarKind.WINDOW, swapHeaderButtons)

    var frameCoords by remember(window.windowId) { mutableStateOf<LayoutCoordinates?>(null) }

    Box(
        modifier = modifier
            .offset { IntOffset(activeFrame.left, activeFrame.top) }
            .size(width = frameWidthDp, height = frameHeightDp)
            .windowGeometryMotion(activeFrame, isFullscreen, isInteracting || suppressWindowMotion,
                animateEntrance && !suppressWindowMotion, window.appKey, restoringWindow, window.windowId, closeToken,
                maximized = window.isMaximized, minimumEdge = minEdge,
                contentScales = contentScales.takeIf { managed },
                softenFloatingClose = !managed && !isFullscreen && !window.isMaximized &&
                    window.presentation == BridgeProtocol.Presentation.FLOATING && currentStageArea == null)
            .onGloballyPositioned { frameCoords = it; visualGeometry?.update(window.windowId, it) }
            // Focus title chrome immediately. Live content is focused by the daemon before DOWN
            // injection; hibernated content owns its WAKE click. Do not reorder their gesture
            // by independently raising the window from this ancestor on the Initial pass.
            // Absorb
            // any leftover unconsumed pointer event on the bottom-up Main pass (NEVER Final, which is
            // top-down and would cancel AndroidView TextureView ACTION_MOVE drags/scrolls!).
            .pointerInput(window.windowId, "focus_and_shield") {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (currentCloseToken != null || currentWin.stageParked) {
                        down.consume()
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            ev.changes.forEach { it.consume() }
                        } while (ev.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    currentWindowInteraction()
                    // The card owns a preview DOWN through UP or cancellation. Focusing on DOWN
                    // would swap it before a drag or close tap, and shielding an unclaimed title
                    // DOWN would cancel the main handle before it could reach touch slop.
                    if (previewChrome || (managedChrome && down.position.y < currentHeaderHeightPx)) {
                        return@awaitEachGesture
                    }
                    fun requestFocusIfVisible() {
                        if (currentWin.focused) return
                        val pt = down.position
                        val occluded = visualGeometry.isWindowPointOccluded(
                            target = currentWin,
                            localX = pt.x,
                            localY = pt.y,
                            visibleWindows = BridgeClient.sceneFlow.value.visibleWindows,
                        )
                        if (!occluded) {
                            BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.FOCUS)
                        }
                    }
                    val titlePress = !currentWin.isFullscreen && down.position.y < currentHeaderHeightPx
                    if (titlePress) requestFocusIfVisible()
                    // Shield only a DOWN which no child claimed. Consuming unclaimed MOVE/UP
                    // after a child accepted DOWN cancels Foundation touch clicks and drags.
                    val first = awaitPointerEvent(PointerEventPass.Main)
                    val shieldOwnsGesture = first.changes.none { it.isConsumed }
                    if (!titlePress && shieldOwnsGesture) requestFocusIfVisible()
                    if (shieldOwnsGesture) first.changes.forEach { it.consume() }
                    if (first.changes.any { it.pressed }) {
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            if (shieldOwnsGesture) ev.changes.forEach { if (!it.isConsumed) it.consume() }
                        } while (ev.changes.any { it.pressed })
                    }
                }
            },
    ) {
        // Keep a SINGLE stable Column + WindowSurfaceHost composition slot across FLOATING / MAXIMIZED / FULLSCREEN
        // so entering or exiting fullscreen in streaming apps (Moonlight, UU远程) NEVER unmounts/recreates TextureView,
        // while skipping offscreen shadow/clip/border RenderNode layers in fullscreen to save GPU VRAM.
        val columnModifier = when {
            isFullscreen -> Modifier
                .fillMaxSize()
                .background(OpalPalette.WindowCanvasBg)
            managed -> Modifier
                .fillMaxSize()
                .clipToBounds()
                .background(OpalPalette.WindowCanvasBg)
            window.isMaximized -> Modifier
                .fillMaxSize()
                .clip(winShape)
                .background(OpalPalette.WindowCanvasBg)
                .border(0.9.dp, borderColor, winShape)
            else -> Modifier
                .fillMaxSize()
                .shadow(
                    elevation = if (window.focused) 24.dp else 8.dp,
                    shape = winShape,
                    clip = false,
                )
                .clip(winShape)
                .background(OpalPalette.WindowCanvasBg)
                .border(0.9.dp, borderColor, winShape)
        }
        Column(
            modifier = columnModifier,
        ) {
            if (!managed && !isFullscreen) {
                var titleCoords by remember(window.windowId) { mutableStateOf<LayoutCoordinates?>(null) }
                var showHold by remember(window.windowId) { mutableStateOf(false) }
                var cancelEpoch by remember(window.windowId) { mutableIntStateOf(0) }
                val view = LocalView.current
                val windowFocused = LocalWindowInfo.current.isWindowFocused
                val holdScope = rememberCoroutineScope { Dispatchers.Main.immediate }
                val probeRefreshRate by rememberUpdatedState(view.display?.refreshRate ?: 60f)
                val pinnedIds by OpalWindowPinStore.pinnedIdsFlow.collectAsState()
                val filled = window.isMaximized || stageWorkArea == window.frame
                fun toggleFill() {
                    if (!toggleStageFill()) {
                        armResizeBridge(shrinking = currentWin.isMaximized || currentWin.isFullscreen)
                        BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.TOGGLE_MAXIMIZE)
                    }
                }
                fun trueFullscreen() {
                    armResizeBridge(shrinking = WindowTrafficLightPolicy.shouldArmShrinkOnFullscreenToggle(currentWin.isFullscreen))
                    BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.TOGGLE_FULLSCREEN)
                }
                val controls = WindowHeaderControls(
                    close = { BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.CLOSE) },
                    minimize = onStageMinimize ?: { BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.MINIMIZE) },
                    fullscreen = { if (!toggleStageFill()) trueFullscreen() },
                    back = { BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.SEND_BACK) },
                    dpi = onOpenAppDpi,
                    toggleFill = ::toggleFill,
                    trueFullscreen = ::trueFullscreen,
                    togglePin = { OpalWindowPinStore.toggle(currentWin.windowId) },
                    snap = { presentation ->
                        val rect = snapFrame(presentation)
                        armResizeBridge(shrinking = rect.width < currentWin.frame.width || rect.height < currentWin.frame.height)
                        if (currentStageArea != null) currentOnStageSnap(presentation, rect)
                        else BridgeClient.updateWindowFrameAsync(currentWin.windowId, rect.left, rect.top, rect.right, rect.bottom, presentation)
                    },
                    reload = { BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.RELOAD_APP) },
                )
                val plan = if (minimal) null else remember(customHeader, frameWidthDp, onOpenAppDpi != null, appIcon != null) {
                    WindowHeaderPolicy.resolve(customHeader, frameWidthDp.value, onOpenAppDpi != null, appIcon != null)
                }
                val titleMenuAllowed = !occludedByFullscreen && !multitaskPreview && !window.stageParked
                val openSettings by rememberUpdatedState<(Offset?) -> Boolean>({ anchor ->
                    val id = currentWin.windowId
                    val scope = minimalScope
                    val coordinates = titleCoords
                    if (!titleMenuAllowed || scope == null || coordinates == null || !coordinates.isAttached ||
                        !scope.isCurrent(id)) false
                    else {
                        val at = anchor ?: coordinates.localToRoot(Offset(coordinates.size.width / 2f, coordinates.size.height.toFloat()))
                        val stillHere = scope.windowGuard(currentWin)
                        if (!stillHere()) false else {
                            val actions = buildWindowHeaderActions(ctx, controls.copy(close = { scope.close(window) }),
                                null, id in pinnedIds, filled, stageWorkArea != null,
                                useStandard = {
                                    if (!WindowChromeStyleStore.setCurrentStyle(ctx, WindowChromeStyle.STANDARD))
                                        android.widget.Toast.makeText(ctx, R.string.window_chrome_save_failed, android.widget.Toast.LENGTH_SHORT).show()
                                })
                                .map { action -> action.copy(run = { if (stillHere()) action.run() }) }
                            onOpenHeaderMenu(WindowHeaderMenuRequest(id, at, actions, valid = stillHere,
                                title = ctx.getString(R.string.window_minimal_settings)))
                            true
                        }
                    }
                })
                if (minimal && minimalKeys != null && titleMenuAllowed) androidx.compose.runtime.DisposableEffect(window.windowId, minimalKeys) {
                    minimalKeys.register(window.windowId) { openSettings(null) }
                    onDispose { minimalKeys.remove(window.windowId) }
                }
                val latestToggleFill by rememberUpdatedState<() -> Unit>(::toggleFill)
                val titleDrag = Modifier.onGloballyPositioned { titleCoords = it }
                    .pointerInput(window.windowId, canvasW, canvasH, minimal, minimalCloseHost, minimalScope, densityVal, cancelEpoch,
                        headerHeightPx, windowFocused.takeIf { minimal }) {
                        var lastTapMs = 0L
                        val tapHistory = MinimalHeaderTapHistory()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = true)
                            // The title bar owns this gesture only after child chrome
                            // declined DOWN on the Main pass.
                            val secondary = currentEvent.buttons.isSecondaryPressed
                            if (minimal && (minimalScope?.isCurrent(currentWin.windowId) != true ||
                                !minimalGripContains(down.position, size) || currentEvent.changes.size != 1 ||
                                down.type == PointerType.Mouse && !secondary && !currentEvent.buttons.isPrimaryPressed)) return@awaitEachGesture
                            down.consume()
                            val rootPosition = { point: Offset -> titleCoords?.localToRoot(point) ?: point }
                            val startRoot = rootPosition(down.position)
                            val slop = if (minimal && down.type == PointerType.Mouse) 3.dp.toPx() else viewConfiguration.touchSlop
                            val dragWindowId = currentWin.windowId
                            var first: androidx.compose.ui.input.pointer.PointerEvent? = null
                            var dragging = false
                            var aborted = false
                            var holdJob: Job? = null
                            var holdCompleted = false
                            val pressWindow = currentWin
                            fun contactCurrent(): Boolean = !aborted && minimalScope?.isCurrent(dragWindowId) == true &&
                                currentWin.taskId == pressWindow.taskId && currentWin.displayId == pressWindow.displayId &&
                                currentWin.displayUniqueId == pressWindow.displayUniqueId
                            var startFrame = currentWin.frame
                            var lastLive = startFrame
                            var activeSnap: String? = null
                            var committed = false
                            var frameProbe: WindowFrameProbe? = null

                            try {
                                if (minimal) {
                                    minimalKeys?.start(dragWindowId) {
                                        aborted = true
                                        minimalCloseHost?.cancel(dragWindowId)
                                        cancelEpoch++
                                    }
                                    if (!secondary) holdJob = holdScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        delay(HOLD_FEEDBACK_MS)
                                        if (!contactCurrent()) return@launch
                                        showHold = true
                                        delay(WINDOW_SETTINGS_HOLD_MS - HOLD_FEEDBACK_MS)
                                        if (!contactCurrent()) return@launch
                                        holdCompleted = true
                                        showHold = false
                                        if (openSettings(startRoot) && down.type != PointerType.Mouse)
                                            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                    }
                                    val press = awaitMinimalHeaderPress(down, startRoot, slop, secondary, rootPosition,
                                        held = { showHold }, completed = { holdCompleted || !contactCurrent() },
                                        onMenu = { if (contactCurrent()) openSettings(it) })
                                    holdJob?.cancel()
                                    showHold = false
                                    when (press) {
                                        is MinimalHeaderPress.Drag -> { tapHistory.clear(); first = press.firstMove }
                                        is MinimalHeaderPress.Tap -> {
                                            if (!aborted && tapHistory.add(press.time, press.point, viewConfiguration.touchSlop * 2))
                                                latestToggleFill()
                                            return@awaitEachGesture
                                        }
                                        MinimalHeaderPress.Cancelled -> { tapHistory.clear(); return@awaitEachGesture }
                                    }
                                }
                                while (true) {
                                    val ev = first ?: awaitPointerEvent(PointerEventPass.Main)
                                    first = null
                                    if (minimal && (ev.changes.size != 1 || !contactCurrent())) break
                                    val change = ev.changes.firstOrNull { it.id == down.id }
                                        ?: break
                                    // Child controls own consumed gestures; do not turn their touch into a title-bar drag.
                                    if (change.isConsumed) break
                                    val curRoot = rootPosition(change.position)
                                    val dx = curRoot.x - startRoot.x
                                    val dy = curRoot.y - startRoot.y

                                    if (!dragging && change.pressed && hypot(dx, dy) >= slop) {
                                        dragging = true
                                        if (minimal) minimalCloseHost?.start(currentWin, startRoot)
                                        frameProbe = WindowFrameProbe("move", currentWin.windowId, probeRefreshRate)
                                        isInteracting = true
                                        pendingCommitFrame = null
                                        activeSnap = null
                                        val stage = currentStageArea
                                        startFrame = if (stage != null && currentWin.frame == stage) {
                                            val original = stageRestoreFrame?.takeIf { it != stage }
                                            val w = original?.width ?: (stage.width * .76f).roundToInt()
                                            val h = original?.height ?: (stage.height * .76f).roundToInt()
                                            val fraction = ((startRoot.x - stage.left) / stage.width).coerceIn(.08f, .92f)
                                            val l = (startRoot.x - w * fraction).roundToInt()
                                            val t = currentWin.frame.top
                                            WindowRect(l, t, l + w, t + h).let { StageWorkspaceLayout.clamp(it, stage) }
                                        } else if (currentWin.presentation != BridgeProtocol.Presentation.FLOATING) {
                                            val portraitCanvas = canvasH > canvasW
                                            val w = (canvasW * (if (portraitCanvas) 0.90f else 0.56f))
                                                .roundToInt().coerceAtLeast(320)
                                            val h = (canvasH * (if (portraitCanvas) 0.54f else 0.68f))
                                                .roundToInt().coerceAtLeast(300)
                                            val l = (startRoot.x.roundToInt() - w / 2)
                                                .coerceIn(10, (canvasW - w - 10).coerceAtLeast(10))
                                            val t = (currentWin.frame.top + 6).coerceAtLeast(
                                                CompositorGeometry.dpToPx(currentTopBarDp, densityVal),
                                            )
                                            WindowRect(l, t, l + w, t + h)
                                        } else {
                                            visualGeometry?.dragFrameOrLogical(currentWin) ?: currentWin.frame
                                        }
                                        lastLive = startFrame
                                        liveFrame = startFrame
                                        if (!currentWin.focused) {
                                            BridgeClient.sendWindowActionAsync(
                                                currentWin.windowId,
                                                BridgeProtocol.WinAction.FOCUS,
                                            )
                                        }
                                    }

                                    if (dragging) {
                                        if (change.pressed) {
                                            change.consume()
                                            val next = CompositorGeometry.clampMove(
                                                startFrame,
                                                dx.roundToInt(),
                                                dy.roundToInt(),
                                                canvasW,
                                                canvasH,
                                                densityVal,
                                                currentTopBarDp,
                                            )
                                            val fitted = currentStageArea?.let { StageWorkspaceLayout.clamp(next, it) } ?: next
                                            lastLive = fitted
                                            liveFrame = fitted

                                            val overClose = minimal && minimalCloseHost?.move(dragWindowId, curRoot) == true
                                            val overStage = if (overClose) { currentStageHover(null); false } else currentStageHover(curRoot)
                                            val edgeSnap = CompositorGeometry.detectSnapPresentation(
                                                curRoot.x.roundToInt().coerceIn(0, canvasW),
                                                curRoot.y.roundToInt().coerceIn(0, canvasH),
                                                canvasW,
                                                canvasH,
                                                densityVal,
                                                currentTopBarDp,
                                                currentLeftDockDp,
                                                currentRightDockDp,
                                            )
                                            val area = currentStageArea
                                            val stageSnap = area?.let { StageWorkspaceLayout.detectSnap(it, curRoot.x, curRoot.y, densityVal, canvasW, canvasH) }
                                            val snap = if (overStage || overClose) null else if (area != null) stageSnap else (edgeSnap
                                                ?: if (currentStageCenterSnap && StageSnapPolicy.isCenterTarget(curRoot.x, curRoot.y, canvasW, canvasH)) BridgeProtocol.Presentation.MAXIMIZED else null)
                                            activeSnap = snap
                                            onSnapPreviewChanged(
                                                snap?.let {
                                                    snapFrame(it)
                                                },
                                            )
                                        } else {
                                            if (minimal && ev.type != PointerEventType.Release) break
                                            change.consume()
                                            if (minimal && minimalCloseHost?.release(dragWindowId, curRoot) == true) break
                                            if (currentStageDrop(curRoot)) {
                                                // The group transaction owns visibility; do not commit a snap/frame
                                                // when a window was dropped on the Stage rail.
                                                break
                                            }
                                            val snap = currentStageArea?.let { StageWorkspaceLayout.detectSnap(it, curRoot.x, curRoot.y, densityVal, canvasW, canvasH) }
                                                ?: activeSnap.takeIf { currentStageArea == null }
                                            if (snap == BridgeProtocol.Presentation.MAXIMIZED && currentStageArea != null && currentWin.frame != currentStageArea) {
                                                stageRestoreFrame = currentWin.frame
                                            }
                                            val finalFrame = if (snap != null) {
                                                snapFrame(snap)
                                            } else {
                                                lastLive
                                            }
                                            if (finalFrame.width != currentWin.frame.width || finalFrame.height != currentWin.frame.height) {
                                                armResizeBridge(
                                                    shrinking = finalFrame.width < currentWin.frame.width ||
                                                        finalFrame.height < currentWin.frame.height,
                                                )
                                            }
                                            liveFrame = finalFrame
                                            pendingCommitFrame = finalFrame
                                            committed = true
                                            if (currentStageArea != null && snap != null) {
                                                currentOnStageSnap(snap, finalFrame)
                                            } else {
                                                BridgeClient.updateWindowFrameAsync(
                                                    windowId = currentWin.windowId,
                                                    left = finalFrame.left,
                                                    top = finalFrame.top,
                                                    right = finalFrame.right,
                                                    bottom = finalFrame.bottom,
                                                    presentation = if (currentStageArea != null) BridgeProtocol.Presentation.STAGE_AREA else snap ?: BridgeProtocol.Presentation.FLOATING,
                                                )
                                            }
                                            break
                                        }
                                    } else if (!change.pressed) {
                                        if (!change.isConsumed) {
                                            val now = SystemClock.uptimeMillis()
                                            if (now - lastTapMs <= WINDOW_DOUBLE_TAP_MS) {
                                                lastTapMs = 0L
                                                if (!toggleStageFill()) {
                                                    armResizeBridge(shrinking = currentWin.isMaximized || currentWin.isFullscreen)
                                                    BridgeClient.sendWindowActionAsync(currentWin.windowId, BridgeProtocol.WinAction.TOGGLE_MAXIMIZE)
                                                }
                                            } else {
                                                lastTapMs = now
                                                if (!currentWin.focused) {
                                                    BridgeClient.sendWindowActionAsync(
                                                        currentWin.windowId,
                                                        BridgeProtocol.WinAction.FOCUS,
                                                    )
                                                }
                                            }
                                        }
                                        break
                                    }
                                }
                            } finally {
                                if (minimal) {
                                    holdJob?.cancel()
                                    showHold = false
                                    minimalCloseHost?.cancel(dragWindowId)
                                    minimalKeys?.finish(dragWindowId)
                                }
                                frameProbe?.finish(committed)
                                currentStageHover(null)
                                onSnapPreviewChanged(null)
                                if (dragging && !committed) {
                                    pendingCommitFrame = null
                                    liveFrame = currentWin.frame
                                }
                                isInteracting = false
                            }
                        }
                    }
                if (minimal) {
                    MinimalWindowHeader(activeFrame, with(density) { headerHeightPx.toDp() },
                        stageWorkArea?.left ?: with(density) { leftDockInsetDp.dp.roundToPx() },
                        stageWorkArea?.right ?: canvasW - with(density) { rightDockInsetDp.dp.roundToPx() },
                        window.focused, showHold, window.title, ctx.getString(
                            if (filled) R.string.taskbar_ctx_restore_size else R.string.taskbar_ctx_maximize),
                        onSettings = { openSettings(null) },
                        onFill = { if (minimalScope?.isCurrent(window.windowId) == true) toggleFill() },
                        dragModifier = titleDrag)
                } else if (plan != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().height(CompositorGeometry.HEADER_HEIGHT_DP.dp)
                            .desktopTitleBarFilm(headerBg).then(titleDrag)
                            .padding(horizontal = WindowHeaderPolicy.HORIZONTAL_PADDING_DP.dp),
                    ) {
                        Box(Modifier.weight(1f)) {
                            StandardWindowHeaderControls(ctx, window, plan, appIcon, controls) { anchor ->
                                val actions = buildWindowHeaderActions(ctx, controls, plan, window.windowId in pinnedIds, filled, stageWorkArea != null)
                                onOpenHeaderMenu(WindowHeaderMenuRequest(window.windowId, anchor, actions))
                            }
                        }
                    }
                }

                if (!minimal) Box(Modifier.fillMaxWidth().height(0.75.dp).background(OpalPalette.DividerColor))
            }

            // One mounted surface; fixed render resolutions fit inside the window without stretching.
            val canvas = if (isFullscreen) androidx.compose.ui.graphics.Color.Black else OpalPalette.WindowCanvasBg
            Box(Modifier.weight(1f).fillMaxWidth().then(if (managed) Modifier.clipToBounds() else Modifier).background(canvas),
                contentAlignment = Alignment.Center) {
                val aspect = window.contentWidth.coerceAtLeast(1).toFloat() / window.contentHeight.coerceAtLeast(1)
                // Presentation-only letterboxing. Keep the same keyed TextureView and map input
                // from its actual content bounds even while the primary resize is settling.
                val fitOrientation = (isFullscreen || window.isMaximized) &&
                    ((window.contentWidth > window.contentHeight) != (activeFrame.width > activeFrame.height - headerHeightPx))
                val surfaceWindow = if ((managed || fitOrientation) && !window.renderResolutionPinned)
                    window.copy(renderResolutionPinned = true) else window
                WindowSurfaceHost(
                    window = surfaceWindow,
                    workspaceMode = workspaceMode,
                    headerHeightPx = headerHeightPx,
                    onTouchFocusRequested = {
                        BridgeClient.sendWindowActionAsync(window.windowId, BridgeProtocol.WinAction.FOCUS)
                    },
                    occludedByFullscreen = occludedByFullscreen,
                    resizeCommitToken = resizeCommitToken,
                    resizeCommitShrink = resizeCommitShrink,
                    topCropPreviewDp = topCropPreviewDp,
                    multitaskCard = managed,
                    previewOnly = multitaskPreview,
                    modifier = when {
                        managed -> {
                            val (w, h) = MultitaskLayoutPolicy.contentFit(window.contentWidth, window.contentHeight,
                                activeFrame.width, activeFrame.height)
                            with(density) { Modifier.size(w.toDp(), h.toDp()) }.graphicsLayer {
                                val (sx, sy) = contentScales.correction(w, h, activeFrame.width, activeFrame.height)
                                scaleX = sx
                                scaleY = sy
                            }
                        }
                        surfaceWindow.renderResolutionPinned -> Modifier.aspectRatio(aspect)
                        else -> Modifier.fillMaxSize()
                    },
                )
            }
        }

        // 8-Way Live GPU Resize Handles (pure GPU frame preview during drag; single atomic VirtualDisplay resize on commit)
        multitaskChrome?.invoke()
        if (!managed && !window.isMaximized && !isFullscreen && (!minimal || stageWorkArea != window.frame)) {
            val onStart = {
                isInteracting = true
                pendingCommitFrame = null
            }
            val onCommit: (WindowRect) -> Unit = { committed ->
                if (committed.width != currentWin.frame.width || committed.height != currentWin.frame.height) {
                    armResizeBridge(
                        shrinking = committed.width < currentWin.frame.width ||
                            committed.height < currentWin.frame.height,
                    )
                }
                liveFrame = committed
                pendingCommitFrame = committed
                isInteracting = false
            }
            val onCancel = {
                pendingCommitFrame = null
                isInteracting = false
                liveFrame = currentWin.frame
            }

            val getFrameCoords = { frameCoords }
            if (minimal) {
                ResizeHandleZone(ResizeEdge.SE, Alignment.BottomEnd, Modifier.size(26.dp), currentWin, headerHeightPx,
                    getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel,
                    showGrip = true, topBarDp = currentTopBarDp, stageArea = stageWorkArea, minimalScope = minimalScope)
            } else {
            ResizeHandleZone(ResizeEdge.E, Alignment.CenterEnd, Modifier.width(14.dp).height((frameHeightDp - 52.dp).coerceAtLeast(36.dp)), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.W, Alignment.CenterStart, Modifier.width(14.dp).height((frameHeightDp - 52.dp).coerceAtLeast(36.dp)), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.S, Alignment.BottomCenter, Modifier.height(14.dp).width((frameWidthDp - 52.dp).coerceAtLeast(36.dp)), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.N, Alignment.TopCenter, Modifier.height(5.dp).width((frameWidthDp - 180.dp).coerceAtLeast(36.dp)), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.SE, Alignment.BottomEnd, Modifier.size(26.dp), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, showGrip = true, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.SW, Alignment.BottomStart, Modifier.size(26.dp), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.NE, Alignment.TopEnd, Modifier.size(16.dp), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            ResizeHandleZone(ResizeEdge.NW, Alignment.TopStart, Modifier.size(16.dp), currentWin, headerHeightPx, getFrameCoords, canvasW, canvasH, densityVal, onStart, { liveFrame = it }, onCommit, onCancel, topBarDp = currentTopBarDp, stageArea = stageWorkArea)
            }
        }
    }
}
