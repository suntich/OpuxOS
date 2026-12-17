package io.github.lengsukq.opaldesk.compositor

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.input.WindowMouseLifecycleDiagnostics
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.OpalPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private const val WINDOW_SURFACE_DIAGNOSTIC_SETTLE_MS = 300L

internal val LocalDesktopRenderGrant = staticCompositionLocalOf<DesktopRenderGrant?> { null }

@androidx.compose.runtime.Composable
internal fun rememberDesktopCommandScope(): kotlinx.coroutines.CoroutineScope {
    val grant = LocalDesktopRenderGrant.current ?: DesktopSessionCoordinator.commandGrant()
    return androidx.compose.runtime.rememberCoroutineScope { DesktopSessionCoordinator.commandContext(grant) }
}

internal fun drainWindowSurfaceOperations(onDrained: () -> Unit) =
    WindowSurfaceCoordinator.drain(onDrained)

internal fun completeWindowSurfaceRelease(grant: DesktopRenderGrant) =
    WindowSurfaceCoordinator.completeRelease(grant)

// Multitask cards already fit the full buffer without window chrome. A desktop crop
// can remove the app's own toolbar. Resolve once for both the texture and input.
internal fun windowSurfaceTopCropPx(
    multitaskCard: Boolean, previewDp: Int?, savedDp: Int?, contentDpi: Int, contentHeight: Int,
): Int {
    if (multitaskCard) return 0
    val dp = previewDp ?: savedDp ?: 0
    if (dp <= 0) return 0
    val maxCrop = (contentHeight * 0.14f).roundToInt().coerceAtLeast(0)
    return (dp * (contentDpi.coerceAtLeast(120) / 160f)).roundToInt().coerceIn(0, maxCrop)
}

