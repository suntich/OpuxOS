package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.ui.packText

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.adb.ShizukuBootstrap
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import io.github.lengsukq.opaldesk.cast.RemoteAppPickerModal
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.guide.OpalGuidePolicy
import io.github.lengsukq.opaldesk.notifications.OpalNotificationStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.search.ConsoleSearchCatalog
import io.github.lengsukq.opaldesk.search.ConsoleSpotlightActionIds
import io.github.lengsukq.opaldesk.search.SpotlightCategory
import io.github.lengsukq.opaldesk.service.QuickEntryPolicy
import io.github.lengsukq.opaldesk.ui.ActivationModal
import io.github.lengsukq.opaldesk.ui.AppUpdateModal
import io.github.lengsukq.opaldesk.ui.ConsoleDashboardTab
import io.github.lengsukq.opaldesk.ui.ConsoleDisplaySettingsTab
import io.github.lengsukq.opaldesk.ui.ConsoleEngineSettingsTab
import io.github.lengsukq.opaldesk.ui.ConsoleFeatureGuideModal
import io.github.lengsukq.opaldesk.ui.ConsoleLogsTab
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys
import io.github.lengsukq.opaldesk.ui.ConsoleSettingsPage
import io.github.lengsukq.opaldesk.ui.HostConsoleBackdrop
import io.github.lengsukq.opaldesk.ui.OpalConsoleBottomBar
import io.github.lengsukq.opaldesk.ui.OpalConsoleHeader
import io.github.lengsukq.opaldesk.ui.OpalFaqModal
import io.github.lengsukq.opaldesk.ui.withSettingsDestination
import io.github.lengsukq.opaldesk.ui.OpalSpotlightController
import io.github.lengsukq.opaldesk.ui.OpalSpotlightOverlay
import io.github.lengsukq.opaldesk.ui.PairingConsentModal
import io.github.lengsukq.opaldesk.ui.ProvideOpalModalPortal
import io.github.lengsukq.opaldesk.ui.joinOpalDeskQqChannel
import io.github.lengsukq.opaldesk.ui.openAllowedGuideUrl
import io.github.lengsukq.opaldesk.ui.rememberConsoleNavigationController
import io.github.lengsukq.opaldesk.ui.toggleHostScreenPowerWithToast
import io.github.lengsukq.opaldesk.update.AppUpdateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Main Jetpack Compose shell for [MainActivity]: hosts the 4 console tabs, bottom navigation bar,
 * auto-enter-DeX startup policy, Spotlight search overlay, pairing/activation/update/guide/exit
 * modals, and the client-side physical-screen blackout wake guard.
 */
