package io.github.lengsukq.opaldesk.compositor

import android.widget.Toast
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.external.ExternalTrackpadPolicy
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.external.ExternalNavigationAction
import io.github.lengsukq.opaldesk.external.ExternalNavigationController
import io.github.lengsukq.opaldesk.ui.OpalAmbientBackdrop
import io.github.lengsukq.opaldesk.ui.OpalSpotlightController
import io.github.lengsukq.opaldesk.ui.ProvideOpalModalPortal
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher
import io.github.lengsukq.opaldesk.ui.rememberOpalSpotlightController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.l10n.packString

/**
 * Shared macOS-Styled + Samsung-DeX-Layout Multi-Window Compositor Workspace.
 *
 * Runs seamlessly inside [io.github.lengsukq.opaldesk.DesktopActivity] (on-device tablet/phone),
 * [io.github.lengsukq.opaldesk.ExternalDesktopActivity] (extended external display), and
 * [io.github.lengsukq.opaldesk.external.ExternalMonitorPresentation] (full-bleed native external monitor).
 */
@Composable
internal fun OpalCompositorWorkspace(
    renderGrant: DesktopRenderGrant?,
    isExternalMonitor: Boolean,
    targetBaseDensity: Float? = null,
    externalMonitorSummary: String = "",
    suppressFullscreenExitOverlay: Boolean = false,
    virtualCursorPx: Offset? = null,
    imeActive: Boolean = false,
    onToggleSoftKeyboard: (() -> Unit)? = null,
    onLocalOverlayNeedsFocusChanged: (Boolean) -> Unit = {},
    onPickCustomWallpaper: () -> Unit = {},
    onOpenConsole: () -> Unit,
    onOpenConsoleSection: ((tabIndex: Int, sectionKey: String) -> Unit)? = null,
    onExitDesktop: () -> Unit,
    externalNavigationController: ExternalNavigationController? = null,
    launchRequest: WorkspaceLaunchRequest? = null,
) {
    val ctx = LocalContext.current
    val hostView = LocalView.current
    val scope = rememberCoroutineScope {
        io.github.lengsukq.opaldesk.DesktopSessionCoordinator.commandContext(renderGrant)
    }

    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val pendingPairing by BridgeClient.pendingPairingFlow.collectAsState()
    val extSession by ExternalTrackpadBridge.sessionFlow.collectAsState()
    val phoneTrackpadVisible by ExternalTrackpadBridge.phoneTrackpadVisibleFlow.collectAsState()
    val wallpaperPreset by AppPrefs.wallpaperPresetFlow.collectAsState()
    val slotAppearance = io.github.lengsukq.opaldesk.prefs.currentWorkspaceSlotAppearance()
    val autoBlackoutOnCast by AppPrefs.autoBlackoutOnCastFlow.collectAsState()
    val spotlightTogglePulse by WorkstationKeyDispatcher.spotlightTogglePulseFlow.collectAsState()

    val ui = remember { WorkspaceUiState(WorkstationKeyDispatcher.spotlightTogglePulseFlow.value) }
    val currentMode = ui.workMode.takeIf { ui.workspaceModeResolved }
    LaunchedEffect(renderGrant, currentMode) {
        if (renderGrant != null && currentMode != null) {
            io.github.lengsukq.opaldesk.DesktopSessionCoordinator.reportWorkspaceMode(
                renderGrant, io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode.valueOf(currentMode.name),
            )
        }
    }
    DisposableEffect(ui, ui.workMode) {
        if (ui.workMode != WorkspaceMode.DESKTOP) WorkspaceStageInputRouter.attach(ui)
        onDispose { WorkspaceStageInputRouter.detach(ui) }
    }
    DisposableEffect(ui, renderGrant) {
        io.github.lengsukq.opaldesk.automation.McpWorkspaceRegistry.attach(ui, ctx, renderGrant)
        onDispose {
            io.github.lengsukq.opaldesk.automation.McpWorkspaceRegistry.detach(ui)
            ui.exposeMotion.clear()
            ui.stage.clearGhosts()
        }
    }
    LaunchedEffect(renderGrant, extSession.displayId, hostView, status.connected) {
        val attempt = ++ui.memory.ackAttempt
        ui.memory.readyGrant = null
        // A composed workspace is not permission to restore. Wait for the daemon's acknowledgement.
        if (renderGrant != null && status.connected) {
            androidx.compose.runtime.withFrameNanos { }
            val displayId = hostView.display?.takeIf { it.isValid }?.displayId ?: -1
            io.github.lengsukq.opaldesk.DesktopSessionCoordinator.reportRendererReady(renderGrant, displayId) {
                if (attempt == ui.memory.ackAttempt) {
                    ui.memory.readyGrant = renderGrant
                    io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.desktopReady(ctx, renderGrant.owner) {
                        io.github.lengsukq.opaldesk.DesktopSessionCoordinator.isCurrent(renderGrant)
                    }
                }
            }
        }
    }
    LaunchedEffect(status.connected) {
        if (!status.connected) {
            ui.closeExposeOverview()
            ui.exposeMotion.clear()
            ui.stage.clearGhosts()
        }
    }
    val spotlightController = rememberOpalSpotlightController()
    val trayInfo = rememberWorkspaceSystemTrayInfo(ctx)
    val desktopTheme by remember(ctx) { io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs.observe(ctx) }.collectAsState()
    val inheritedDensity = LocalDensity.current
    // UI density controls chrome only; never feed it back as an application's density.
    val appBaseDpi = ((targetBaseDensity ?: inheritedDensity.density) * 160f).roundToInt().coerceIn(120, 560)
    // External hosts already supply their existing external UI density. Local scaling is independent.
    val workspaceDensity = if (isExternalMonitor || desktopTheme.localUiScale == 1f) inheritedDensity else
        Density(io.github.lengsukq.opaldesk.prefs.DesktopScalePolicy.density(inheritedDensity.density, desktopTheme.localUiScale, external = false), inheritedDensity.fontScale)

    LaunchedEffect(Unit) {
        io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.hydrate(ctx)
        BridgeClient.bindAppContext(ctx)
    }

    LaunchedEffect(scene.windows) {
        val ids = scene.windows.map { it.windowId }.toSet()
        io.github.lengsukq.opaldesk.protocol.OpalWindowPinStore.prune(ids)
        LiveWindowPreviewRegistry.prunePreviews(ids)
    }

    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
        ui.memory.onInput()
        false
    }.pointerInput(ui) {
        // Observe before child gestures consume DOWN, never intercept the native input path.
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.pressed && !it.previousPressed }) ui.memory.onInput()
            }
        }
    }) {
    val safeDensity = Density(
        io.github.lengsukq.opaldesk.prefs.DesktopScalePolicy.fitViewport(
            workspaceDensity.density, constraints.maxWidth, constraints.maxHeight),
        workspaceDensity.fontScale,
    )
    val catalogRevision by AppCatalogRepository.revision.collectAsState()
    CompositionLocalProvider(
        LocalDensity provides safeDensity,
        LocalDesktopRenderGrant provides renderGrant,
        io.github.lengsukq.opaldesk.bar.LocalSlotBarIconStyle provides slotAppearance.barIcons,
        LocalAppCatalogRevision provides catalogRevision,
    ) {
    ProvideOpalModalPortal(modifier = Modifier.fillMaxSize()) { modalPortal ->
        // Handler belongs to this particular host, not the global shortcut dispatcher.
        val navigationHandler by rememberUpdatedState<(ExternalNavigationAction) -> Unit>({ action ->
            if (BridgeClient.statusFlow.value.connected && !ui.stage.busy) {
                val current = BridgeClient.sceneFlow.value
                when (action) {
                    ExternalNavigationAction.BACK -> {
                        if (modalPortal.dismissTop() || ui.dismissAnyOpenOverlay()) Unit
                        else if (imeActive) onToggleSoftKeyboard?.invoke()
                        else current.focusedWindow?.takeIf { it.isLive && !it.isMinimized }?.let {
                            BridgeClient.sendWindowActionAsync(it.windowId, BridgeProtocol.WinAction.SEND_BACK)
                        }
                    }
                    ExternalNavigationAction.EXIT_FULLSCREEN -> {
                        if (!modalPortal.hasOpenModal && !ui.hasAnyOpenOverlay() && !ui.isWidgetEditMode && !imeActive) {
                            current.visibleWindows.firstOrNull { it.isFullscreen && it.isLive && !it.isMinimized }?.let {
                                ui.dismissAllPopovers()
                                BridgeClient.sendWindowActionAsync(it.windowId, BridgeProtocol.WinAction.TOGGLE_FULLSCREEN)
                            }
                        }
                    }
                    ExternalNavigationAction.HOME -> {
                        if (!modalPortal.hasOpenModal && !ui.isWidgetEditMode) {
                            if (ui.stageRequested || ui.multitaskRequested) ui.openExposeOverview()
                            else {
                                if (ui.showDexSettings) ui.minimizeDexSettings(ui.dexSettingsInitialCategory)
                                ui.dismissAllPopovers()
                                minimizeAllVisibleWindows(current)
                            }
                        }
                    }
                    ExternalNavigationAction.OVERVIEW -> {
                        if (!modalPortal.hasOpenModal && !ui.isWidgetEditMode) ui.openExposeOverview()
                    }
                    ExternalNavigationAction.PREVIOUS,
                    ExternalNavigationAction.NEXT -> {
                        if (!modalPortal.hasOpenModal && !ui.hasAnyOpenOverlay() && !ui.isWidgetEditMode) {
                            val candidates = WorkspaceWindowActions.scopedWindows(current, ui)
                                .filterNot { it.isMinimized }.sortedBy { it.windowId }
                            val delta = if (action == ExternalNavigationAction.NEXT) 1 else -1
                            val index = candidates.indexOfFirst { it.focused }
                            if (candidates.size > 1) {
                                val next = if (index < 0) 0 else (index + delta + candidates.size) % candidates.size
                                WorkspaceWindowActions.focus(ui, candidates[next])
                            }
                        }
                    }
                }
            }
        })
        DisposableEffect(externalNavigationController, ui) {
            val handler: (ExternalNavigationAction) -> Unit = { navigationHandler(it) }
            externalNavigationController?.actionHandler = handler
            onDispose {
                if (externalNavigationController?.actionHandler === handler) externalNavigationController.actionHandler = null
            }
        }
        val fullscreenGestureTarget by rememberUpdatedState<() -> Int?>({
            if (!BridgeClient.statusFlow.value.connected || ui.stage.busy || modalPortal.hasOpenModal ||
                ui.hasAnyOpenOverlay() || ui.isWidgetEditMode || imeActive) null
            else BridgeClient.sceneFlow.value.visibleWindows.firstOrNull { it.isFullscreen && it.isLive && !it.isMinimized }?.windowId
        })
        DisposableEffect(externalNavigationController, ui) {
            val target: () -> Int? = { fullscreenGestureTarget() }
            externalNavigationController?.fullscreenTarget = target
            onDispose {
                if (externalNavigationController?.fullscreenTarget === target) externalNavigationController.fullscreenTarget = null
            }
        }
        if (!isExternalMonitor) {
            io.github.lengsukq.opaldesk.ui.StartupUpdatePrompt(
                canShow = pendingPairing == null && !ui.hasAnyOpenOverlay(),
            )
        }
        val localOverlayNeedsFocus = ui.localOverlayNeedsFocus(hasPendingPairing = pendingPairing != null) || modalPortal.hasOpenModal
        val directInputAllowed = status.connected && !status.restartRequired && extSession.isRemoteCastDisplay &&
            suppressFullscreenExitOverlay && !ui.stage.busy && ui.stage.menuGroupId == null && ui.stage.splitAssist == null &&
            !localOverlayNeedsFocus && !ui.hasAnyOpenOverlay() && ui.snapPreviewRect == null && !imeActive && !phoneTrackpadVisible
        LaunchedEffect(localOverlayNeedsFocus) {
            onLocalOverlayNeedsFocusChanged(localOverlayNeedsFocus)
        }

        LaunchedEffect(spotlightTogglePulse) {
            if (spotlightTogglePulse != ui.lastSpotlightTogglePulse) {
                ui.lastSpotlightTogglePulse = spotlightTogglePulse
                val next = !ui.showSpotlight
                ui.dismissAllPopovers()
                if (next) {
                    spotlightController.resetSelection()
                    ui.showSpotlight = true
                }
            }
        }

        // The host normally forwards physical arrows to the focused virtual display
        // before Compose. Claim only divider shortcuts while its own tools are open.
        val splitKeys = ui.multitask.splitKeyHandler.takeIf { ui.multitask.splitToolsOpen }
        val movingApp = ui.multitask.interacting
        DisposableEffect(ui.showSpotlight, spotlightController, splitKeys, movingApp) {
            if (ui.showSpotlight || splitKeys != null || movingApp) {
                val keyHandler: (android.view.KeyEvent) -> Boolean = { ev ->
                    when {
                        ui.showSpotlight -> spotlightController.handleKeyEvent(ev)
                        ev.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE -> {
                            if (ev.action == android.view.KeyEvent.ACTION_DOWN && ev.repeatCount == 0)
                                ui.dismissAnyOpenOverlay()
                            true
                        }
                        else -> splitKeys?.invoke(ev) == true
                    }
                }
                WorkstationKeyDispatcher.setActiveSpotlightKeyHandler(keyHandler)
                onDispose {
                    WorkstationKeyDispatcher.clearActiveSpotlightKeyHandler(keyHandler)
                }
            } else {
                onDispose {}
            }
        }

        DisposableEffect(ui, modalPortal) {
            val dismissHandler: () -> Boolean = {
                modalPortal.dismissTop() || ui.dismissAnyOpenOverlay()
            }
            WorkstationKeyDispatcher.setActiveOverlayBackHandlers(
                isOverlayOpen = { modalPortal.hasOpenModal || ui.hasAnyOpenOverlay() },
                dismissOverlay = dismissHandler,
            )
            onDispose {
                WorkstationKeyDispatcher.clearActiveOverlayBackHandlers(dismissHandler)
            }
        }

        LaunchedEffect(status.connected) {
            if (status.connected) {
                BridgeClient.fetchInputBindingsAsync()
            }
        }
        LaunchedEffect(status.connected, catalogRevision) {
            // Install/update may emit several package broadcasts; only refresh the latest revision.
            delay(150)
            val apps = AppCatalogRepository.loadLaunchableApps(ctx, forceReload = status.connected)
            if (AppCatalogRepository.revision.value == catalogRevision) {
                ui.allApps = apps
                AppCatalogRepository.prewarmIcons(ctx, apps)
            }
        }

        // Keep hostScreenOff status indicator synced if the user wakes Display 0 via power button
        // (relaxed 5s interval halves idle Binder wakeups).
        LaunchedEffect(status.connected, status.hostScreenOff) {
            if (status.connected && status.hostScreenOff) {
                while (true) {
                    delay(5_000L)
                    withContext(Dispatchers.IO) {
                        BridgeClient.refreshStatus()
                    }
                }
            }
        }

        // Optional thermal-saving auto-blackout: turns off the phone's OLED panel 3s after entering
        // external monitor or remote cast DeX mode, firing once per session so manual wake-ups stay on.
        WorkspaceAutoBlackoutEffect(
            ctx = ctx,
            isExternalMonitor = isExternalMonitor,
            autoBlackoutOnCast = autoBlackoutOnCast,
            daemonConnected = status.connected,
            hostScreenOff = status.hostScreenOff,
            phoneTrackpadVisible = phoneTrackpadVisible,
            isPresentationMode = extSession.isPresentation,
        )

        val hasFullscreenWindow = scene.visibleWindows.any { it.isFullscreen }
        val wallpaperRemote by BridgeClient.remoteStatusFlow.collectAsState()
        val videoWallpaper by io.github.lengsukq.opaldesk.wallpaper.VideoWallpaperStore.observe(ctx).collectAsState()
        LaunchedEffect(videoWallpaper?.id, wallpaperRemote.connected, scene.memoryPressure, hasFullscreenWindow) {
            if (videoWallpaper != null) {
                io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.i("VideoWallpaper",
                    "workspace_policy ext=$isExternalMonitor cast=${wallpaperRemote.connected} memory=${scene.memoryPressure} fullscreen=$hasFullscreenWindow")
            }
        }
        io.github.lengsukq.opaldesk.ui.DaemonUpgradePrompt(
            canShow = !hasFullscreenWindow && !ui.hasAnyOpenOverlay() && pendingPairing == null,
            onReactivate = {
                val intent = io.github.lengsukq.opaldesk.MainActivity.createLaunchIntent(ctx, fromDesktop = true, openActivation = true)
                runCatching {
                    ctx.startActivity(intent, android.app.ActivityOptions.makeBasic().setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY).toBundle())
                }.onFailure { onOpenConsole() }
            },
        )
        OpalAmbientBackdrop(
            modifier = Modifier.fillMaxSize(),
            wallpaperPreset = wallpaperPreset,
            slotWallpaper = slotAppearance.wallpaper,
            slotOnlineWallpaperId = slotAppearance.onlineWallpaperId,
            suspendBackdrop = hasFullscreenWindow,
            playVideoWallpaper = !wallpaperRemote.connected && scene.memoryPressure < 2 && !hasFullscreenWindow,
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                WorkspaceCanvasContent(
                    ui = ui,
                    launchRequest = launchRequest,
                    appBaseDpi = appBaseDpi,
                    directInputAllowed = directInputAllowed,
                    trayInfo = trayInfo,
                    spotlightController = spotlightController,
                    isExternalMonitor = isExternalMonitor,
                    externalMonitorSummary = externalMonitorSummary,
                    suppressFullscreenExitOverlay = suppressFullscreenExitOverlay,
                    virtualCursorPx = virtualCursorPx,
                    imeActive = imeActive,
                    onToggleSoftKeyboard = onToggleSoftKeyboard,
                    onPickCustomWallpaper = onPickCustomWallpaper,
                    onOpenConsole = onOpenConsole,
                    onOpenConsoleSection = onOpenConsoleSection,
                    onExitDesktop = onExitDesktop,
                )
            }
        }
    }
    }
    }
}