/**
 * Hardware-accelerated `TextureView` (`GL_TEXTURE_EXTERNAL_OES`) client surface host for a single
 * isolated VirtualDisplay window, paired with seamless LRU hibernation snapshot fallback.
 *
 * Because `TextureView` participates directly in the parent RenderNode tree (unlike `SurfaceView`
 * holes), moving, clipping, rounding corners, and scaling the window happens in strict 0-frame-lag
 * lockstep with the integrated macOS window chrome at native display refresh rate (60–165Hz).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun WindowSurfaceHost(
    window: CompositorWindow,
    workspaceMode: WorkspaceMode,
    headerHeightPx: Int,
    onTouchFocusRequested: () -> Unit,
    occludedByFullscreen: Boolean = false,
    resizeCommitToken: Long = 0L,
    resizeCommitShrink: Boolean = false,
    modifier: Modifier = Modifier,
    topCropPreviewDp: Int? = null,
    previewOnly: Boolean = false,
    multitaskCard: Boolean = false,
) {
    val hostCtx = LocalContext.current
    val renderGrant = LocalDesktopRenderGrant.current
    val visualGeometry = LocalWindowVisualGeometry.current
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val savedCropDp = profileState.workingConfig.appTopCropDps[window.pkg]
    val cropTopDisplayPx = windowSurfaceTopCropPx(
        multitaskCard, topCropPreviewDp, savedCropDp,
        window.contentDpi, window.contentHeight,
    )

    val currentWin by rememberUpdatedState(window)
    val currentPreviewOnly by rememberUpdatedState(previewOnly)
    val currentHeaderPx by rememberUpdatedState(headerHeightPx)
    val currentFocusCb by rememberUpdatedState(onTouchFocusRequested)
    val currentCropTopPx by rememberUpdatedState(cropTopDisplayPx)

    var hibernateBitmap by remember(window.windowId) { mutableStateOf<Bitmap?>(null) }
    var hasRenderedLiveFrame by remember(window.windowId, renderGrant) { mutableStateOf(false) }
    var surfaceEpoch by remember(window.windowId) { mutableLongStateOf(0L) }
    var restoreTimedOut by remember(window.windowId) { mutableStateOf(false) }
    val restoreReady = window.displayId > 0 && window.taskVerified && hasRenderedLiveFrame
    LaunchedEffect(window.windowId, surfaceEpoch, window.isHibernated, occludedByFullscreen, restoreReady) {
        restoreTimedOut = false
        if (!restoreReady && !window.isHibernated && !occludedByFullscreen) {
            delay(8_000)
            restoreTimedOut = true
        }
    }
    var surfaceContainer by remember(window.windowId) { mutableStateOf<WindowSurfaceContainerView?>(null) }
    val diagnostics = remember(window.windowId) { WindowSurfaceDiagnostics() }
    val diagnosticSetup = WindowSurfaceDiagnosticSetup(workspaceMode, savedCropDp, topCropPreviewDp, cropTopDisplayPx)
    val currentDiagnosticSetup by rememberUpdatedState(diagnosticSetup)
    LaunchedEffect(diagnosticSetup, surfaceEpoch) {
        delay(WINDOW_SURFACE_DIAGNOSTIC_SETTLE_MS)
        val view = surfaceContainer?.textureView ?: return@LaunchedEffect
        if (hasRenderedLiveFrame) diagnostics.settledSetup(currentWin, view, diagnosticSetup)
    }
    var resizeBridgeGen by remember(window.windowId) { mutableLongStateOf(0L) }
    var resizeBridgeSettleMs by remember(window.windowId) { mutableLongStateOf(ResizeBridgePolicy.SHRINK_MIN_SETTLE_MS) }
    var lastHandledCommitToken by remember(window.windowId) { mutableLongStateOf(resizeCommitToken) }
    var lastCommittedContentSize by remember(window.windowId) {
        mutableStateOf(window.contentWidth to window.contentHeight)
    }
    val liveFrameCounter = remember(window.windowId) { AtomicLong(0L) }
    // UI-thread-only probe. Observe the existing frame callback without logging on every frame.
    val resizeFrameProbe = remember(window.windowId) { LongArray(2) }
    val hoverInputState = remember(window.windowId) { WindowHoverInputState() }

    LaunchedEffect(window.windowId, window.isHibernated, window.hasSnapshot, window.snapshotVersion, occludedByFullscreen) {
        if (window.isHibernated || occludedByFullscreen) {
            hasRenderedLiveFrame = false
            flushStylusHoverExitIfActive(currentWin, hoverInputState)
            surfaceContainer?.clearResizeBridgeImmediately()
        }
        // Off-page and fullscreen-covered windows cannot show a snapshot. Re-enter on reveal.
        if (!window.hasSnapshot || occludedByFullscreen) return@LaunchedEffect
        val bmp = withContext(Dispatchers.IO) {
            BridgeClient.fetchWindowSnapshotBitmap(window.windowId, window.snapshotVersion)
        }
        if (bmp != null && !bmp.isRecycled) hibernateBitmap = bmp
    }

    // Schedule settle/fade-out whenever CompositorWindowNode synchronously armed the native bridge overlay
    LaunchedEffect(resizeCommitToken) {
        if (resizeCommitToken != lastHandledCommitToken) {
            lastHandledCommitToken = resizeCommitToken
            if (hasRenderedLiveFrame && !window.isHibernated && !occludedByFullscreen) {
                val container = surfaceContainer
                if (container != null && container.isResizeBridgeShowing) {
                    val animScale = readTransitionAnimationScale(hostCtx)
                    val settleMs = ResizeBridgePolicy.computeMinSettleDelayMs(
                        oldW = if (resizeCommitShrink) 1000 else 800,
                        oldH = if (resizeCommitShrink) 1000 else 800,
                        newW = if (resizeCommitShrink) 800 else 1000,
                        newH = if (resizeCommitShrink) 800 else 1000,
                        transitionAnimScale = animScale,
                    )
                    resizeBridgeSettleMs = settleMs
                    resizeBridgeGen += 1L
                    OpalLogStore.i("ResizeBridge", "armedCommit wid=${window.windowId} shrink=$resizeCommitShrink settleMs=$settleMs")
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onGloballyPositioned { visualGeometry?.updateContent(window.windowId, it) }
            .background(if (window.isFullscreen) androidx.compose.ui.graphics.Color.Black else OpalPalette.WindowCanvasBg)
            .then(if (previewOnly) Modifier else Modifier.windowSurfaceHoverAndScrollInput(
                windowId = window.windowId,
                getCurrentWindow = { currentWin },
                getCurrentHeaderPx = { currentHeaderPx },
                getCurrentCropTopPx = { currentCropTopPx },
                hoverInputState = hoverInputState,
                visualGeometry = visualGeometry,
            )),
    ) {
        if (!window.isHibernated && !occludedByFullscreen) {
            val holderState = remember(window.windowId, renderGrant) { SurfaceBindHolder(window.windowId, renderGrant) }

            DisposableEffect(window.windowId, holderState) {
                onDispose {
                    flushStylusHoverExitIfActive(currentWin, hoverInputState)
                    surfaceContainer?.let { container ->
                        container.clearResizeBridgeImmediately()
                        LiveWindowPreviewRegistry.unregisterContainer(window.windowId, container)
                    }
                    surfaceContainer = null
                    holderState.releaseAll(notifyDaemon = true)
                }
            }

            // Keep SurfaceTexture buffer size synchronized with daemon VirtualDisplay resolution and
            // arm/re-arm the in-hierarchy freeze-frame bridge across VirtualDisplay.resize() settle.
            LaunchedEffect(window.contentWidth, window.contentHeight) {
                val cw = window.contentWidth.coerceAtLeast(240)
                val ch = window.contentHeight.coerceAtLeast(200)
                val (prevW, prevH) = lastCommittedContentSize
                lastCommittedContentSize = window.contentWidth to window.contentHeight
                if (hasRenderedLiveFrame && prevW > 0 && prevH > 0 &&
                    (prevW != window.contentWidth || prevH != window.contentHeight)
                ) {
                    val animScale = readTransitionAnimationScale(hostCtx)
                    val settleMs = ResizeBridgePolicy.computeMinSettleDelayMs(
                        oldW = prevW,
                        oldH = prevH,
                        newW = window.contentWidth,
                        newH = window.contentHeight,
                        transitionAnimScale = animScale,
                    )
                    if (settleMs > 0L) {
                        val armed = LiveWindowPreviewRegistry.armResizeBridgeSync(window.windowId, preserveAspect = window.stageFrame)
                        if (armed) {
                            resizeBridgeSettleMs = settleMs
                            resizeBridgeGen += 1L
                            OpalLogStore.i(
                                "ResizeBridge",
                                "armedScene wid=${window.windowId} ${prevW}x${prevH}->${window.contentWidth}x${window.contentHeight} settleMs=$settleMs",
                            )
                        }
                    }
                }
                holderState.updateBufferSize(cw, ch)
                if (prevW != window.contentWidth || prevH != window.contentHeight) {
                    val tv = surfaceContainer?.textureView
                    OpalLogStore.i("DisplayDiag", "scene_resize wid=${window.windowId} tid=${window.taskId} display=${window.displayId} " +
                        "old=${prevW}x${prevH} content=${cw}x${ch}@${window.contentDpi}dpi " +
                        "presentation=${window.presentation} view=${tv?.width}x${tv?.height} requestedBuffer=${cw}x${ch} actualProducerBuffer=unavailable")
                }
            }

            // Hold the pre-resize freeze frame across BLASTSync + SurfaceFlinger setDisplaySize + ShellTransition,
            // then fade out cleanly on the first settled live frame (with a bounded timeout for static apps).
            LaunchedEffect(resizeBridgeGen) {
                if (resizeBridgeGen <= 0L) return@LaunchedEffect
                val container = surfaceContainer ?: return@LaunchedEffect
                if (!container.isResizeBridgeShowing) return@LaunchedEffect
                val startMs = SystemClock.uptimeMillis()
                val framesAtStart = liveFrameCounter.get()
                resizeFrameProbe[0] = startMs
                resizeFrameProbe[1] = 0L
                try {
                delay(resizeBridgeSettleMs)
                val cw = currentWin.contentWidth.coerceAtLeast(240)
                val ch = currentWin.contentHeight.coerceAtLeast(200)
                container.textureView.forceSyncBufferSize(cw, ch)
                holderState.updateBufferSize(cw, ch)
                applyTopCropTransform(container.textureView, currentCropTopPx, ch)
                val framesAtSettle = liveFrameCounter.get()
                val deadlineMs = SystemClock.uptimeMillis() + ResizeBridgePolicy.POST_SETTLE_FRAME_WAIT_MS
                while (liveFrameCounter.get() - framesAtSettle < 2L && SystemClock.uptimeMillis() < deadlineMs) {
                    delay(16L)
                }
                OpalLogStore.i(
                    "ResizeBridge",
                    "release wid=${window.windowId} postFrames=${liveFrameCounter.get() - framesAtSettle} elapsedMs=${SystemClock.uptimeMillis() - startMs} confirmed=${liveFrameCounter.get() - framesAtSettle >= 2L}",
                )
                val tv = container.textureView
                val matrix = android.graphics.Matrix()
                tv.getTransform(matrix)
                val values = FloatArray(9)
                matrix.getValues(values)
                val first = resizeFrameProbe[1]
                OpalLogStore.i("DisplayDiag", "resize_bridge wid=${currentWin.windowId} tid=${currentWin.taskId} display=${currentWin.displayId} " +
                    "generation=$resizeBridgeGen content=${cw}x${ch}@${currentWin.contentDpi}dpi " +
                    "view=${tv.width}x${tv.height} requestedBuffer=${cw}x${ch} actualProducerBuffer=unavailable " +
                    "transformScale=${values[0]},${values[4]} transformTranslate=${values[2]},${values[5]} cropPx=$currentCropTopPx " +
                    "framesDuringSettle=${framesAtSettle - framesAtStart} framesAfterSettle=${liveFrameCounter.get() - framesAtSettle} " +
                    "firstCallbackMs=${if (first > 0L) first - startMs else -1L} totalMs=${SystemClock.uptimeMillis() - startMs}")
                container.fadeOutResizeBridge(ResizeBridgePolicy.FADE_OUT_MS)
                } finally {
                    resizeFrameProbe[0] = 0L
                    resizeFrameProbe[1] = 0L
                }
            }

            key(holderState) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WindowSurfaceContainerView(ctx).apply {
                            surfaceContainer = this
                            LiveWindowPreviewRegistry.registerContainer(window.windowId, this)
                            val tv = textureView
                            if (io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge.sessionFlow.value.isRemoteCastDisplay) {
                                tv.pointerIcon = android.view.PointerIcon.getSystemIcon(ctx, android.view.PointerIcon.TYPE_NULL)
                            }
                            // Opaque app surfaces skip per-pixel GPU alpha blending against the desktop backdrop.
                            tv.isOpaque = true
                            LiveWindowPreviewRegistry.register(window.windowId, tv)
                            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                    surfaceEpoch++
                                    hasRenderedLiveFrame = false
                                    LiveWindowPreviewRegistry.register(currentWin.windowId, tv)
                                    val w = currentWin.contentWidth.coerceAtLeast(240)
                                    val h = currentWin.contentHeight.coerceAtLeast(200)
                                    val activeFps = resolveHostDisplayRefreshRate(tv)
                                    tv.forceSyncBufferSize(w, h)
                                    tv.post {
                                        // A rotation/resize or a new texture may arrive before this runs.
                                        if (tv.surfaceTexture === st) {
                                            val latestW = currentWin.contentWidth.coerceAtLeast(240)
                                            val latestH = currentWin.contentHeight.coerceAtLeast(200)
                                            tv.forceSyncBufferSize(latestW, latestH)
                                            applyTopCropTransform(tv, currentCropTopPx, latestH)
                                        }
                                    }
                                    holderState.attachAsync(st, activeFps)
                                }

                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                                    // Keep buffer dimensions strictly synced with the daemon's committed VirtualDisplay
                                    // resolution so transient GPU resize drags or TextureView relayouts never clobber
                                    // SurfaceFlinger's BufferQueue back to view bounds (which clips/zooms content).
                                    val cw = currentWin.contentWidth.coerceAtLeast(240)
                                    val ch = currentWin.contentHeight.coerceAtLeast(200)
                                    tv.forceSyncBufferSize(cw, ch)
                                    tv.post {
                                        if (tv.surfaceTexture === st) {
                                            val latestW = currentWin.contentWidth.coerceAtLeast(240)
                                            val latestH = currentWin.contentHeight.coerceAtLeast(200)
                                            tv.forceSyncBufferSize(latestW, latestH)
                                            applyTopCropTransform(tv, currentCropTopPx, latestH)
                                        }
                                    }
                                    holderState.updateBufferSize(cw, ch)
                                }

                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    flushStylusHoverExitIfActive(currentWin, hoverInputState)
                                    LiveWindowPreviewRegistry.unregister(currentWin.windowId, tv)
                                    OpalLogStore.i("Surface", "TextureView destroyed wid=${currentWin.windowId} hadFrame=$hasRenderedLiveFrame")
                                    hasRenderedLiveFrame = false
                                    holderState.onTextureDestroyed(st)
                                    // Return false so OpalSurfBind releases Surface BEFORE SurfaceTexture,
                                    // preventing native BufferQueue/writeToParcel use-after-free races.
                                    return false
                                }

                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                    if (tv.surfaceTexture !== st || !holderState.isCurrentTexture(st)) return
                                    liveFrameCounter.incrementAndGet()
                                    if (resizeFrameProbe[0] > 0L && resizeFrameProbe[1] == 0L) {
                                        resizeFrameProbe[1] = SystemClock.uptimeMillis()
                                    }
                                    val generation = renderGrant?.generation ?: 0L
                                    if (!hasRenderedLiveFrame) {
                                        LiveWindowPreviewRegistry.markRendered(currentWin.windowId, tv, generation, liveFrameCounter)
                                        val cw = currentWin.contentWidth.coerceAtLeast(240)
                                        val ch = currentWin.contentHeight.coerceAtLeast(200)
                                        tv.forceSyncBufferSize(cw, ch)
                                        hasRenderedLiveFrame = true
                                        diagnostics.firstFrame(currentWin, tv, currentDiagnosticSetup)
                                        OpalLogStore.i("Surface", "First live frame rendered wid=${currentWin.windowId} pkg=${currentWin.pkg}")
                                    }
                                    LiveWindowPreviewRegistry.recordStageFrame(currentWin, generation, tv, st)
                                }
                            }

                            val sideNavTouchFilter = CompositorGeometry.SideNavigationTouchFilter()
                            val contactSequence = WindowContactSequence()
                            tv.setOnTouchListener { v, ev ->
                                WindowMouseLifecycleDiagnostics.window(ev, currentWin.windowId, currentWin.displayId, "touch-listener")
                                if (currentPreviewOnly) return@setOnTouchListener false
                                if (ev?.actionMasked == MotionEvent.ACTION_DOWN) {
                                    v.parent?.requestDisallowInterceptTouchEvent(true)
                                }
                                if (ev == null || v.width <= 0 || v.height <= 0) return@setOnTouchListener false
                                val masked = ev.actionMasked
                                val isMouse = isMouseMotionEvent(ev)
                                if (masked == MotionEvent.ACTION_DOWN && isMouse &&
                                    CompositorGeometry.isSideNavigationOnlyMouseButton(ev.buttonState)
                                ) {
                                    if (visualGeometry.isWindowPointOccluded(
                                            target = currentWin,
                                            localX = ev.x,
                                            localY = (if (currentWin.isFullscreen) 0 else currentHeaderPx) + ev.y,
                                            contentHeaderPx = if (currentWin.isFullscreen) 0 else currentHeaderPx,
                                            visibleWindows = BridgeClient.sceneFlow.value.visibleWindows,
                                        )
                                    ) {
                                        sideNavTouchFilter.reset()
                                        return@setOnTouchListener false
                                    }
                                }
                                if (sideNavTouchFilter.shouldSuppress(masked, isMouse, ev.buttonState)) {
                                    contactSequence.finish()
                                    if (masked == MotionEvent.ACTION_DOWN && !currentWin.focused) {
                                        currentFocusCb()
                                    }
                                    return@setOnTouchListener true
                                }
                                val win = currentWin
                                val target = if (win.isLive) WindowContactSequence.Target(
                                    win.displayId, win.displayUniqueId, win.taskId,
                                ) else null
                                if (masked == MotionEvent.ACTION_DOWN) {
                                    contactSequence.begin(ev.downTime, target)
                                } else if (!contactSequence.accepts(ev.downTime, target)) {
                                    // DOWN was discarded during restore (or belonged to a replaced
                                    // display). Never inject the orphan UP/MOVE into the new task.
                                    WindowMouseLifecycleDiagnostics.route(ev, win.windowId, win.displayId, "stale-contact")
                                    contactSequence.finish()
                                    return@setOnTouchListener true
                                }
                                val handled = forwardMotionEventToWindow(
                                    v.width, v.height, ev, currentWin, currentHeaderPx, currentCropTopPx,
                                    currentFocusCb, hoverInputState, visualGeometry,
                                )
                                if (!handled || masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
                                    contactSequence.finish()
                                }
                                handled
                            }
                            tv.setOnGenericMotionListener { v, ev ->
                                WindowMouseLifecycleDiagnostics.window(ev, currentWin.windowId, currentWin.displayId, "generic-listener")
                                if (currentPreviewOnly) return@setOnGenericMotionListener false
                                handleGenericMotionForWindow(
                                    v.width, v.height, ev, currentWin, currentHeaderPx, currentCropTopPx,
                                    hoverInputState, currentFocusCb, visualGeometry,
                                )
                            }
                        }
                    },
                    update = { container ->
                        surfaceContainer = container
                        val remoteCursor = io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge.sessionFlow.value.isRemoteCastDisplay
                        val desiredPointerIcon = if (remoteCursor) android.view.PointerIcon.getSystemIcon(
                            container.context, android.view.PointerIcon.TYPE_NULL,
                        ) else null
                        if (container.textureView.pointerIcon != desiredPointerIcon) {
                            container.textureView.pointerIcon = desiredPointerIcon
                        }
                        val cw = window.contentWidth.coerceAtLeast(240)
                        val ch = window.contentHeight.coerceAtLeast(200)
                        container.textureView.syncBufferSize(cw, ch)
                        applyTopCropTransform(container.textureView, cropTopDisplayPx, ch)
                        // Draw order and touch hit-testing across overlapping AndroidViews are driven
                        // strictly by Compose Modifier.zIndex (AndroidViewsHandler.dispatchDraw is a
                        // no-op and dispatchTouchEvent returns true) plus geometric occlusion guards.
                        // Keeping translationZ at 0f avoids HWUI RenderNode Z-barrier churn on release.
                        if (container.translationZ != 0f) container.translationZ = 0f
                        (container.parent as? View)?.let { holderView ->
                            if (holderView.translationZ != 0f) holderView.translationZ = 0f
                        }
                    },
                )
            }

            // Reuse the existing frame counter; no per-frame work is added by the HUD.
            if (!previewOnly) WindowPerformanceHud(window, liveFrameCounter, restoreReady, Modifier.align(Alignment.TopEnd))

            // Seamless wake bridge: keep showing frozen snapshot until the live VirtualDisplay draws frame 1
            val readiness = WindowRestoreReadiness.evaluate(window.displayId, if (window.taskVerified) window.taskId else -1, hasRenderedLiveFrame, restoreTimedOut)
            if (previewOnly && !hasRenderedLiveFrame) {
                MultitaskPassivePreview(window, hibernateBitmap)
            } else if (!previewOnly && readiness != WindowRestoreReadiness.READY && readiness != WindowRestoreReadiness.FRAME_UNVERIFIED) {
                WindowWakeSnapshotOverlay(window = window, hibernateBitmap = hibernateBitmap, readiness = readiness,
                    showSnapshot = !hasRenderedLiveFrame || window.displayId <= 0)
            }
        } else if (occludedByFullscreen && !window.isHibernated) {
            // Completely covered by a fullscreen window: Surface is detached so SurfaceFlinger halts
            // background VirtualDisplay rendering while preserving the live task & display lease.
            Box(modifier = Modifier.fillMaxSize().background(OpalPalette.WindowCanvasBg))
        } else {
            // Hibernated window view: renders frozen TaskSnapshot with one-tap instant wake
            if (previewOnly) MultitaskPassivePreview(window, hibernateBitmap)
            else WindowHibernateCard(window = window, hibernateBitmap = hibernateBitmap)
        }
    }
}

/**
 * Pure JVM-testable per-window Surface ownership & generation gate.
 * Prevents stale `onDispose` callbacks from detaching a newly mounted `TextureView` for the same
 * `windowId` and cancels queued attach tasks if the `SurfaceTexture` is destroyed first.
 */