@Composable
internal fun OpalConsoleScreen(
    needsLocalNetworkPerm: Boolean,
    autoEnterDexArmed: Boolean,
    openActivationPulse: Int,
    pendingFocusTab: Int,
    pendingFocusSectionKey: String?,
    pendingFocusPulse: Int,
    showSpotlight: Boolean,
    spotlightController: OpalSpotlightController,
    onSetShowSpotlight: (Boolean) -> Unit,
    onDisarmAutoEnterDex: () -> Unit,
    isAutoEnterDexArmedNow: () -> Boolean,
    onRequestLocalNetworkPerm: () -> Unit,
    onEnterDesktop: () -> Unit,
    onLaunchHomeWorkspace: (io.github.lengsukq.opaldesk.prefs.HomeWorkspaceChoice) -> Unit,
    onEnterHomeDesktop: () -> Unit,
    onEnterLandscapeMirrorDesktop: () -> Unit,
    onOpenRemoteTrackpad: () -> Unit,
    onProjectExternalOrTrackpad: (Int) -> Unit,
    onProjectSpecificDisplay: (Int, ExternalDisplayTransport, Boolean) -> Unit,
    onConnectPeerCast: (String, Int, String) -> Unit,
    onPickCustomWallpaper: () -> Unit,
    onStopEngine: () -> Unit,
    onCompleteExitApp: () -> Unit,
) {
    val ctx = LocalContext.current
    val status by BridgeClient.statusFlow.collectAsState()
    val scene by BridgeClient.sceneFlow.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val pendingPairing by BridgeClient.pendingPairingFlow.collectAsState()
    val extDisplay by BridgeService.externalDisplayFlow.collectAsState()
    val detectedExtDisplays by BridgeService.detectedExternalDisplaysFlow.collectAsState()
    val trustedPeers by BridgeClient.trustedPeersFlow.collectAsState()
    val imeState by BridgeClient.imeStateFlow.collectAsState()
    val peerRole by OpalPeerCastMutex.roleFlow.collectAsState()

    val navController = rememberConsoleNavigationController(initialTab = 0)
    val selectedTab = navController.selectedTab
    var showActivationModal by remember { mutableStateOf(false) }
    var showUpdateModal by remember { mutableStateOf(false) }
    var showGuideModal by remember { mutableStateOf(false) }
    var showFaqModal by remember { mutableStateOf(false) }
    var showExitConfirmModal by remember { mutableStateOf(false) }
    var floatingPickerTarget by remember { mutableStateOf<Triple<String, Int, String>?>(null) }

    val wallpaperPreset by AppPrefs.wallpaperPresetFlow.collectAsState()
    val themeMode by AppPrefs.themeModeFlow.collectAsState()
    val extUiScale by AppPrefs.externalUiScaleFlow.collectAsState()
    val trackpadSens by AppPrefs.trackpadSensitivityFlow.collectAsState()
    val customWallpaperPath by AppPrefs.customWallpaperPathFlow.collectAsState()
    val globalShortcutsEnabled by AppPrefs.globalShortcutsEnabledFlow.collectAsState()
    val disabledShortcutIds by AppPrefs.disabledShortcutIdsFlow.collectAsState()
    val dexImeDisplayMode by AppPrefs.dexImeDisplayModeFlow.collectAsState()
    val dexLockedImeId by AppPrefs.dexLockedImeIdFlow.collectAsState()
    val autoBridgeImeOnCast by AppPrefs.autoBridgeImeOnCastFlow.collectAsState()
    val audioRouteMode by AppPrefs.audioRouteModeFlow.collectAsState()
    val usbTetherEnabled by AppPrefs.usbTetherCastEnabledFlow.collectAsState()
    val callControlEnabled by AppPrefs.callControlSyncEnabledFlow.collectAsState()
    val bleNearbyEnabled by AppPrefs.bleNearbyEnabledFlow.collectAsState()
    val spotlightRecents by AppPrefs.spotlightRecentsFlow.collectAsState()
    val notifAccessGranted by OpalNotificationStore.accessGrantedFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val updateState by AppUpdateManager.stateFlow.collectAsState()
    val currentVersion = remember(ctx) { AppUpdateManager.getCurrentVersionName(ctx) }

    LaunchedEffect(Unit) {
        AppUpdateManager.maybeSilentCheckOnStartup(ctx)
    }

    LaunchedEffect(openActivationPulse) {
        if (openActivationPulse > 0) {
            onDisarmAutoEnterDex()
            showActivationModal = true
        }
    }

    LaunchedEffect(pendingFocusPulse) {
        if (pendingFocusPulse > 0) {
            onDisarmAutoEnterDex()
            val targetTab = if (pendingFocusTab in 0..4) pendingFocusTab else navController.selectedTab
            if (!pendingFocusSectionKey.isNullOrBlank()) {
                navController.jumpToSection(targetTab, pendingFocusSectionKey)
            } else if (pendingFocusTab in 0..4) {
                if (pendingFocusTab == 2) navController.settingsHome() else navController.selectedTab = pendingFocusTab
            }
        }
    }

    LaunchedEffect(autoEnterDexArmed) {
        if (!autoEnterDexArmed) return@LaunchedEffect
        val autoShizukuCandidate = AppPrefs.isAutoShizukuEnabled(ctx) && ShizukuBootstrap.isShizukuInstalled(ctx)
        val autoRootCandidate = AppPrefs.isAutoRootEnabled(ctx) && AdbBootstrap.hasSuBinaryHint()
        val waitBudgetMs = QuickEntryPolicy.computeStartupWaitBudgetMs(
            autoShizukuCandidate = autoShizukuCandidate,
            autoRootCandidate = autoRootCandidate,
        )
        delay(waitBudgetMs)
        onDisarmAutoEnterDex()
    }

    LaunchedEffect(autoEnterDexArmed, status.connected, status.versionState) {
        if (!autoEnterDexArmed || !status.connected) return@LaunchedEffect
        if (status.restartRequired) {
            onDisarmAutoEnterDex()
            return@LaunchedEffect
        }
        val freshRemote = withContext(Dispatchers.IO) {
            BridgeClient.refreshRemoteStatus()
        }
        val decision = QuickEntryPolicy.evaluateAutoEnterDex(
            QuickEntryPolicy.AutoEnterDexInput(
                autoEnterEnabled = AppPrefs.isAutoEnterDexEnabled(ctx),
                isColdLaunch = true,
                launchedFromDesktop = false,
                bypassAutoEnter = false,
                userManuallyCancelled = !isAutoEnterDexArmedNow(),
                userStopping = BridgeService.sUserStopping,
                engineConnected = status.connected,
                remoteCastConnected = freshRemote.connected || freshRemote.moonlightActive,
                physicalExternalActive = ExternalTrackpadBridge.sessionFlow.value.isPhysicalActive,
                hasPendingPairing = BridgeClient.pendingPairingFlow.value != null,
            ),
        )
        onDisarmAutoEnterDex()
        if (decision == QuickEntryPolicy.AutoEnterDecision.ENTER_DEX && DesktopSessionCoordinator.canEnterLocal(freshRemote)) {
            onEnterDesktop()
        }
    }

    val availableReleaseTag = when (val st = updateState) {
        is AppUpdateManager.UpdateState.UpdateAvailable -> st.release.tagName
        is AppUpdateManager.UpdateState.Downloading -> st.release.tagName
        is AppUpdateManager.UpdateState.ReadyToInstall -> st.release.tagName
        else -> null
    }

    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    val bottomContentPadding = with(LocalDensity.current) {
        if (bottomBarHeightPx == 0) 112.dp else bottomBarHeightPx.toDp() + 12.dp
    }
    val tabScroll = List(5) { rememberScrollState() }
    val searchState = androidx.compose.foundation.text.input.rememberTextFieldState()
    val searchList = androidx.compose.foundation.lazy.rememberLazyListState()
    var returnToSearch by remember(pendingFocusPulse) { mutableStateOf(false) }
    val inSettingsDetail = selectedTab == 2 && navController.settingsPage != null
    val isLabsPage = inSettingsDetail && navController.settingsPage == ConsoleSettingsPage.LABS
    val canGoBack = inSettingsDetail || navController.returnToSettings || returnToSearch
    fun navigateUp() {
        if (returnToSearch) {
            returnToSearch = false
            onSetShowSpotlight(true)
        } else navController.settingsHome()
    }
    androidx.activity.compose.BackHandler(
        enabled = canGoBack && !showSpotlight && !showActivationModal && !showUpdateModal &&
            !showGuideModal && !showFaqModal && !showExitConfirmModal && pendingPairing == null && floatingPickerTarget == null,
        onBack = ::navigateUp,
    )
    HostConsoleBackdrop(wallpaperPreset = wallpaperPreset) {
        ProvideOpalModalPortal(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
            key(selectedTab, navController.settingsPage) {
                val scrollState = if (inSettingsDetail) rememberScrollState() else tabScroll[selectedTab]
                Column(
                    modifier = Modifier
                        .widthIn(max = 800.dp)
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = bottomContentPadding),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    OpalConsoleHeader(
                        selectedTab = selectedTab,
                        status = status,
                        availableReleaseTag = availableReleaseTag,
                        readyToInstallUpdate = updateState is AppUpdateManager.UpdateState.ReadyToInstall,
                        onOpenActivation = {
                            onDisarmAutoEnterDex()
                            showActivationModal = true
                        },
                        onOpenUpdate = {
                            onDisarmAutoEnterDex()
                            showUpdateModal = true
                        },
                        onOpenSearch = {
                            onDisarmAutoEnterDex()
                            spotlightController.resetSelection()
                            onSetShowSpotlight(true)
                        },
                        settingsDetailTitle = if (isLabsPage) ConsoleSettingsPage.LABS.title(
                            ctx.resources.configuration.locales[0].language == "zh",
                        ) else null,
                    )

                    if (selectedTab == 0) {
                        io.github.lengsukq.opaldesk.ui.FeedbackUnreadBanner(onDisarmAutoEnterDex)
                    }
                    if (canGoBack) {
                        val zh = ctx.resources.configuration.locales[0].language == "zh"
                        io.github.lengsukq.opaldesk.ui.SettingsLink(
                            io.github.lengsukq.opaldesk.ui.ChromeGlyph.BACK,
                            if (returnToSearch) { packText("ui.opal_console_screen.back_to_results.1eeb1544", "Back to results", "返回搜索结果", zh) }
                            else packText("ui.opal_console_screen.back_to_settings.b7f40b3f", "Back to settings", "返回设置", zh),
                            navController.settingsPage?.takeIf { inSettingsDetail && !isLabsPage }?.title(zh).orEmpty(),
                            ::navigateUp,
                        )
                    }
                    when (selectedTab) {
                        0 -> ConsoleDashboardTab(
                            currentVersion = currentVersion,
                            status = status,
                            scene = scene,
                            remote = remote,
                            extDisplay = extDisplay,
                            detectedExtDisplays = detectedExtDisplays,
                            needsLocalNetworkPerm = needsLocalNetworkPerm,
                            onRequestLocalNetworkPerm = onRequestLocalNetworkPerm,
                            onEnterLocalDesktop = {
                                onDisarmAutoEnterDex()
                                onEnterHomeDesktop()
                            },
                            onLaunchHomeWorkspace = onLaunchHomeWorkspace,
                            onChooseWorkspaceMode = onDisarmAutoEnterDex,
                            onEnterLandscapeMirrorDesktop = {
                                onDisarmAutoEnterDex()
                                onEnterLandscapeMirrorDesktop()
                            },
                            onOpenRemoteTrackpad = onOpenRemoteTrackpad,
                            onOpenExternalOrTrackpad = { displayId ->
                                onDisarmAutoEnterDex()
                                onProjectExternalOrTrackpad(displayId)
                            },
                            onProjectSpecificDisplay = { displayId, transport, preferPresentation ->
                                onDisarmAutoEnterDex()
                                onProjectSpecificDisplay(displayId, transport, preferPresentation)
                            },
                            onConnectPeerCast = onConnectPeerCast,
                            onOpenFloatingAppPicker = { host, port, label ->
                                val check = OpalPeerCastMutex.validateStartReceiving(
                                    daemonSending = remote.blocksPeerReceiving,
                                    sendingPeerName = remote.peerName,
                                    targetHost = host,
                                    selfLanIp = remote.lanIp,
                                )
                                if (!check.allowed) {
                                    Toast.makeText(ctx, check.reason, Toast.LENGTH_LONG).show()
                                } else {
                                    floatingPickerTarget = Triple(host, port, label)
                                }
                            },
                            onOpenActivation = {
                                onDisarmAutoEnterDex()
                                showActivationModal = true
                            },
                            onOpenFaq = {
                                onDisarmAutoEnterDex()
                                showFaqModal = true
                            },
                            onRequestCompleteExit = {
                                onDisarmAutoEnterDex()
                                showExitConfirmModal = true
                            },
                            navController = navController,
                        )
                        1 -> ConsoleDisplaySettingsTab(
                            status = status,
                            remote = remote,
                            extDisplay = extDisplay,
                            detectedExtDisplays = detectedExtDisplays,
                            onProjectSpecificDisplay = onProjectSpecificDisplay,
                            onPickCustomWallpaper = onPickCustomWallpaper,
                            navController = navController,
                        )
                        2 -> ConsoleEngineSettingsTab(
                            onSearch = {
                                onDisarmAutoEnterDex()
                                spotlightController.resetSelection()
                                onSetShowSpotlight(true)
                            },
                            status = status,
                            scene = scene,
                            onOpenActivation = {
                                onDisarmAutoEnterDex()
                                showActivationModal = true
                            },
                            onOpenUpdateModal = {
                                onDisarmAutoEnterDex()
                                showUpdateModal = true
                            },
                            onOpenFeatureGuide = {
                                onDisarmAutoEnterDex()
                                showGuideModal = true
                            },
                            onOpenFaq = {
                                onDisarmAutoEnterDex()
                                showFaqModal = true
                            },
                            onStopEngine = onStopEngine,
                            navController = navController,
                        )
                        4 -> io.github.lengsukq.opaldesk.ui.ExtensionCenter(
                            status.connected, ctx.resources.configuration.locales[0].language == "zh",
                            navController = navController,
                        )
                        else -> ConsoleLogsTab(
                            status = status,
                            scene = scene,
                            remote = remote,
                            onOpenUpdateModal = {
                                onDisarmAutoEnterDex()
                                showUpdateModal = true
                            },
                            navController = navController,
                        )
                    }
                }
            }

            OpalConsoleBottomBar(
                selectedTab = selectedTab,
                onSelectTab = {
                    onDisarmAutoEnterDex()
                    returnToSearch = false
                    navController.returnToSettings = false
                    if (it == 2) navController.settingsHome() else navController.selectedTab = it
                },
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { bottomBarHeightPx = it.height },
            )
        }

        if (showActivationModal) {
            ActivationModal(
                needsLocalNetworkPerm = needsLocalNetworkPerm,
                onRequestLocalNetworkPerm = onRequestLocalNetworkPerm,
                onDismiss = { showActivationModal = false },
                onActivated = { showActivationModal = false },
                onOpenFaq = { showFaqModal = true },
            )
        }

        if (showUpdateModal) {
            AppUpdateModal(
                onDismiss = { showUpdateModal = false },
            )
        }

        io.github.lengsukq.opaldesk.ui.DaemonUpgradePrompt(
            canShow = !showActivationModal && !showUpdateModal && !showGuideModal && !showFaqModal &&
                !showExitConfirmModal && !showSpotlight && floatingPickerTarget == null && pendingPairing == null,
            onReactivate = { onDisarmAutoEnterDex(); showActivationModal = true },
        )

        io.github.lengsukq.opaldesk.ui.StartupUpdatePrompt(
            canShow = !status.restartRequired && !autoEnterDexArmed && !showActivationModal && !showGuideModal && !showFaqModal &&
                !showExitConfirmModal && !showSpotlight && floatingPickerTarget == null && pendingPairing == null,
            manualUpdateVisible = showUpdateModal,
        )

        if (showGuideModal) {
            ConsoleFeatureGuideModal(
                onAction = { action, url ->
                    when (action) {
                        OpalGuidePolicy.ACTION_OPEN_URL -> openAllowedGuideUrl(ctx, url)
                        OpalGuidePolicy.ACTION_JOIN_QQ -> joinOpalDeskQqChannel(ctx)
                        OpalGuidePolicy.ACTION_OPEN_SHORTCUTS -> {
                            showGuideModal = false
                            navController.jumpToSection(1, ConsoleSectionKeys.KEYBOARD_SHORTCUTS)
                        }
                        OpalGuidePolicy.ACTION_OPEN_DPI -> {
                            showGuideModal = false
                            navController.jumpToSection(1, ConsoleSectionKeys.PER_APP_DPI)
                        }
                        OpalGuidePolicy.ACTION_OPEN_TILING,
                        OpalGuidePolicy.ACTION_OPEN_DOCK_SETTINGS,
                        OpalGuidePolicy.ACTION_OPEN_CONTROL_CENTER -> {
                            showGuideModal = false
                            navController.selectedTab = 1
                        }
                        OpalGuidePolicy.ACTION_OPEN_CONSOLE -> {
                            showGuideModal = false
                        }
                    }
                },
                onOpenFaq = {
                    showGuideModal = false
                    showFaqModal = true
                },
                onDismiss = { showGuideModal = false },
            )
        }

        if (showFaqModal) {
            OpalFaqModal(
                onDismiss = { showFaqModal = false },
                initialCategory = if (!status.connected) io.github.lengsukq.opaldesk.guide.OpalFaqCategory.DISPLAY_ACTIVATION
                    else io.github.lengsukq.opaldesk.guide.OpalFaqCategory.ALL,
            )
        }

        if (showExitConfirmModal) {
            ConsoleExitSaveDialog(
                openWindowCount = scene.windows.size,
                remote = remote,
                external = extDisplay,
                onDismiss = { showExitConfirmModal = false },
                onCompleteExitApp = onCompleteExitApp,
            )
        }

        floatingPickerTarget?.let { (host, port, label) ->
            RemoteAppPickerModal(
                host = host,
                port = port,
                peerLabel = label,
                onDismiss = { floatingPickerTarget = null },
                onFloatingLaunched = { floatingPickerTarget = null },
            )
        }

        pendingPairing?.let { req ->
            PairingConsentModal(request = req)
        }

        if (showSpotlight) {
            val spotlightState = buildConsoleSpotlightState(
                status = status,
                scene = scene,
                remote = remote,
                extDisplay = extDisplay,
                trustedPeerCount = trustedPeers.size,
                imeState = imeState,
                peerRole = peerRole,
                profileState = profileState,
                themeMode = themeMode,
                extUiScale = extUiScale,
                trackpadSens = trackpadSens,
                customWallpaperPath = customWallpaperPath,
                globalShortcutsEnabled = globalShortcutsEnabled,
                disabledShortcutIds = disabledShortcutIds,
                dexImeDisplayMode = dexImeDisplayMode,
                dexLockedImeId = dexLockedImeId,
                autoBridgeImeOnCast = autoBridgeImeOnCast,
                audioRouteMode = audioRouteMode,
                usbTetherEnabled = usbTetherEnabled,
                callControlEnabled = callControlEnabled,
                bleNearbyEnabled = bleNearbyEnabled,
                notifAccessGranted = notifAccessGranted,
                currentVersion = currentVersion,
                availableReleaseTag = availableReleaseTag,
            )
            val zh = ctx.resources.configuration.locales[0].language == "zh"
            val spotlightItems = remember(spotlightState, zh) {
                ConsoleSearchCatalog.buildItems(spotlightState).map { it.withSettingsDestination(zh) }
            }
            OpalSpotlightOverlay(
                searchState = searchState,
                listState = searchList,
                items = spotlightItems,
                recentIds = spotlightRecents,
                placeholder = stringResource(R.string.spotlight_console_placeholder),
                quickChips = ConsoleSearchCatalog.QUICK_CHIPS,
                controller = spotlightController,
                onSelectItem = { chosen ->
                    AppPrefs.recordSpotlightRecent(ctx, chosen.id)
                    onSetShowSpotlight(false)
                    onDisarmAutoEnterDex()
                    if (chosen.category == SpotlightCategory.CONSOLE_SECTION &&
                        chosen.tabIndex != null && !chosen.sectionKey.isNullOrBlank()
                    ) {
                        returnToSearch = true
                        navController.jumpToSection(chosen.tabIndex, chosen.sectionKey)
                    } else {
                        when (chosen.id) {
                            ConsoleSpotlightActionIds.ENTER_DEX -> {
                                if (status.engineReady) onEnterDesktop() else showActivationModal = true
                            }
                            ConsoleSpotlightActionIds.OPEN_TRACKPAD -> onOpenRemoteTrackpad()
                            ConsoleSpotlightActionIds.OPEN_ACTIVATION -> showActivationModal = true
                            ConsoleSpotlightActionIds.TOGGLE_WIFI_SHARE -> {
                                if (!status.engineReady) {
                                    showActivationModal = true
                                } else {
                                    val enable = !remote.isLanShareActive
                                    if (enable) {
                                        val check = OpalPeerCastMutex.validateEnableSending(peerRole.isReceiving, peerRole.peerName)
                                        if (!check.allowed) {
                                            Toast.makeText(ctx, check.reason, Toast.LENGTH_LONG).show()
                                            return@OpalSpotlightOverlay
                                        }
                                    }
                                    BridgeClient.setWifiStreamEnabledAsync(enable, 19878, BridgeProtocol.TlsBindScope.ALL) {
                                        val latest = BridgeClient.remoteStatusFlow.value
                                        Toast.makeText(
                                            ctx,
                                            ctx.getString(if (latest.isLanShareActive) R.string.toast_lan_share_on else R.string.toast_lan_share_off),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                            ConsoleSpotlightActionIds.CHECK_UPDATE -> {
                                when (updateState) {
                                    is AppUpdateManager.UpdateState.UpdateAvailable,
                                    is AppUpdateManager.UpdateState.Downloading,
                                    is AppUpdateManager.UpdateState.ReadyToInstall,
                                    -> showUpdateModal = true
                                    else -> {
                                        AppUpdateManager.checkForUpdates(ctx, userInitiated = true)
                                        showUpdateModal = true
                                    }
                                }
                            }
                            ConsoleSpotlightActionIds.OPEN_GUIDE -> showGuideModal = true
                            ConsoleSpotlightActionIds.PICK_WALLPAPER -> onPickCustomWallpaper()
                            ConsoleSpotlightActionIds.REPORT_ISSUE -> {
                                navController.jumpToSection(3, ConsoleSectionKeys.DIAGNOSTICS_LOGS)
                            }
                            ConsoleSpotlightActionIds.TOGGLE_SCREEN_OFF -> {
                                if (status.engineReady) {
                                    toggleHostScreenPowerWithToast(ctx, screenOn = status.hostScreenOff)
                                } else {
                                    showActivationModal = true
                                }
                            }
                            ConsoleSpotlightActionIds.COMPLETE_EXIT -> showExitConfirmModal = true
                        }
                    }
                },
                onDismiss = { onSetShowSpotlight(false) },
            )
        }

        // Fullscreen client-side double-tap wake guard while physical screen power is off:
        // guarantees double-tap wake even on Android 15/16 OEMs (e.g. HyperOS) where SELinux blocks
        // rootless /dev/input/event* evdev reads inside HostScreenWakeMonitor.
        if (status.hostScreenOff) {
            ConsoleBlackoutWakeOverlay()
        }
        }
    }
}
