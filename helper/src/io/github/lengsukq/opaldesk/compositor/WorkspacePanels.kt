package io.github.lengsukq.opaldesk.compositor

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.isCurrentDpiSlot
import io.github.lengsukq.opaldesk.ui.PairingConsentModal
import kotlinx.coroutines.launch
import io.github.lengsukq.opaldesk.l10n.packString

@Composable
internal fun BoxScope.WorkspaceNotificationsHost(
    ui: WorkspaceUiState,
    maxHeight: Dp,
    canvasW: Int,
    densityVal: Float,
    isCompactWidth: Boolean,
    dockVisible: Boolean,
    dockCustom: io.github.lengsukq.opaldesk.prefs.DockCustomizationConfig,
    effectiveDockPos: io.github.lengsukq.opaldesk.prefs.DockPosition,
    dockEdgeInsets: DockEdgeInsetsDp,
    topBarVisible: Boolean,
    effectiveTopBarDp: Float,
    hasFullscreenWindow: Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberDesktopCommandScope()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val liveNotificationBanner by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.bannerFlow.collectAsState()
    val doNotDisturb by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.doNotDisturbFlow.collectAsState()

    val ncBottomPadDp = if (dockVisible && dockEdgeInsets.bottom > 0f) dockEdgeInsets.bottom + 10f else 16f
    val ncTopPadDp = effectiveTopBarDp + (if (dockVisible && dockEdgeInsets.top > 0f) dockEdgeInsets.top + 10f else 12f)
    val ncStartPadDp = if (dockVisible && dockEdgeInsets.left > 0f) dockEdgeInsets.left + 10f else 12f
    val ncEndPadDp = if (dockVisible && dockEdgeInsets.right > 0f) dockEdgeInsets.right + 10f else 12f
    val canvasWidthDp = if (densityVal > 0f) canvasW / densityVal else 0f
    val ncHorizontalShiftDp = when {
        isCompactWidth || !dockVisible || dockEdgeInsets.bottom <= 0f -> 0f
        canvasWidthDp >= 900f -> 140f
        else -> 76f
    }
    val ncFromTopBar = ui.notificationCenterAnchor == PopoverAnchorSource.TOP_BAR
    val ncOpenFromTop = ncFromTopBar || (dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.TOP)
    val ncAnchorModifier = when {
        ncFromTopBar -> Modifier
            .align(Alignment.TopEnd)
            .padding(top = (if (topBarVisible) effectiveTopBarDp + 6f else 12f).dp, start = 12.dp, end = 10.dp, bottom = 12.dp)
            .zIndex(10_028f)
        ncOpenFromTop -> Modifier
            .align(Alignment.TopCenter)
            .padding(top = ncTopPadDp.dp, start = 12.dp, end = 12.dp)
            .zIndex(10_028f)
        dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.LEFT -> Modifier
            .align(Alignment.CenterStart)
            .padding(start = ncStartPadDp.dp, end = 12.dp, top = (effectiveTopBarDp + 8f).dp, bottom = 16.dp)
            .zIndex(10_028f)
        dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.RIGHT -> Modifier
            .align(Alignment.CenterEnd)
            .padding(start = 12.dp, end = ncEndPadDp.dp, top = (effectiveTopBarDp + 8f).dp, bottom = 16.dp)
            .zIndex(10_028f)
        else -> Modifier
            .align(Alignment.BottomCenter)
            .then(if (ncHorizontalShiftDp != 0f) Modifier.offset(x = ncHorizontalShiftDp.dp) else Modifier)
            .padding(start = 12.dp, end = 12.dp, top = (effectiveTopBarDp + 8f).dp, bottom = ncBottomPadDp.dp)
            .zIndex(10_028f)
    }
    val ncVerticalReserveDp = if (ncOpenFromTop) ncTopPadDp + 24f else effectiveTopBarDp + ncBottomPadDp + 20f
    val ncMaxH = (maxHeight - ncVerticalReserveDp.dp).coerceAtLeast(240.dp)

    val ncMotion = AnchoredPanelMotion(
        if (ncOpenFromTop) DockPosition.TOP else if (dockVisible && !dockCustom.orbMode) effectiveDockPos else DockPosition.BOTTOM,
        ncFromTopBar,
    )
    AnimatedVisibility(
        visible = ui.showNotificationCenter && !hasFullscreenWindow,
        enter = ncMotion.enter(),
        exit = ncMotion.exit(),
        modifier = ncAnchorModifier,
    ) {
        val notifications by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.notificationsFlow.collectAsState()
        val notifAccessGranted by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.accessGrantedFlow.collectAsState()
        val notificationConnection by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.connectionStateFlow.collectAsState()
        DesktopNotificationCenterPopover(
            notifications = notifications,
            accessGranted = notifAccessGranted,
            connectionState = notificationConnection,
            onRetryConnection = {
                io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.retryConnection(ctx)
            },
            doNotDisturb = doNotDisturb,
            maxHeight = ncMaxH,
            onOpenApp = { pkg -> openNotificationAppAction(ctx, scope, ui, scene, pkg) },
            onDismissNotification = { key ->
                io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.cancelNotification(key)
            },
            onClearAll = {
                io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.clearAllNotifications()
            },
            onToggleDoNotDisturb = {
                io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.toggleDoNotDisturb()
            },
            onRequestAccess = {
                ui.showNotificationCenter = false
                io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.openNotificationAccessSettings(ctx)
            },
        )
    }

    val activeBanner = liveNotificationBanner
    if (activeBanner != null && !doNotDisturb && !ui.showNotificationCenter && !hasFullscreenWindow) {
        DesktopNotificationBanner(
            item = activeBanner,
            onOpenApp = { pkg -> openNotificationAppAction(ctx, scope, ui, scene, pkg) },
            onDismiss = { io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.dismissBanner(activeBanner.key) },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = (effectiveTopBarDp + 10f).dp, end = 12.dp)
                .zIndex(10_032f),
        )
    }
}