internal class WindowSurfaceGenerationGate {
    private val lock = Any()
    private var nextOpGen = 0L
    private val activeHolderByWindow = HashMap<Int, Long>()
    private val latestOpGenByWindow = HashMap<Int, Long>()
    private val pendingDaemonDetachByWindow = HashMap<Int, Boolean>()

    fun onAttachRequested(windowId: Int, holderToken: Long): Long = synchronized(lock) {
        val gen = ++nextOpGen
        activeHolderByWindow[windowId] = holderToken
        latestOpGenByWindow[windowId] = gen
        pendingDaemonDetachByWindow[windowId] = true
        gen
    }

    fun isAttachStillValid(windowId: Int, holderToken: Long, opGen: Long): Boolean = synchronized(lock) {
        activeHolderByWindow[windowId] == holderToken && latestOpGenByWindow[windowId] == opGen
    }

    /**
     * Invalidates queued attaches for [holderToken] and returns `true` iff the daemon's
     * VirtualDisplay should detach its Surface immediately BEFORE `st.release()` abandons the
     * BufferQueue consumer.
     */
    fun onTextureDestroyed(windowId: Int, holderToken: Long): Boolean = synchronized(lock) {
        if (activeHolderByWindow[windowId] == holderToken) {
            latestOpGenByWindow[windowId] = ++nextOpGen
            pendingDaemonDetachByWindow.remove(windowId) == true
        } else {
            false
        }
    }

