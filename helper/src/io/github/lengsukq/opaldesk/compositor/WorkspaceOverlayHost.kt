package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.StageRailPosition

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import io.github.lengsukq.opaldesk.ui.LocalSpotlightDrag
import io.github.lengsukq.opaldesk.ui.SpotlightDragController
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.settings.DexSettingsOverlay
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalFaqModal
import io.github.lengsukq.opaldesk.widgets.DesktopWidgetStore
import io.github.lengsukq.opaldesk.widgets.DesktopWidgetStoreModal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// Retain the live composition only until its exit ends. A rapid re-open reverses
// from the current opacity; the shared launcher keeps its single original entrance.
@Composable
internal fun KeepPanelForExit(visible: Boolean, content: @Composable (() -> Float) -> Unit) {
    var retained by remember { mutableStateOf(false) }
    if (!visible && !retained) return
    val motion = remember { WorkspacePanelExitMotion() }
    SideEffect { if (visible) retained = true }
    val appearance = LocalDesktopChromeAppearance.current
    LaunchedEffect(visible, appearance.speed == 0) {
        motion.settle(visible, appearance)
        if (!visible) retained = false
    }
    content { motion.opacity }
}

internal class WorkspacePanelExitMotion {
    private val alpha = Animatable(1f)
    val opacity: Float get() = alpha.value

    suspend fun settle(visible: Boolean, appearance: DesktopChromeAppearance = DesktopChromeAppearance()) {
        val target = if (visible) 1f else 0f
        if (alpha.value == target) return
        if (appearance.speed == 0) alpha.snapTo(target)
        else {
            val style = if (visible) DesktopMotionStyle.RELEASE else DesktopMotionStyle.PANEL_EXIT
            alpha.animateTo(target, style.spec(appearance))
        }
    }
}

// Record only this panel's display list (never a bitmap or the desktop). On
// retirement don't place, hit-test or focus its children; replay the last layer.
@Composable
internal fun PanelExitLayer(
    visible: Boolean,
    opacity: () -> Float,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val focusManager = LocalFocusManager.current
    var ownsFocus by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (!visible && ownsFocus) focusManager.clearFocus(force = true)
    }
    Layout(
        content = { Box { content() } },
        modifier = modifier
            .then(if (visible) Modifier else Modifier.clearAndSetSemantics {})
            .onFocusChanged { ownsFocus = it.hasFocus }
            .focusGroup()
            .drawWithContent {
                if (visible) layer.record { this@drawWithContent.drawContent() }
                layer.alpha = opacity()
                drawLayer(layer)
            },
    ) { children, constraints ->
        if (visible) {
            val panel = children.single().measure(constraints)
            layout(panel.width, panel.height) { panel.place(0, 0) }
        } else {
            layout(constraints.constrainWidth(layer.size.width), constraints.constrainHeight(layer.size.height)) {}
        }
    }
}