@Composable
internal fun BoxScope.WorkspaceUtilityModalsHost(
    ui: WorkspaceUiState,
    maxHeight: Dp,
    effectiveDockInsetDp: Float,
    effectiveTopBarDp: Float,
    currentTargetKey: String,
    onOpenConsole: () -> Unit,
    onExitDesktop: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberDesktopCommandScope()
    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val extDisplay by io.github.lengsukq.opaldesk.BridgeService.externalDisplayFlow.collectAsState()
    val pendingPairing by BridgeClient.pendingPairingFlow.collectAsState()

    // In-DeX Live DPI Settings Floating Panel (global + per-app DPI with real-time preview)
    if (ui.showDpiPopover) {
        val dpiMaxH = (maxHeight - (effectiveTopBarDp + 24f).dp).coerceAtLeast(240.dp)
        io.github.lengsukq.opaldesk.ui.DexDpiSettingsPopover(
            openWindows = scene.windows,
            allApps = ui.allApps,
            maxHeight = dpiMaxH,
            onDismiss = { ui.showDpiPopover = false },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = (effectiveTopBarDp + 8f).dp, start = 12.dp, end = 12.dp)
                .zIndex(10_022f),
        )
    }

    // In-DeX Custom Resolution & Refresh Rate Modal
    if (ui.showResolutionModal) {
        val resMaxH = (maxHeight - (effectiveTopBarDp + effectiveDockInsetDp + 28f).dp)
            .coerceAtLeast(300.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10_027f)
                .background(OpalPalette.ScrimColor.copy(alpha = 0.28f))
                .pointerInput(Unit) { detectTapGestures { ui.showResolutionModal = false } }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            io.github.lengsukq.opaldesk.ui.DexCustomResolutionWindow(
                extDisplay = extDisplay,
                remote = remote,
                maxHeight = resMaxH,
                onDismiss = { ui.showResolutionModal = false },
            )
        }
    }

    // In-DeX IME Display Routing & Locked Keyboard Popover
    if (ui.showImePopover) {
        val imeMaxH = (maxHeight - (effectiveTopBarDp + 24f).dp).coerceAtLeast(240.dp)
        io.github.lengsukq.opaldesk.ui.DexImeSettingsPopover(
            maxHeight = imeMaxH,
            onOpenSystemImeSettings = {
                ui.showImePopover = false
                ui.dismissAllPopovers()
                launchSystemSettingsInDex(ctx, scope, ui, status.connected, android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)
            },
            onDismiss = { ui.showImePopover = false },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = (effectiveTopBarDp + 8f).dp, start = 12.dp, end = 12.dp)
                .zIndex(10_023f),
        )
    }

    // In-DeX Keyboard Shortcuts Cheatsheet & Toggle Popover
    if (ui.showShortcutsPopover) {
        val shortcutsMaxH = (maxHeight - (effectiveTopBarDp + 24f).dp).coerceAtLeast(240.dp)
        io.github.lengsukq.opaldesk.ui.DexKeyboardShortcutsPopover(
            maxHeight = shortcutsMaxH,
            onDismiss = { ui.showShortcutsPopover = false },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = (effectiveTopBarDp + 8f).dp, start = 12.dp, end = 12.dp)
                .zIndex(10_023f),
        )
    }

    // Built-in Liquid Glass Feature Guide Window (hot-updateable, zero VirtualDisplay quota)
    if (ui.showFeatureGuide) {
        val guideMaxH = (maxHeight - (effectiveTopBarDp + effectiveDockInsetDp + 28f).dp)
            .coerceAtLeast(300.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10_028f)
                .background(OpalPalette.ScrimColor.copy(alpha = 0.28f))
                .pointerInput(Unit) { detectTapGestures { ui.showFeatureGuide = false } }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            io.github.lengsukq.opaldesk.ui.DexFeatureGuideWindow(
                maxHeight = guideMaxH,
                onAction = { action, url ->
                    handleFeatureGuideAction(ctx, ui, action, url, onOpenConsole)
                },
                onDismiss = { ui.showFeatureGuide = false },
            )
        }
    }

    // Retain the editor data through its exit transition; only animate the small card,
    // never the desktop or the live TextureView surfaces underneath it.
    val dpiTarget = ui.editingAppDpiTarget
    var retainedDpiTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    SideEffect { if (dpiTarget != null) retainedDpiTarget = dpiTarget }
    AnimatedVisibility(
        visible = dpiTarget != null,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
        modifier = Modifier.zIndex(10_055f),
    ) {
        (dpiTarget ?: retainedDpiTarget)?.let { (pkg, appLabel) ->
            val profileState = ProfileConfigStore.stateFlow.collectAsState().value
            val working = profileState.workingConfig
            key(profileState.activeSlotId, profileState.loadRevision, pkg) {
                io.github.lengsukq.opaldesk.ui.PerAppDpiEditorModal(
                    pkg = pkg,
                    appLabel = appLabel,
                    currentCustomDpi = working.appCustomDpis[pkg] ?: 0,
                    liveDpi = (scene.focusedWindow?.takeIf { it.pkg == pkg && it.isLive }
                        ?: scene.windows.firstOrNull { it.pkg == pkg && it.isLive })?.contentDpi,
                    baseDpi = scene.canvasDpi,
                    globalScalePercent = if (working.globalCustomDpi > 0)
                        ProfileConfigStore.appScalePercent(working.globalCustomDpi, scene.canvasDpi)
                        else working.windowDpiScalePct,
                    onChange = { nextDpi ->
                        if (ui.editingAppDpiTarget == dpiTarget && dpiTarget != null && profileState.isCurrentDpiSlot() &&
                            nextDpi != (ProfileConfigStore.stateFlow.value.workingConfig.appCustomDpis[pkg] ?: 0)
                        ) {
                            BridgeClient.setAppCustomDpiAsync(ctx, pkg, nextDpi)
                        }
                    },
                    onDismiss = {
                        if (ui.editingAppDpiTarget == dpiTarget) ui.editingAppDpiTarget = null
                    },
                    isOpen = dpiTarget != null,
                    panelModifier = Modifier.animateEnterExit(
                        enter = fadeIn(DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current)) + scaleIn(DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current), initialScale = 0.98f),
                        exit = fadeOut(DesktopMotionStyle.PANEL_EXIT.spec(LocalDesktopChromeAppearance.current)) + scaleOut(DesktopMotionStyle.PANEL_EXIT.spec(LocalDesktopChromeAppearance.current), targetScale = 0.98f),
                    ),
                )
            }
        }
    }

    // Exit DeX modal: lets user pick which of the 5 slots to save current config & layout into
    if (ui.showExitSlotModal) {
        val exitOwner = remember { ui.memory.binding }
        val renderer = LocalDesktopRenderGrant.current
        val origin = remember {
            val profile = ProfileConfigStore.stateFlow.value
            WorkspaceExitOrigin(renderer, profile.activeSlotId, profile.loadRevision, currentTargetKey, ui.memory.mode)
        }
        val endsCast = remote.hasActiveDesktopCast && exitOwner?.grant?.remoteDisplayId == remote.desktopDisplayId
        io.github.lengsukq.opaldesk.ui.ExitSaveSlotModal(
            title = stringResource(R.string.workspace_exit_dex_title),
            subtitle = stringResource(if (endsCast) R.string.workspace_exit_cast_dex_sub else R.string.workspace_exit_dex_sub),
            confirmLabel = stringResource(R.string.exit_app_save_and_exit),
            openWindowCount = scene.windows.size + ui.stage.groups?.groups.orEmpty().sumOf { it.deferred.size },
            busy = ui.savingOnExit || ui.stage.busy || ui.memory.busy,
            onDismiss = { if (!ui.savingOnExit) ui.showExitSlotModal = false },
            onExitWithoutSaving = {
                if (!ui.savingOnExit) {
                    ui.savingOnExit = true
                    scope.launch {
                        if (exitOwner != null && WorkspaceMemoryExit.skip(ctx, exitOwner)) {
                            ui.showExitSlotModal = false
                            onExitDesktop()
                        } else {
                            ui.savingOnExit = false
                            Toast.makeText(ctx, R.string.wm_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onSaveToSlotAndExit = { slotId, saveLayout ->
                if (!ui.savingOnExit) {
                    ui.savingOnExit = true
                    scope.launch {
                        val saved = WorkspaceMemoryExit.saveFromDesktop(ctx, slotId, saveLayout, ui.memory, origin)
                        ui.savingOnExit = false
                        if (saved == null) {
                            Toast.makeText(ctx, R.string.wm_failed, Toast.LENGTH_SHORT).show()
                        } else {
                            ui.showExitSlotModal = false
                            Toast.makeText(ctx, ctx.packString(R.string.slot_saved_toast, slotId + 1, saved.name), Toast.LENGTH_SHORT).show()
                            onExitDesktop()
                        }
                    }
                }
            },
            modifier = Modifier.zIndex(10_058f),
        )
    }

    // Host-side interactive wireless pairing consent prompt (also active in Desktop mode)
    pendingPairing?.let { req ->
        PairingConsentModal(
            request = req,
            modifier = Modifier.zIndex(10_060f),
        )
    }
}


/** Menu-bar and Dock popovers travel toward their actual anchor, including vertical Docks. */
internal class AnchoredPanelMotion(private val edge: DockPosition, private val topBar: Boolean) {
    private val origin = when (edge) {
        DockPosition.TOP -> TransformOrigin(if (topBar) .9f else .5f, 0f)
        DockPosition.BOTTOM -> TransformOrigin(.5f, 1f)
        DockPosition.LEFT -> TransformOrigin(0f, .5f)
        DockPosition.RIGHT -> TransformOrigin(1f, .5f)
    }
    private fun offset(width: Int, height: Int, divisor: Int): IntOffset = when (edge) {
        DockPosition.TOP -> IntOffset(0, -height / divisor)
        DockPosition.BOTTOM -> IntOffset(0, height / divisor)
        DockPosition.LEFT -> IntOffset(-width / divisor, 0)
        DockPosition.RIGHT -> IntOffset(width / divisor, 0)
    }
    @Composable fun enter(): EnterTransition =
        fadeIn(DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current)) +
            slideIn(DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current)) { offset(it.width, it.height, 18) } +
            scaleIn(DesktopMotionStyle.PANEL_ENTER.spec(LocalDesktopChromeAppearance.current), initialScale = .98f, transformOrigin = origin)

    @Composable fun exit(): ExitTransition =
        fadeOut(DesktopMotionStyle.PANEL_EXIT.spec(LocalDesktopChromeAppearance.current)) +
            slideOut(DesktopMotionStyle.PANEL_EXIT.spec(LocalDesktopChromeAppearance.current)) { offset(it.width, it.height, 24) } +
            scaleOut(DesktopMotionStyle.PANEL_EXIT.spec(LocalDesktopChromeAppearance.current), targetScale = .98f, transformOrigin = origin)
}