    /**
     * Returns `true` iff [holderToken] is still the active owner of [windowId] and has not yet
     * detached the daemon surface in [onTextureDestroyed].
     */
    fun onHolderDisposed(windowId: Int, holderToken: Long): Boolean = synchronized(lock) {
        if (activeHolderByWindow[windowId] == holderToken) {
            activeHolderByWindow.remove(windowId)
            latestOpGenByWindow[windowId] = ++nextOpGen
            pendingDaemonDetachByWindow.remove(windowId) == true
        } else {
            false
        }
    }
}

private object WindowSurfaceCoordinator {
    private val nextHolderToken = AtomicLong(1L)
    val gate = WindowSurfaceGenerationGate()
    private val bindExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OpalSurfBind").apply { isDaemon = true }
    }
    // Confined strictly to bindExec so Surface creation, Parcel marshaling, and release() never race.
    private val boundSurfaceByHolder = HashMap<Long, Surface>()
    private data class DeferredRelease(val grant: DesktopRenderGrant, val surface: Surface?,
                                       val texture: SurfaceTexture?, var destroyed: Boolean)
    private val deferred = mutableListOf<DeferredRelease>()

    fun completeRelease(grant: DesktopRenderGrant) {
        bindExec.execute {
            val done = deferred.filter { it.grant === grant }
            deferred.removeAll(done.toSet())
            done.forEach {
                runCatching { it.surface?.release() }
                if (it.destroyed) runCatching { it.texture?.release() }
            }
        }
    }

    fun allocateHolderToken(): Long = nextHolderToken.getAndIncrement()

    fun drain(onDrained: () -> Unit) {
        bindExec.execute { onDrained() }
    }

    fun attachAsync(
        grant: DesktopRenderGrant?,
        windowId: Int,
        holderToken: Long,
        st: SurfaceTexture,
        fps: Float,
    ) {
        if (grant == null || !DesktopSessionCoordinator.isCurrent(grant)) return
        val opGen = gate.onAttachRequested(windowId, holderToken)
        bindExec.execute {
            if (!DesktopSessionCoordinator.isCurrent(grant) || !gate.isAttachStillValid(windowId, holderToken, opGen)) {
                return@execute
            }
            val surf = try {
                Surface(st)
            } catch (_: Throwable) {
                return@execute
            }
            val prev = boundSurfaceByHolder.put(holderToken, surf)
            try {
                prev?.release()
            } catch (_: Throwable) {
            }
            if (!DesktopSessionCoordinator.isCurrent(grant) || !gate.isAttachStillValid(windowId, holderToken, opGen)) {
                boundSurfaceByHolder.remove(holderToken, surf)
                try {
                    surf.release()
                } catch (_: Throwable) {
                }
                return@execute
            }
            // Use daemon committed geometry, not a stale client-side snapshot.
            BridgeClient.attachWindowSurface(grant, windowId, surf, 0, 0, 0, fps)
        }
    }

    fun releaseDestroyedTexture(grant: DesktopRenderGrant?, windowId: Int, holderToken: Long, st: SurfaceTexture) {
        val shouldDetachFirst = gate.onTextureDestroyed(windowId, holderToken)
        bindExec.execute {
            // Detach VirtualDisplay producer BEFORE releasing Surface & SurfaceTexture consumer
            // so high-FPS MediaCodec/GLES producers never hit an abandoned BufferQueue.
            val prev = boundSurfaceByHolder.remove(holderToken)
            if (shouldDetachFirst && grant != null &&
                !BridgeClient.detachWindowSurface(grant, windowId, releaseDisplay = false) &&
                DesktopSessionCoordinator.hasGrant(grant)) {
                deferred.add(DeferredRelease(grant, prev, st, true))
                return@execute
            }
            try {
                prev?.release()
            } catch (_: Throwable) {
            }
            try {
                st.release()
            } catch (_: Throwable) {
            }
        }
    }

    fun releaseObsoleteTexture(st: SurfaceTexture) {
        bindExec.execute {
            val retained = deferred.firstOrNull { it.texture === st }
            if (retained != null) {
                retained.destroyed = true
                return@execute
            }
            try { st.release() } catch (_: Throwable) {}
        }
    }

    fun disposeHolder(grant: DesktopRenderGrant?, windowId: Int, holderToken: Long, notifyDaemon: Boolean, texture: SurfaceTexture?) {
        val shouldDetach = gate.onHolderDisposed(windowId, holderToken) && notifyDaemon
        bindExec.execute {
            val prev = boundSurfaceByHolder.remove(holderToken)
            if (shouldDetach && grant != null &&
                !BridgeClient.detachWindowSurface(grant, windowId, releaseDisplay = false) &&
                DesktopSessionCoordinator.hasGrant(grant)) {
                deferred.add(DeferredRelease(grant, prev, texture, false))
                return@execute
            }
            try {
                prev?.release()
            } catch (_: Throwable) {
            }
        }
    }
}