@Composable
internal fun BoxScope.WorkspaceOverlayHost(
    ui: WorkspaceUiState,
    trayInfo: SystemTrayInfo,
    canvasW: Int,
    canvasH: Int,
    maxHeight: Dp,
    isCompactWidth: Boolean,
    densityVal: Float,
    effectiveDockInsetDp: Float,
    topBarVisible: Boolean = false,
    effectiveTopBarDp: Float = CompositorGeometry.TOP_BAR_DP,
    effectiveTopWorkInsetDp: Float = CompositorGeometry.TOP_BAR_DP,
    displaySummary: String,
    actualRefreshHz: Int,
    maxSupportedRefreshHz: Int,
    currentTargetKey: String,
    isExternalMonitor: Boolean,
    hasFullscreenWindow: Boolean,
    canControlPhoneTrackpad: Boolean,
    virtualCursorPx: Offset?,
    onPickCustomWallpaper: () -> Unit,
    onOpenConsole: () -> Unit,
    onOpenConsoleSection: ((tabIndex: Int, sectionKey: String) -> Unit)? = null,
    onExitDesktop: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberDesktopCommandScope()
    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val desktopPkgs by AppPrefs.desktopShortcutsFlow.collectAsState()
    val dockPinnedPkgs by AppPrefs.dockPinnedFlow.collectAsState()
    val normalDockVisible by AppPrefs.dockVisibleFlow.collectAsState()
    val stagePrefs by remember(ctx) { io.github.lengsukq.opaldesk.prefs.StageModePrefs.observe(ctx) }.collectAsState(initial = io.github.lengsukq.opaldesk.prefs.StageModePrefs.current(ctx))
    val dockVisible = !ui.multitaskRequested && stagePrefs.dockVisible(ui.stageRequested, normalDockVisible)
    val dockScale by AppPrefs.dockScaleFlow.collectAsState()
    val storedDockCustom by remember(ctx) { io.github.lengsukq.opaldesk.prefs.DockCustomizationStore.observe(ctx) }.collectAsState()
    val dockCustom = storedDockCustom.copy(orbMode = stagePrefs.dockOrbMode(ui.stageRequested, storedDockCustom.orbMode))
    val effectiveDockPos = io.github.lengsukq.opaldesk.prefs.DockCustomizationStore.resolveEffectivePosition(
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

    // Transparent outside-click dismiss scrim above live app windows & desktop widgets
    // (below Dock at 10_010f / Top Bar at 10_012f and popovers at 10_020f+) so tapping/clicking
    // anywhere outside floating popovers closes them cleanly for both touch and mouse.
    val showPopoverOutsideScrim = DockAppearancePolicy.shouldShowPopoverOutsideDismissScrim(
        showAppDrawer = ui.showAppDrawer,
        showControlCenter = ui.showControlCenter,
        showNotificationCenter = ui.showNotificationCenter,
        hasFullscreenWindow = hasFullscreenWindow,
        showDpiPopover = ui.showDpiPopover,
        showImePopover = ui.showImePopover,
        showShortcutsPopover = ui.showShortcutsPopover,
        showWorkstationMenu = ui.showWorkstationMenu,
        showTilingPopover = ui.showTilingPopover,
        hasContextMenu = ui.contextMenuTarget != null ||
            ui.guideIconMenuPos != null ||
            ui.wallpaperMenuPos != null,
    )
    if (showPopoverOutsideScrim) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10_009f)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        // A catalog cancellation must not discard the split transaction.
                        if (ui.showAppDrawer && ui.stageRequested) ui.showAppDrawer = false
                        else ui.dismissAllPopovers()
                    }
                },
        )
    }

    // Top Menu Bar Popovers: Workstation Brand Menu + Window Tiling Presets
    WorkspaceTopBarPopoversHost(
        ui = ui,
        scene = scene,
        hasFullscreenWindow = hasFullscreenWindow,
        effectiveTopBarDp = effectiveTopBarDp,
        effectiveDockInsetDp = effectiveDockInsetDp,
        effectiveTopWorkInsetDp = effectiveTopWorkInsetDp,
        canvasW = canvasW,
        canvasH = canvasH,
        densityVal = densityVal,
        onOpenConsole = onOpenConsole,
        dockPosition = effectiveDockPos,
        dockInsets = dockEdgeInsets,
        dockPopoverReserveDp = DockAppearancePolicy.computeMetrics(
            DockAppearancePolicy.effectiveScale(dockScale, dockCustom.sizePreset),
            isCompactWidth,
        ).estimatedTotalHeightDp + 8f,
    )

    val catalogDrag = remember { SpotlightDragController() }
    if (ui.showFileShelf && !hasFullscreenWindow) {
        val groupIds = if (ui.stageRequested) ui.stage.groups?.active?.windows?.toSet().orEmpty() else null
        io.github.lengsukq.opaldesk.fileshelf.FileShelfOverlay(
            windows = scene.visibleWindows.filter { groupIds == null || it.windowId in groupIds },
            onDismiss = { ui.showFileShelf = false },
            panelModifier = Modifier.padding(
                start = (dockEdgeInsets.left + 10f).dp,
                end = (dockEdgeInsets.right + 10f).dp,
                bottom = (dockEdgeInsets.bottom + 10f).dp,
                top = (effectiveTopBarDp + dockEdgeInsets.top + 10f).dp,
            ),
        )
    }
    val stageDragEnabled = ui.showAppDrawer && StageOverlayPolicy.from(ui, status.connected, hasFullscreenWindow).catalogDrag
    var catalogOrigin by remember { mutableStateOf(Offset.Zero) }
    val multitaskLauncher = rememberMultitaskLauncher(ui)
    val multitaskDrag = if (ui.showAppDrawer && ui.multitaskRequested &&
        ui.multitask.currentLayout != null && !hasFullscreenWindow && status.connected)
        rememberMultitaskDragController(ui, multitaskLauncher) { catalogOrigin } else null
    Box(Modifier.fillMaxSize().onGloballyPositioned { catalogOrigin = it.positionInRoot() })
    fun targetAt(point: Offset): StageCatalogTarget? {
        if (!ui.showAppDrawer) return null
        val group = ui.stage.groups ?: return null
        if (!StageOverlayPolicy.from(ui, BridgeClient.statusFlow.value.connected, hasFullscreenWindow).catalogDrag) return null
        fun rootRect(frame: io.github.lengsukq.opaldesk.protocol.WindowRect) =
            androidx.compose.ui.geometry.Rect(frame.left + catalogOrigin.x, frame.top + catalogOrigin.y,
                frame.right + catalogOrigin.x, frame.bottom + catalogOrigin.y)
        val area = ui.stage.workArea?.let(::rootRect)
        val assist = ui.stage.pickerSplitAssist ?: ui.stage.splitAssist
        val frames = BridgeClient.sceneFlow.value.visibleWindows.filter { it.windowId in group.active.windows && !it.isFullscreen }.associate { it.windowId to it.frame }
        val vacancies = assist?.takeIf { snapshot -> ui.stage.workArea?.let { StageVacancyPolicy.matches(snapshot, group.activeId, it, frames) } == true }
            ?.vacancies.orEmpty().map { it to rootRect(it) }
        return StageCatalogDropPolicy.resolve(point, area, ui.stage.dropTargets.toMap(), group, vacancies)
    }
    SideEffect {
        catalogDrag.onDrop = { item ->
            val target = targetAt(item.position)
            if (target != null && (item.position - item.start).getDistance() >= 12f * densityVal &&
                ui.allApps.any { it.appKey == item.appKey }) {
                val assist = ui.stage.pickerSplitAssist ?: ui.stage.splitAssist
                ui.showAppDrawer = false
                if (target.vacancy != null && assist != null) ui.stage.splitAssist = assist
                if (target.vacancy == null || !WorkspaceWindowActions.selectSplitCompanion(ui, item.appKey, scene, target.vacancy)) {
                    ui.stage.catalogDrop = StageCatalogDrop(item.appKey, target.groupId, target.vacancy)
                }
            }
        }
    }
    LaunchedEffect(stageDragEnabled) {
        if (!stageDragEnabled) catalogDrag.cancel()
    }
    val catalogActive by remember(catalogDrag) { derivedStateOf { catalogDrag.item != null } }
    LaunchedEffect(catalogActive) {
        ui.stage.catalogDragging = catalogActive
        if (catalogActive) ui.stage.menuGroupId = null
        else ui.stage.hoverId = null
    }
    DisposableEffect(catalogDrag) {
        onDispose { catalogDrag.cancel(); catalogDrag.onDrop = {}; ui.stage.catalogDragging = false; ui.stage.hoverId = null }
    }
    StageCatalogDragFeedback(catalogDrag, catalogOrigin, ui, ::targetAt)

    // Floating Rounded Glass App Launcher Popover above Dock or below Top Menu Bar
    KeepPanelForExit(ui.showAppDrawer) { exitOpacity ->
        val rail = ui.stage.railPlan?.takeIf { StageOverlayPolicy.from(ui, status.connected, hasFullscreenWindow).visible }
        fun inset(edge: StageRailPosition) = rail?.drawerInset(edge) ?: 0f
        val drawerBottomPadDp = (if (dockVisible && dockEdgeInsets.bottom > 0f) dockEdgeInsets.bottom + 8f else 16f) +
            inset(StageRailPosition.BOTTOM)
        val drawerTopPadDp = effectiveTopBarDp + (if (dockVisible && dockEdgeInsets.top > 0f) dockEdgeInsets.top + 8f else 10f) +
            inset(StageRailPosition.TOP)
        val drawerStartPadDp = (if (dockVisible && dockEdgeInsets.left > 0f) dockEdgeInsets.left + 10f else 12f) +
            inset(StageRailPosition.LEFT)
        val drawerEndPadDp = (if (dockVisible && dockEdgeInsets.right > 0f) dockEdgeInsets.right + 10f else 12f) +
            inset(StageRailPosition.RIGHT)
        val drawerAlignment = when {
            topBarVisible && (!dockVisible || dockCustom.orbMode) -> Alignment.TopStart
            !dockVisible || dockCustom.orbMode -> Alignment.BottomCenter
            effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.TOP -> Alignment.TopCenter
            effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.LEFT -> Alignment.CenterStart
            effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.RIGHT -> Alignment.CenterEnd
            else -> Alignment.BottomCenter
        }
        val drawerMaxH = (maxHeight - (drawerTopPadDp + drawerBottomPadDp + 16f).dp)
            .coerceIn(1.dp, 480.dp)
        PanelExitLayer(
            visible = ui.showAppDrawer,
            opacity = exitOpacity,
            modifier = Modifier.align(drawerAlignment).zIndex(10_020f)
                .padding(start = drawerStartPadDp.dp, end = drawerEndPadDp.dp, top = drawerTopPadDp.dp, bottom = drawerBottomPadDp.dp),
        ) {
            CompositionLocalProvider(LocalSpotlightDrag provides (multitaskDrag ?: catalogDrag.takeIf { stageDragEnabled })) {
                DexAppDrawerPopover(
                    apps = ui.allApps,
                    desktopPkgs = if (ui.stageRequested || ui.multitaskRequested) emptyList() else desktopPkgs,
                    dockPinnedPkgs = dockPinnedPkgs,
                    maxHeight = drawerMaxH,
                    stageAddMode = ui.stageRequested && ui.stage.addAppPicker,
                    stageNewGroupMode = ui.stageRequested && ui.stage.newGroupPicker,
                    stageDragEnabled = stageDragEnabled,
                    multitaskMode = multitaskDrag != null,
                    onLaunch = { entry ->
                        if (!ui.showAppDrawer) return@DexAppDrawerPopover
                        val stageGroup = ui.stage.pickerTargetGroupId()?.takeIf { ui.stageRequested }
                        val assist = ui.stage.pickerSplitAssist ?: ui.stage.splitAssist
                        if (ui.stageRequested) {
                            if (stageGroup == null || !StageOverlayPolicy.from(ui, status.connected, hasFullscreenWindow).catalogDrag) return@DexAppDrawerPopover
                            ui.showAppDrawer = false
                            if (stageGroup != StageTaskGroups.NEW_GROUP_TARGET && assist != null && assist.groupId == stageGroup) {
                                ui.stage.splitAssist = assist
                                if (WorkspaceWindowActions.selectSplitCompanion(ui, entry.appKey, scene)) return@DexAppDrawerPopover
                            }
                            ui.stage.catalogDrop = StageCatalogDrop(entry.appKey, stageGroup)
                        } else if (ui.multitaskRequested) {
                            multitaskLauncher.place(entry, null)
                        } else {
                            ui.showAppDrawer = false
                            AppPrefs.recordAppLaunch(ctx, entry.appKey)
                            scope.launch(Dispatchers.IO) {
                                BridgeClient.openWindow(entry.pkg, entry.activityClass, userId = entry.userId)
                            }
                        }
                    },
                    onContextApp = { entry, rootPos ->
                        if (!ui.showAppDrawer) return@DexAppDrawerPopover
                        val running = scene.windows.firstOrNull { it.pkg == entry.pkg && it.userId == entry.userId }
                        ui.contextMenuTarget = Triple(entry.appKey, running, rootPos)
                    },
                    modifier = Modifier.graphicsLayer { alpha = if (catalogDrag.item != null || (multitaskDrag != null && ui.multitask.drag != null)) 0f else 1f },
                )
            }
        }
    }

    // Notification Center & Heads-Up Banner (anchors to Top Bar or active Dock edge)
    WorkspaceNotificationsHost(
        ui = ui,
        maxHeight = maxHeight,
        canvasW = canvasW,
        densityVal = densityVal,
        isCompactWidth = isCompactWidth,
        dockVisible = dockVisible,
        dockCustom = dockCustom,
        effectiveDockPos = effectiveDockPos,
        dockEdgeInsets = dockEdgeInsets,
        topBarVisible = topBarVisible,
        effectiveTopBarDp = effectiveTopBarDp,
        hasFullscreenWindow = hasFullscreenWindow,
    )

    // Unified 4-Tab Liquid Glass Control Center Popover (anchors cleanly to Top Bar, Fullscreen Bar, or Dock)
    val ccBottomPadDp = if (dockVisible && dockEdgeInsets.bottom > 0f) dockEdgeInsets.bottom + 10f else 16f
    val ccTopPadDp = effectiveTopBarDp + (if (dockVisible && dockEdgeInsets.top > 0f) dockEdgeInsets.top + 10f else 12f)
    val ccStartPadDp = if (dockVisible && dockEdgeInsets.left > 0f) dockEdgeInsets.left + 10f else 12f
    val ccEndPadDp = if (dockVisible && dockEdgeInsets.right > 0f) dockEdgeInsets.right + 10f else 12f
    val canvasWidthDp = if (densityVal > 0f) canvasW / densityVal else 0f
    val ccHorizontalShiftDp = when {
        isCompactWidth || !dockVisible || dockEdgeInsets.bottom <= 0f -> 0f
        canvasWidthDp >= 900f -> -124f
        else -> -72f
    }
    val ccFromTopBar = !hasFullscreenWindow && ui.controlCenterAnchor == PopoverAnchorSource.TOP_BAR
    val ccOpenFromTop = hasFullscreenWindow ||
        ccFromTopBar ||
        (dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.TOP)
    val ccAnchorModifier = when {
        hasFullscreenWindow -> Modifier
            .align(Alignment.TopCenter)
            .padding(top = 48.dp, start = 12.dp, end = 12.dp)
            .zIndex(10_020f)
        ccFromTopBar -> Modifier
            .align(Alignment.TopEnd)
            .padding(
                top = (if (topBarVisible) effectiveTopBarDp + 6f else 12f).dp,
                start = 12.dp,
                end = 10.dp,
                bottom = 12.dp,
            )
            .zIndex(10_020f)
        dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.TOP -> Modifier
            .align(Alignment.TopCenter)
            .padding(top = ccTopPadDp.dp, start = 12.dp, end = 12.dp)
            .zIndex(10_020f)
        dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.LEFT -> Modifier
            .align(Alignment.CenterStart)
            .padding(start = ccStartPadDp.dp, end = 12.dp, top = (effectiveTopBarDp + 8f).dp, bottom = 16.dp)
            .zIndex(10_020f)
        dockVisible && !dockCustom.orbMode && effectiveDockPos == io.github.lengsukq.opaldesk.prefs.DockPosition.RIGHT -> Modifier
            .align(Alignment.CenterEnd)
            .padding(start = 12.dp, end = ccEndPadDp.dp, top = (effectiveTopBarDp + 8f).dp, bottom = 16.dp)
            .zIndex(10_020f)
        else -> Modifier
            .align(Alignment.BottomCenter)
            .then(if (ccHorizontalShiftDp != 0f) Modifier.offset(x = ccHorizontalShiftDp.dp) else Modifier)
            .padding(start = 12.dp, end = 12.dp, top = (effectiveTopBarDp + 8f).dp, bottom = ccBottomPadDp.dp)
            .zIndex(10_020f)
    }
    val ccVerticalReserveDp = when {
        hasFullscreenWindow -> 56f
        ccFromTopBar -> (if (topBarVisible) effectiveTopBarDp else 12f) + ccBottomPadDp + 16f
        else -> effectiveTopBarDp + ccBottomPadDp + 18f
    }
    val ccMotion = AnchoredPanelMotion(
        if (ccOpenFromTop) DockPosition.TOP else if (dockVisible && !dockCustom.orbMode) effectiveDockPos else DockPosition.BOTTOM,
        ccFromTopBar,
    )
    AnimatedVisibility(
        visible = ui.showControlCenter,
        enter = ccMotion.enter(),
        exit = ccMotion.exit(),
        modifier = ccAnchorModifier,
    ) {
        WorkspaceControlCenterHost(
            ui = ui,
            trayInfo = trayInfo,
            canvasW = canvasW,
            canvasH = canvasH,
            maxHeight = maxHeight,
            densityVal = densityVal,
            effectiveDockInsetDp = effectiveDockInsetDp,
            effectiveTopWorkInsetDp = effectiveTopWorkInsetDp,
            verticalReserveDp = ccVerticalReserveDp,
            displaySummary = displaySummary,
            actualRefreshHz = actualRefreshHz,
            maxSupportedRefreshHz = maxSupportedRefreshHz,
            isExternalMonitor = isExternalMonitor,
            canControlPhoneTrackpad = canControlPhoneTrackpad,
            onPickCustomWallpaper = onPickCustomWallpaper,
            onOpenConsole = onOpenConsole,
        )
    }

    // In-DeX Utility Popovers, Feature Guide, Per-App DPI Editor, Exit Save Slot & Pairing Modal
    WorkspaceUtilityModalsHost(
        ui = ui,
        maxHeight = maxHeight,
        effectiveDockInsetDp = effectiveDockInsetDp,
        effectiveTopBarDp = effectiveTopBarDp,
        currentTargetKey = currentTargetKey,
        onOpenConsole = onOpenConsole,
        onExitDesktop = onExitDesktop,
    )

    // Desktop Liquid Glass Widget / Plugin Store Modal
    if (ui.showWidgetStore && !ui.stageRequested) {
        val widgetInstances by DesktopWidgetStore.instancesFlow.collectAsState()
        val storeMaxH = (maxHeight - (effectiveTopBarDp + effectiveDockInsetDp + 28f).dp)
            .coerceAtLeast(320.dp)
        DesktopWidgetStoreModal(
            instances = widgetInstances,
            maxHeight = storeMaxH,
            onAddWidget = { type -> DesktopWidgetStore.addWidget(ctx, type) },
            onRemoveWidget = { id -> DesktopWidgetStore.removeWidget(ctx, id) },
            onResetDefaults = { DesktopWidgetStore.resetToDefaults(ctx) },
            onEnterEditMode = {
                ui.showWidgetStore = false
                ui.isWidgetEditMode = true
            },
            onDismiss = { ui.showWidgetStore = false },
            modifier = Modifier.zIndex(10_029f),
            onOpenExtensionCenter = {
                ui.showWidgetStore = false
                ui.openDexSettings(io.github.lengsukq.opaldesk.settings.DexSettingsCategory.PLUGINS)
            },
        )
    }

    // Dedicated Full-Featured DeX Settings App Overlay
    if (ui.showDexSettings) {
        val settingsFocusManager = LocalFocusManager.current
        DisposableEffect(ui, settingsFocusManager) {
            onDispose { ui.onDexSettingsGroupFocus(settingsFocusManager, false) }
        }
        val presentSettings = !hasFullscreenWindow || ui.canPresentSettings(scene.visibleWindows.firstOrNull { it.isFullscreen }?.windowId)
        Box(modifier = Modifier.fillMaxSize()
            .then(if (presentSettings) Modifier else Modifier.clearAndSetSemantics {})
            .layout { measurable, constraints ->
                val panel = measurable.measure(constraints)
                layout(panel.width, panel.height) { if (presentSettings) panel.place(0, 0) }
            }
            .onFocusChanged { ui.onDexSettingsGroupFocus(settingsFocusManager, it.hasFocus) }
            .focusGroup()
            .padding(
                top = (effectiveTopBarDp + dockEdgeInsets.top + 8f).dp,
                bottom = (dockEdgeInsets.bottom + 8f).dp,
                start = (dockEdgeInsets.left + 8f).dp,
                end = (dockEdgeInsets.right + 8f).dp,
            )
            .zIndex(if (ui.dexSettingsFocused) 10_008f else 0.5f)) {
            DexSettingsOverlay(
                bridge = BridgeClient,
                uiState = ui,
                initialCategory = ui.dexSettingsInitialCategory,
                onPickCustomWallpaper = onPickCustomWallpaper,
                onOpenWidgetStore = {
                    if (!ui.stageRequested) {
                        ui.closeDexSettings()
                        ui.showWidgetStore = true
                    }
                },
                onToggleWidgetEdit = {
                    if (!ui.stageRequested) {
                        ui.closeDexSettings()
                        ui.isWidgetEditMode = !ui.isWidgetEditMode
                    }
                },
                onOpenKeyBindings = {
                    ui.closeDexSettings()
                    ui.showShortcutsPopover = true
                },
                onOpenFaq = {
                    ui.closeDexSettings()
                    ui.showFaqModal = true
                },
                onUploadLogs = {
                    ui.closeDexSettings()
                    openConsoleSectionAction(
                        ctx = ctx,
                        isExternalMonitor = isExternalMonitor,
                        onOpenConsoleSection = onOpenConsoleSection,
                        tabIndex = 3,
                        sectionKey = ConsoleSectionKeys.DIAGNOSTICS_LOGS,
                    )
                },
                onDismiss = { ui.closeDexSettings() },
            )
        }
    }

    if (ui.showFaqModal) {
        Box(modifier = Modifier.fillMaxSize().zIndex(10_035f)) {
            OpalFaqModal(onDismiss = { ui.showFaqModal = false })
        }
    }

    // Keep the presentation clock outside the conditional host: the first open starts at zero.
    ExposeOverviewFrame(
        isOpen = ui.showExposeOverview,
        hasReturning = ui.exposeMotion.hasReturning,
        modifier = Modifier.fillMaxSize().zIndex(10_030f),
    ) { presentation ->
        WorkspaceExposeHost(
            ui = ui,
            canvasW = canvasW,
            canvasH = canvasH,
            densityVal = densityVal,
            effectiveDockInsetDp = effectiveDockInsetDp,
            effectiveTopBarDp = effectiveTopWorkInsetDp,
            isCompactWidth = isCompactWidth,
            onOpenConsole = onOpenConsole,
            presentation = presentation,
        )
    }

    // Offline guard if daemon disconnected
    if (!status.connected) {
        OfflineDaemonPromptCard(
            onOpenConsole = onOpenConsole,
            onExit = onExitDesktop,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 16.dp)
                .zIndex(10_040f),
        )
    }

    // Crisp macOS Arrow Cursor Overlay (for External Monitor Presentation Trackpad / Mouse mode)
    virtualCursorPx?.let { pos ->
        Box(modifier = Modifier.fillMaxSize().zIndex(10_070f)) {
            MacVirtualPointerCursor(positionPx = pos)
        }
    }
}