@Composable
private fun BoxWithConstraintsScope.WorkspaceCanvasContent(
    ui: WorkspaceUiState,
    launchRequest: WorkspaceLaunchRequest?,
    appBaseDpi: Int,
    directInputAllowed: Boolean,
    trayInfo: SystemTrayInfo,
    spotlightController: OpalSpotlightController,
    isExternalMonitor: Boolean,
    externalMonitorSummary: String,
    suppressFullscreenExitOverlay: Boolean,
    virtualCursorPx: Offset?,
    imeActive: Boolean,
    onToggleSoftKeyboard: (() -> Unit)?,
    onPickCustomWallpaper: () -> Unit,
    onOpenConsole: () -> Unit,
    onOpenConsoleSection: ((tabIndex: Int, sectionKey: String) -> Unit)?,
    onExitDesktop: () -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberDesktopCommandScope()

    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val extDisplay by io.github.lengsukq.opaldesk.BridgeService.externalDisplayFlow.collectAsState()
    val extSession by ExternalTrackpadBridge.sessionFlow.collectAsState()
    val normalDockVisible by AppPrefs.dockVisibleFlow.collectAsState()
    val normalTopBarVisible by AppPrefs.topBarVisibleFlow.collectAsState()
    val stagePrefs by remember(ctx) { io.github.lengsukq.opaldesk.prefs.StageModePrefs.observe(ctx) }.collectAsState(initial = io.github.lengsukq.opaldesk.prefs.StageModePrefs.current(ctx))
    val dockVisible = !ui.multitaskRequested && stagePrefs.dockVisible(ui.stageRequested, normalDockVisible)
    val topBarVisible = !ui.multitaskRequested && stagePrefs.topVisible(ui.stageRequested, normalTopBarVisible)
    val dockScale by AppPrefs.dockScaleFlow.collectAsState()
    val storedDockCustom by remember(ctx) { DockCustomizationStore.observe(ctx) }.collectAsState()
    val dockCustom = storedDockCustom.copy(orbMode = stagePrefs.dockOrbMode(ui.stageRequested, storedDockCustom.orbMode))
    val profileState by io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.stateFlow.collectAsState()

    val canControlPhoneTrackpad = ExternalTrackpadPolicy.canControlPhoneTrackpad(
        isExternalMonitor = isExternalMonitor,
        remote = remote,
        session = extSession,
    )
    io.github.lengsukq.opaldesk.external.WiredDisplayRotationEffect(isExternalMonitor, extSession, status.connected)

    val canvasW = constraints.maxWidth
    val canvasH = constraints.maxHeight
    val isCompactWidth = maxWidth < 600.dp
    val densityVal = density.density
    val dpiInt = (densityVal * 160f).roundToInt().coerceIn(120, 560)
    val effectiveDockPos = DockCustomizationStore.resolveEffectivePosition(
        position = dockCustom.position,
        orbMode = dockCustom.orbMode,
        topBarVisible = topBarVisible,
    )
    val dockEdgeInsets = DockAppearancePolicy.computeEdgeInsetsDp(
        visible = dockVisible,
        scale = dockScale,
        isCompactWidth = isCompactWidth,
        sizePreset = dockCustom.sizePreset,
        floatingStyle = dockCustom.floatingStyle,
        autoHide = stagePrefs.dockAutoHide(ui.stageRequested, dockCustom.autoHide),
        orbMode = dockCustom.orbMode,
        position = effectiveDockPos,
    )
    val effectiveDockInsetDp = dockEdgeInsets.bottom
    val effectiveTopBarDp = TopMenuBarPolicy.resolveEffectiveTopBarDp(topBarVisible)
    val effectiveTopWorkInsetDp = effectiveTopBarDp + dockEdgeInsets.top
    val rail = remember(canvasW, canvasH, densityVal, isCompactWidth, stagePrefs, dockEdgeInsets, effectiveTopWorkInsetDp) {
        StageRailPlan.resolve(canvasW, canvasH, densityVal, isCompactWidth, stagePrefs,
            dockEdgeInsets.left, dockEdgeInsets.right, effectiveTopWorkInsetDp, dockEdgeInsets.bottom)
    }
    SideEffect {
        ui.windowDockInsets = dockEdgeInsets
        ui.windowTopInsetDp = effectiveTopWorkInsetDp
        WorkspaceTilingInsets.update(ui, canvasW, canvasH, dockEdgeInsets, effectiveTopWorkInsetDp)
    }
    DisposableEffect(ui) {
        onDispose { WorkspaceTilingInsets.clear(ui) }
    }
    val usableHeightDp = (maxHeight - (effectiveTopWorkInsetDp + effectiveDockInsetDp + 24f).dp)
        .coerceAtLeast(180.dp)
    val shortcutRowsPerCol = (usableHeightDp.value / 88f).toInt().coerceIn(3, 8)
    val activeSlot = profileState.activeSavedSlot
    val activeSlotLabel = "${activeSlot.id + 1} · ${activeSlot.name}"
    val fullscreenWin = scene.visibleWindows.firstOrNull { it.isFullscreen }
    val activeDisplayMetrics = remember(isExternalMonitor, remote.connected, remote.fpsX100, extSession.refreshRateHz, extDisplay, status.targetFps, canvasW, canvasH) {
        val hostDisp = runCatching { ctx.display }.getOrNull()
        val actualHz = when {
            remote.connected && remote.fpsX100 > 0 -> (remote.fpsX100 / 100f).roundToInt().coerceAtLeast(24)
            isExternalMonitor && extSession.refreshRateHz > 0 -> extSession.refreshRateHz
            else -> (hostDisp?.mode?.refreshRate ?: hostDisp?.refreshRate ?: 60f).roundToInt().coerceAtLeast(24)
        }
        val maxHz = when {
            remote.connected -> 120
            isExternalMonitor && extDisplay != null && extDisplay!!.supportedModes.isNotEmpty() ->
                extDisplay!!.supportedModes.maxOf { it.refreshRateHz }.coerceAtLeast(actualHz)
            hostDisp?.supportedModes?.isNotEmpty() == true ->
                hostDisp.supportedModes.maxOf { it.refreshRate.roundToInt() }.coerceAtLeast(actualHz)
            else -> actualHz
        }
        actualHz to maxHz
    }
    val displaySummary = when {
        remote.connected -> "${remote.channelLabel} · ${remote.peerName.ifBlank { ctx.packString(R.string.common_peer_device) }} · ${remote.width}×${remote.height} @ ${remote.fpsX100 / 100}Hz"
        externalMonitorSummary.isNotBlank() -> externalMonitorSummary
        else -> ctx.packString(R.string.workspace_canvas_label, canvasW, canvasH, activeDisplayMetrics.first)
    }

    val currentTarget = remember(
        isExternalMonitor,
        remote.connected,
        remote.peerName,
        externalMonitorSummary,
        extDisplay?.name,
        extDisplay?.width,
        extDisplay?.height,
        extDisplay?.nativeWidth,
        extDisplay?.nativeHeight,
        canvasW,
        canvasH,
    ) {
        val extName = if (isExternalMonitor && !remote.connected) {
            extDisplay?.name?.takeIf { it.isNotBlank() }
                ?: externalMonitorSummary.substringBefore("·").trim()
        } else {
            ""
        }
        io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = isExternalMonitor,
            remoteConnected = remote.connected,
            remotePeerName = remote.peerName,
            externalDisplayName = extName,
            externalWidth = if (isExternalMonitor && !remote.connected) (extDisplay?.width ?: canvasW) else 0,
            externalHeight = if (isExternalMonitor && !remote.connected) (extDisplay?.height ?: canvasH) else 0,
            externalNativeWidth = if (isExternalMonitor && !remote.connected) (extDisplay?.nativeWidth ?: 0) else 0,
            externalNativeHeight = if (isExternalMonitor && !remote.connected) (extDisplay?.nativeHeight ?: 0) else 0,
        )
    }

    // Automatically select & sync the matching profile slot for the active display / cast receiver
    var matchedLaunchTarget by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var syncingSlot by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    LaunchedEffect(status.connected, currentTarget.key, profileState.autoMatchTargetSlot) {
        matchedLaunchTarget = null
        syncingSlot = null
        if (status.connected && profileState.autoMatchTargetSlot) {
            val prevNative1To1 = io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.workingConfig.externalNative1To1
            val (matched, changed) = io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.autoSelectSlotForTarget(ctx, currentTarget)
            if (changed) {
                BridgeClient.applySlotResolutionForCurrentOutput(
                    slot = matched,
                    ext = extDisplay,
                    remote = remote,
                    previousNative1To1Active = prevNative1To1,
                    restoreNativeIfUnset = false,
                    reason = "workspace_auto_match",
                )
                // A superseded sync is deliberately dropped by BridgeClient (no callback).
                // Never wait on that stale revision or let its ACK admit a new target.
                val pending = matched.id to io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.stateFlow.value.loadRevision
                syncingSlot = pending
                BridgeClient.syncProfileToDaemonAsync(matched) {
                    if (syncingSlot === pending) {
                        syncingSlot = null
                        val current = io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.stateFlow.value
                        if (pending == (current.activeSlotId to current.loadRevision))
                            Toast.makeText(ctx, ctx.packString(R.string.workspace_auto_slot_toast, matched.id + 1, matched.name), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        matchedLaunchTarget = if (status.connected) currentTarget.key to profileState.autoMatchTargetSlot else null
    }

    val launchTargetReady = matchedLaunchTarget == (currentTarget.key to profileState.autoMatchTargetSlot) &&
        syncingSlot != (profileState.activeSlotId to profileState.loadRevision)
    WorkspaceMemoryCoordinator(ui, profileState, scene, ctx, launchRequest,
        target = currentTarget.key.takeIf { launchTargetReady && status.connected },
        local = !isExternalMonitor && !remote.connected && !remote.moonlightActive,
        canvasW = canvasW, canvasH = canvasH, density = density.density)
    WorkspaceQuickBinding(ui, canControlPhoneTrackpad && launchTargetReady && status.connected && !status.restartRequired,
        remote.desktopDisplayId.takeIf { remote.hasActiveDesktopCast } ?: extSession.displayId, remote.hasActiveDesktopCast, density.density)

    // Sync physical canvas dimensions, effective DPI & dynamic top/bottom insets with daemon compositor
    val geometryGrant = LocalDesktopRenderGrant.current
    val allowMinimal = supportsMinimalWindowChrome(ui.workMode, rail.workArea != null)
    val requestedHeaderPx = windowChromeRequestPx(profileState.workingConfig.windowChromeStyle, allowMinimal, density)
    val windowChrome = workspaceWindowChrome(allowMinimal, requestedHeaderPx > 0, scene, geometryGrant?.generation)
    // Don't change live buffer geometry underneath a strict saved-layout replay.
    val headerConfig = requestedHeaderPx.takeIf {
        ui.workspaceModeResolved && (!ui.memory.busy || scene.windows.isEmpty())
    } ?: -1
    LaunchedEffect(status.connected, geometryGrant, canvasW, canvasH, dpiInt, appBaseDpi,
        dockEdgeInsets, effectiveTopWorkInsetDp, headerConfig) {
        if (status.connected && geometryGrant != null && canvasW >= 360 && canvasH >= 360) {
            BridgeClient.updateCompositorConfigAsync(
                canvasW = canvasW,
                canvasH = canvasH,
                canvasDpi = dpiInt,
                appBaseDpi = appBaseDpi,
                nativeLocalAppDensity = !isExternalMonitor,
                geometryGrant = geometryGrant,
                dockInsetDp = effectiveDockInsetDp.roundToInt(),
                topBarInsetDp = effectiveTopWorkInsetDp.roundToInt(),
                leftDockInsetDp = dockEdgeInsets.left.roundToInt(),
                rightDockInsetDp = dockEdgeInsets.right.roundToInt(),
                compactHeaderPx = headerConfig,
            )
        }
    }
    // WorkspaceMemoryCoordinator owns the only launch ticket for all three modes.
    CompositionLocalProvider(LocalWorkspaceWindowChrome provides windowChrome) {
    DockShortcutDragHost(
        ui = ui,
        density = densityVal,
        enabled = dockVisible && fullscreenWin == null,
        desktopEnabled = fullscreenWin == null && ui.workMode == WorkspaceMode.DESKTOP,
        canvasW = canvasW,
        canvasH = canvasH,
        dockPosition = effectiveDockPos,
        topBarDp = effectiveTopBarDp,
        windows = scene.windows,
    ) {
    WorkspaceWindowLayer(
        ui = ui,
        rail = rail,
        directInputAllowed = directInputAllowed,
        trayInfo = trayInfo,
        spotlightController = spotlightController,
        canvasW = canvasW,
        canvasH = canvasH,
        isCompactWidth = isCompactWidth,
        effectiveDockInsetDp = effectiveDockInsetDp,
        topBarVisible = topBarVisible,
        effectiveTopBarDp = effectiveTopBarDp,
        effectiveTopWorkInsetDp = effectiveTopWorkInsetDp,
        activeSlotLabel = activeSlotLabel,
        shortcutRowsPerCol = shortcutRowsPerCol,
        fullscreenWin = fullscreenWin,
        isExternalMonitor = isExternalMonitor,
        suppressFullscreenExitOverlay = suppressFullscreenExitOverlay,
        canControlPhoneTrackpad = canControlPhoneTrackpad,
        imeActive = imeActive,
        onToggleSoftKeyboard = onToggleSoftKeyboard,
        onOpenConsole = onOpenConsole,
    )

    }

    WorkspaceContextMenusHost(
        ui = ui,
        spotlightController = spotlightController,
        canvasW = canvasW,
        canvasH = canvasH,
        densityVal = densityVal,
        effectiveDockInsetDp = effectiveDockInsetDp,
        effectiveTopBarDp = effectiveTopBarDp,
        canControlPhoneTrackpad = canControlPhoneTrackpad,
        onPickCustomWallpaper = onPickCustomWallpaper,
        onOpenConsole = onOpenConsole,
    )

    WorkspaceOverlayHost(
        ui = ui,
        trayInfo = trayInfo,
        canvasW = canvasW,
        canvasH = canvasH,
        maxHeight = maxHeight,
        isCompactWidth = isCompactWidth,
        densityVal = densityVal,
        effectiveDockInsetDp = effectiveDockInsetDp,
        topBarVisible = topBarVisible,
        effectiveTopBarDp = effectiveTopBarDp,
        effectiveTopWorkInsetDp = effectiveTopWorkInsetDp,
        displaySummary = displaySummary,
        actualRefreshHz = activeDisplayMetrics.first,
        maxSupportedRefreshHz = activeDisplayMetrics.second,
        currentTargetKey = currentTarget.key,
        isExternalMonitor = isExternalMonitor,
        hasFullscreenWindow = fullscreenWin != null,
        canControlPhoneTrackpad = canControlPhoneTrackpad,
        virtualCursorPx = virtualCursorPx,
        onPickCustomWallpaper = onPickCustomWallpaper,
        onOpenConsole = onOpenConsole,
        onOpenConsoleSection = onOpenConsoleSection,
        onExitDesktop = onExitDesktop,
    )

    if (ui.showSpotlight) {
        WorkspaceSpotlightHost(
            ui = ui,
            spotlightController = spotlightController,
            canvasW = canvasW,
            canvasH = canvasH,
            densityVal = densityVal,
            effectiveDockInsetDp = effectiveDockInsetDp,
            effectiveTopBarDp = effectiveTopBarDp,
            effectiveTopWorkInsetDp = effectiveTopWorkInsetDp,
            isExternalMonitor = isExternalMonitor,
            canControlPhoneTrackpad = canControlPhoneTrackpad,
            onPickCustomWallpaper = onPickCustomWallpaper,
            onOpenConsole = onOpenConsole,
            onOpenConsoleSection = onOpenConsoleSection,
        )
    }
    }
}