private class SurfaceBindHolder(private val windowId: Int, private val grant: DesktopRenderGrant?) {
    private val holderToken = WindowSurfaceCoordinator.allocateHolderToken()

    @Volatile
    private var surfaceTexture: SurfaceTexture? = null

    fun attachAsync(st: SurfaceTexture, fps: Float) {
        surfaceTexture = st
        WindowSurfaceCoordinator.attachAsync(grant, windowId, holderToken, st, fps)
    }

    fun isCurrentTexture(st: SurfaceTexture): Boolean = surfaceTexture === st

    fun updateBufferSize(w: Int, h: Int) {
        try {
            surfaceTexture?.setDefaultBufferSize(w, h)
        } catch (_: Throwable) {
        }
    }

    fun onTextureDestroyed(st: SurfaceTexture) {
        if (surfaceTexture !== st) {
            WindowSurfaceCoordinator.releaseObsoleteTexture(st)
            return
        }
        surfaceTexture = null
        WindowSurfaceCoordinator.releaseDestroyedTexture(grant, windowId, holderToken, st)
    }

    fun releaseAll(notifyDaemon: Boolean) {
        val previous = surfaceTexture
        surfaceTexture = null
        WindowSurfaceCoordinator.disposeHolder(grant, windowId, holderToken, notifyDaemon, previous)
    }
}
