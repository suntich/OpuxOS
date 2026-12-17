package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.search.DexCommandCatalog
import io.github.lengsukq.opaldesk.search.DexSpotlightState
import io.github.lengsukq.opaldesk.search.SpotlightCategory
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSpotlightController
import io.github.lengsukq.opaldesk.ui.OpalSpotlightOverlay
import io.github.lengsukq.opaldesk.ui.UnifiedAppItem
import io.github.lengsukq.opaldesk.ui.UnifiedAppLauncherPanel
import kotlinx.coroutines.delay

@Composable
internal fun WorkspaceSpotlightHost(
    ui: WorkspaceUiState,
    spotlightController: OpalSpotlightController,
    canvasW: Int,
    canvasH: Int,
    densityVal: Float,
    effectiveDockInsetDp: Float,
    effectiveTopBarDp: Float,
    effectiveTopWorkInsetDp: Float,
    isExternalMonitor: Boolean,
    canControlPhoneTrackpad: Boolean,
    onPickCustomWallpaper: () -> Unit,
    onOpenConsole: () -> Unit,
    onOpenConsoleSection: ((tabIndex: Int, sectionKey: String) -> Unit)?,
) {
    val ctx = LocalContext.current
    val desktopCaptureWindow = LocalDesktopCaptureWindow.current ?: ControlCenterActions.findActivity(ctx)?.window
    val queueDesktopScreenshot = rememberAfterOverlayExit { ui.showSpotlight || ui.showControlCenter }
    val scope = rememberDesktopCommandScope()

    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val extDisplay by io.github.lengsukq.opaldesk.BridgeService.externalDisplayFlow.collectAsState()
    val phoneTrackpadVisible by ExternalTrackpadBridge.phoneTrackpadVisibleFlow.collectAsState()

    val profileState by io.github.lengsukq.opaldesk.prefs.ProfileConfigStore.stateFlow.collectAsState()
    val imeState by BridgeClient.imeStateFlow.collectAsState()
    val trustedPeers by BridgeClient.trustedPeersFlow.collectAsState()
    val themeMode by AppPrefs.themeModeFlow.collectAsState()
    val externalUiScale by AppPrefs.externalUiScaleFlow.collectAsState()
    val normalDockVisible by AppPrefs.dockVisibleFlow.collectAsState()
    val normalTopBarVisible by AppPrefs.topBarVisibleFlow.collectAsState()
    val stagePrefs by remember(ctx) { io.github.lengsukq.opaldesk.prefs.StageModePrefs.observe(ctx) }.collectAsState(initial = io.github.lengsukq.opaldesk.prefs.StageModePrefs.current(ctx))
    val dockVisible = !ui.multitaskRequested && stagePrefs.dockVisible(ui.stageRequested, normalDockVisible)
    val topBarVisible = stagePrefs.topVisible(ui.stageRequested, normalTopBarVisible)
    val globalShortcutsEnabled by AppPrefs.globalShortcutsEnabledFlow.collectAsState()
    val disabledShortcutIds by AppPrefs.disabledShortcutIdsFlow.collectAsState()
    val dexImeDisplayMode by AppPrefs.dexImeDisplayModeFlow.collectAsState()
    val dexLockedImeId by AppPrefs.dexLockedImeIdFlow.collectAsState()
    val autoBridgeImeOnCast by AppPrefs.autoBridgeImeOnCastFlow.collectAsState()
    val audioRouteMode by AppPrefs.audioRouteModeFlow.collectAsState()
    val usbTetherEnabled by AppPrefs.usbTetherCastEnabledFlow.collectAsState()
    val trackpadSens by AppPrefs.trackpadSensitivityFlow.collectAsState()
    val launchCounts by AppPrefs.appLaunchCountsFlow.collectAsState()
    val desktopPkgs by AppPrefs.desktopShortcutsFlow.collectAsState()
    val dockPinnedPkgs by AppPrefs.dockPinnedFlow.collectAsState()
    val spotlightRecents by AppPrefs.spotlightRecentsFlow.collectAsState()
    val notifications by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.notificationsFlow.collectAsState()
    val notifAccessGranted by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.accessGrantedFlow.collectAsState()

    val isCurrentlyDark = OpalPalette.isDark
    val curExtDisplay = extDisplay
    val consoleSpotlightState = buildWorkspaceConsoleSpotlightState(
        ctx = ctx,
        status = status,
        scene = scene,
        remote = remote,
        extDisplay = curExtDisplay,
        profileState = profileState,
        imeState = imeState,
        themeMode = themeMode,
        externalUiScale = externalUiScale,
        trackpadSens = trackpadSens,
        dexImeDisplayMode = dexImeDisplayMode,
        dexLockedImeId = dexLockedImeId,
        autoBridgeImeOnCast = autoBridgeImeOnCast,
        globalShortcutsEnabled = globalShortcutsEnabled,
        disabledShortcutIds = disabledShortcutIds,
        notifAccessGranted = notifAccessGranted,
        audioRouteMode = audioRouteMode,
        usbTetherEnabled = usbTetherEnabled,
        trustedPeerCount = trustedPeers.size,
    )
    val dexSpotlightState = DexSpotlightState(
        openWindowCount = scene.windows.size,
        hasFocusedWindow = scene.focusedWindow != null,
        isExternalMonitor = isExternalMonitor,
        isDarkTheme = isCurrentlyDark,
        dockVisible = dockVisible,
        topBarVisible = topBarVisible,
        hostScreenOff = status.hostScreenOff,
        canControlPhoneTrackpad = canControlPhoneTrackpad,
        phoneTrackpadVisible = phoneTrackpadVisible,
        resolutionEditable = isExternalMonitor || curExtDisplay != null || remote.connected,
        unreadNotificationCount = notifications.size,
    )
    val aggregatedSpotlightItems = remember(
        scene.windows,
        ui.allApps,
        launchCounts,
        dexSpotlightState,
        consoleSpotlightState,
        profileState.slots,
    ) {
        buildWorkspaceSpotlightItems(
            ctx = ctx,
            scene = scene,
            allApps = ui.allApps,
            launchCounts = launchCounts,
            dexSpotlightState = dexSpotlightState,
            consoleSpotlightState = consoleSpotlightState,
        ) + profileState.slots.flatMap { slot ->
            val snapshot = slot.stageWorkspace
            if (snapshot == null || snapshot.groups.isEmpty()) emptyList() else listOf(
                io.github.lengsukq.opaldesk.search.SpotlightItem(
                    id = "workflow:${slot.id}", category = SpotlightCategory.WORKFLOW,
                    title = slot.name, subtitle = snapshot.groups.joinToString(" · ") { it.name },
                    keywords = snapshot.groups.map { it.name }, payload = slot.id.toString(),
                )
            )
        }
    }
    val appsByKey = remember(ui.allApps) { ui.allApps.associateBy { it.appKey } }
    val unifiedDrawerItems = remember(ui.allApps, desktopPkgs, dockPinnedPkgs, launchCounts) {
        val desktopSet = desktopPkgs.toHashSet()
        val dockSet = dockPinnedPkgs.toHashSet()
        ui.allApps.map { app ->
            UnifiedAppItem(
                pkg = app.pkg,
                activityClass = app.activityClass,
                label = app.label,
                openCount = launchCounts[app.appKey] ?: if (app.userId == 0) (launchCounts[app.pkg] ?: 0) else 0,
                isPinnedDesktop = desktopSet.contains(app.appKey),
                isPinnedDock = dockSet.contains(app.appKey),
                userId = app.userId,
                profileType = app.profileType,
            )
        }
    }
    val drag = remember { io.github.lengsukq.opaldesk.ui.SpotlightDragController() }
    val storedDockConfig by remember(ctx) { DockCustomizationStore.observe(ctx) }.collectAsState()
    val dockConfig = storedDockConfig.copy(orbMode = stagePrefs.dockOrbMode(ui.stageRequested, storedDockConfig.orbMode))
    val effectiveDockPosition = DockCustomizationStore.resolveEffectivePosition(
        position = dockConfig.position,
        orbMode = dockConfig.orbMode,
        topBarVisible = topBarVisible,
    )
    val dockBounds = if (dockVisible) SpotlightDropPolicy.dockBounds(canvasW.toFloat(), canvasH.toFloat(), maxOf(76f, effectiveDockInsetDp) * densityVal, effectiveDockPosition) else null
    val grid = ui.desktopDropGrid.takeUnless { ui.stageRequested }
    val isZh = ctx.resources.configuration.locales[0].language == "zh"
    var settling by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<io.github.lengsukq.opaldesk.ui.SpotlightDragItem?>(null) }
    drag.onDrop = { item ->
        if ((item.position - item.start).getDistance() >= 12f * densityVal) {
            when (SpotlightDropPolicy.target(item.position, grid?.bounds, dockBounds)) {
                SpotlightDropTarget.DOCK -> {
                    val pinned = AppPrefs.getDockPinnedPackages(ctx)
                    if (item.appKey in pinned || AppPrefs.toggleDockPin(ctx, item.appKey) == AppPrefs.DockPinResult.ADDED) settling = item
                }
                SpotlightDropTarget.DESKTOP -> if (grid != null) {
                    val (c,r) = grid.cellAt(item.position)
                    io.github.lengsukq.opaldesk.widgets.DesktopPlacementStore.place(ctx,grid.slot,grid.cols,io.github.lengsukq.opaldesk.widgets.DesktopGridShortcutItem.appPlacementKey(item.appKey),c,r)
                    if (item.appKey !in AppPrefs.getDesktopShortcuts(ctx)) AppPrefs.toggleDesktopShortcut(ctx,item.appKey)
                    settling = item
                }
                SpotlightDropTarget.TRASH, SpotlightDropTarget.NONE -> Unit
            }
        }
    }
    androidx.compose.runtime.SideEffect { drag.settling = settling != null }
    LaunchedEffect(settling) { if (settling != null) { delay(180L); ui.showSpotlight = false; settling = null } }
    androidx.compose.runtime.CompositionLocalProvider(io.github.lengsukq.opaldesk.ui.LocalSpotlightDrag provides drag) {
    OpalSpotlightOverlay(
        autoShowKeyboard = false,
        items = aggregatedSpotlightItems,
        recentIds = spotlightRecents,
        placeholder = stringResource(R.string.workspace_spotlight_placeholder),
        quickChips = DexCommandCatalog.QUICK_CHIPS,
        controller = spotlightController,
        iconProvider = { item ->
            val appKey = item.payload
            if ((item.category == SpotlightCategory.RUNNING_WINDOW || item.category == SpotlightCategory.APP) &&
                appKey.isNotBlank()
            ) {
                val (p, u) = io.github.lengsukq.opaldesk.protocol.AppProfileKey.parse(appKey)
                val pType = appsByKey[appKey]?.profileType.orEmpty()
                rememberCatalogAppIcon(p, u, pType)
            } else {
                null
            }
        },
        appDrawerContent = { spotlightQuery, drawerModifier ->
            UnifiedAppLauncherPanel(
                items = unifiedDrawerItems,
                searchPlaceholder = stringResource(R.string.taskbar_drawer_search),
                externalQuery = spotlightQuery,
                embedded = true,
                onSelectApp = { item ->
                    val entry = appsByKey[item.appKey]
                        ?: InstalledAppEntry(item.pkg, item.activityClass, item.label, item.userId, item.profileType)
                    ui.showSpotlight = false
                    launchOrFocusSpotlightApp(ctx, scope, ui, BridgeClient.sceneFlow.value, entry)
                },

                modifier = drawerModifier,
            )
        },

        onSelectItem = { chosen ->
            if (ui.contextMenuTarget == null) handleWorkspaceSpotlightSelection(
                ctx = ctx,
                scope = scope,
                ui = ui,
                status = status,
                scene = BridgeClient.sceneFlow.value,
                remote = remote,
                curExtDisplay = curExtDisplay,
                appsByKey = appsByKey,
                chosen = chosen,
                canvasW = canvasW,
                canvasH = canvasH,
                densityVal = densityVal,
                effectiveDockInsetDp = effectiveDockInsetDp,
                effectiveTopWorkInsetDp = effectiveTopWorkInsetDp,
                isExternalMonitor = isExternalMonitor,
                isCurrentlyDark = isCurrentlyDark,
                dockVisible = dockVisible,
                topBarVisible = topBarVisible,
                phoneTrackpadVisible = phoneTrackpadVisible,
                onPickCustomWallpaper = onPickCustomWallpaper,
                onOpenConsole = onOpenConsole,
                onOpenConsoleSection = onOpenConsoleSection,
                desktopCaptureWindow = desktopCaptureWindow,
                queueDesktopScreenshot = queueDesktopScreenshot,
            )
        },
        onDismiss = { ui.dismissSpotlightLayer() },
        extraTopInsetDp = effectiveTopBarDp,
        modifier = Modifier.zIndex(10_048f),
    )
    }
    (settling ?: drag.item)?.let { item ->
        SpotlightDropFeedback(item, dockBounds, grid, SpotlightDropPolicy.target(item.position, grid?.bounds, dockBounds), isZh, settling != null)
    }
}
