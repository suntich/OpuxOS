package io.github.lengsukq.opaldesk.ui

import android.widget.Toast
import io.github.lengsukq.opaldesk.ui.ConsoleSettingsPage as Page
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys as Keys
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.cast.BleNearbyService
import io.github.lengsukq.opaldesk.notifications.OpalCallControlBridge
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.update.AppUpdateLogic
import io.github.lengsukq.opaldesk.update.AppUpdateManager
import io.github.lengsukq.opaldesk.l10n.packString

/**
 * Host settings are grouped by the user's task. Section IDs stay stable for Spotlight.
 */
@Composable
fun ConsoleEngineSettingsTab(
    status: DaemonStatus,
    scene: CompositorScene,
    onOpenActivation: () -> Unit,
    onOpenUpdateModal: () -> Unit,
    onOpenFeatureGuide: () -> Unit = {},
    onOpenFaq: () -> Unit = {},
    onStopEngine: () -> Unit,
    navController: ConsoleNavigationController,
    onSearch: () -> Unit,
) {
    val ctx = LocalContext.current
    val autoEnterDex by AppPrefs.autoEnterDexFlow.collectAsState()
    val sortByUsage by AppPrefs.sortAppsByUsageFlow.collectAsState()
    val showDesktopGuideIcon by AppPrefs.showDesktopGuideIconFlow.collectAsState()
    val showDesktopDexSettingsIcon by AppPrefs.showDesktopDexSettingsIconFlow.collectAsState()
    val swapWindowHeaderButtons by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()
    val autoCheckUpdate by AppPrefs.autoCheckUpdateFlow.collectAsState()
    val updateState by AppUpdateManager.stateFlow.collectAsState()
    val remoteMicEnabled by AppPrefs.remoteMicEnabledFlow.collectAsState()
    val remoteCameraEnabled by AppPrefs.remoteCameraEnabledFlow.collectAsState()
    val audioRouteMode by AppPrefs.audioRouteModeFlow.collectAsState()
    val forcePhoneSpeaker by AppPrefs.forcePhoneSpeakerFlow.collectAsState()
    val callControlEnabled by AppPrefs.callControlSyncEnabledFlow.collectAsState()
    val bleNearbyEnabled by AppPrefs.bleNearbyEnabledFlow.collectAsState()
    val bleRuntime by BleNearbyService.stateFlow.collectAsState()
    val notifAccessGranted by io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.accessGrantedFlow.collectAsState()
    val languagePref by AppPrefs.languagePrefFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val currentVersion = remember(ctx) { AppUpdateManager.getInstalledVersion(ctx) }
    var updateChannel by remember(ctx) { androidx.compose.runtime.mutableStateOf(AppUpdateManager.getUpdateChannel(ctx)) }
    var permRefreshTick by remember { mutableIntStateOf(0) }

    val callPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        permRefreshTick++
        OpalCallControlBridge.syncEnabledState(ctx)
        val hasPhone = OpalCallControlBridge.hasReadPhoneStatePermission(ctx)
        val hasAnswer = OpalCallControlBridge.hasAnswerPhoneCallsPermission(ctx)
        val msg = when {
            hasPhone && hasAnswer -> ctx.packString(R.string.settings_call_toast_full)
            hasPhone -> ctx.packString(R.string.settings_call_toast_partial)
            else -> ctx.packString(R.string.settings_call_toast_fallback)
        }
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    val blePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        permRefreshTick++
        val granted = BleNearbyService.hasRequiredPermissions(ctx)
        if (granted) {
            AppPrefs.setBleNearbyEnabled(ctx, true)
            BleNearbyService.start(ctx)
            Toast.makeText(ctx, ctx.packString(R.string.settings_ble_toast_on), Toast.LENGTH_SHORT).show()
        } else {
            AppPrefs.setBleNearbyEnabled(ctx, false)
            BleNearbyService.stop()
            Toast.makeText(ctx, ctx.packString(R.string.settings_ble_toast_denied), Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        AppPrefs.hydrateFlows(ctx)
        ProfileConfigStore.hydrate(ctx)
        io.github.lengsukq.opaldesk.notifications.OpalNotificationStore.refreshAccessState(ctx)
        OpalCallControlBridge.syncEnabledState(ctx)
        BleNearbyService.refreshState(ctx)
        permRefreshTick++
    }

    val inputBlocked = status.connected && status.injectStatus == BridgeProtocol.InputBackend.STATUS_BLOCKED
    val canUseRootCamera = status.connected && status.rootEnhanced
    val effectiveCameraEnabled = canUseRootCamera && remoteCameraEnabled
    val splitAudioOn = audioRouteMode == BridgeProtocol.AudioRoute.SPLIT_BY_APP

    val zh = io.github.lengsukq.opaldesk.settings.isDexSettingsZh(languagePref)
    val languageSummary = LanguagePrioritySummary(zh)
    fun text(cn: String, en: String) = if (zh) cn else en
    fun open(page: Page) = navController.openSettingsLink(2, page.sections.first())
    val fps = if (status.connected) status.targetFps else profileState.workingConfig.targetFps
    val dpiScale = if (status.connected) status.windowDpiScalePct else profileState.workingConfig.windowDpiScalePct
    val refreshLabel = if (fps > 0) "$fps Hz" else stringResource(R.string.display_fps_auto)
    val page = navController.settingsPage
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (page == null) {
            MacGlassSectionCard(contentPadding = PaddingValues(5.dp)) {
                SettingsLink(ChromeGlyph.SEARCH, packText("ui.console_settings_tab.search_settings.ea0f6b69", "Search settings", "搜索设置", zh), onClick = onSearch)
            }
            ConsoleSectionTitle(stringResource(R.string.console_group_engine))
            DashboardBentoTile(
                title = stringResource(if (status.connected) R.string.settings_reactivate_title else R.string.settings_activate_title),
                subtitle = if (status.connected) {
                    stringResource(R.string.settings_engine_sub_on, status.daemonUid, status.activeVdCount, status.maxVdCount)
                } else {
                    stringResource(R.string.settings_engine_sub_off)
                },
                badgeText = stringResource(if (status.connected) R.string.common_running else R.string.common_not_activated),
                accent = if (status.connected) OpalPalette.AccentEmerald else OpalPalette.AccentAmber,
                active = status.connected,
                iconKind = 0,
                onClick = onOpenActivation,
                modifier = Modifier.fillMaxWidth(),
            )
            if (inputBlocked) {
                TouchInputTroubleshootingTipCard(
                    ctx = ctx,
                    inputBlocked = true,
                )
            }

            ConsoleSectionTitle(packText("ui.console_settings_tab.essentials.b75a2dd9", "Essentials", "常用设置", zh))
            MacGlassSectionCard(contentPadding = PaddingValues(6.dp)) {
                SettingsLink(ChromeGlyph.EXTERNAL_MONITOR, packText("ui.console_settings_tab.display_quality.4249c51d", "Display & quality", "显示与画质", zh),
                    "$refreshLabel · DPI $dpiScale%") { navController.openSettingsLink(1, Keys.FPS_DPI) }
                SettingsLink(ChromeGlyph.HOME_DESKTOP, Page.DESKTOP.title(zh),
                    if (autoEnterDex) packText("ui.console_settings_tab.automatic_desktop_startup.2581fddf", "Automatic desktop startup", "自动进入桌面", zh) else packText("ui.console_settings_tab.manual_startup.a83412c8", "Manual startup", "手动进入桌面", zh)) { open(Page.DESKTOP) }
                SettingsLink(ChromeGlyph.KEYBOARD, packText("ui.console_settings_tab.input_controls.b75ed81f", "Input & controls", "输入与控制", zh),
                    packText("ui.console_settings_tab.shortcuts_and_keyboard.c76cfc80", "Shortcuts and keyboard", "快捷键、输入法", zh)) { navController.openSettingsLink(1, Keys.KEYBOARD_SHORTCUTS) }
            }
            ConsoleSectionTitle(stringResource(R.string.console_group_connectivity))
            MacGlassSectionCard(contentPadding = PaddingValues(6.dp)) {
                SettingsLink(ChromeGlyph.WIFI, packText("ui.console_settings_tab.casting_connections.3274db17", "Casting & connections", "投屏与互联", zh),
                    packText("ui.console_settings_tab.share_or_connect_to_a.2118bd6d", "Share or connect to a device", "共享本机、连接设备", zh)) { navController.openSettingsLink(0, Keys.INTERCONNECT) }
                SettingsLink(ChromeGlyph.MIC, Page.MEDIA.title(zh),
                    if (splitAudioOn) packText("ui.console_settings_tab.per_app_routing.8b77899e", "Per-app routing", "按应用分流", zh) else packText("ui.console_settings_tab.sound_microphone_camera.7c69fa13", "Sound, microphone, camera", "声音、麦克风、相机", zh)) { open(Page.MEDIA) }
                SettingsLink(ChromeGlyph.NOTIFICATIONS, Page.COMPANION.title(zh),
                    if (notifAccessGranted) text("已授权通知访问", "Notification access granted") else text("未授权通知访问", "Notification access off")) { open(Page.COMPANION) }
            }
            ConsoleSectionTitle(packText("ui.console_settings_tab.personalization.21e9c1f6", "Personalization", "个性化", zh))
            MacGlassSectionCard(contentPadding = PaddingValues(6.dp)) {
                SettingsLink(ChromeGlyph.APPS_GRID, packText("ui.console_settings_tab.appearance_wallpaper.5a097f44", "Appearance & wallpaper", "外观与壁纸", zh)) { navController.openSettingsLink(1, Keys.APPEARANCE) }
                SettingsLink(ChromeGlyph.ORIENTATION, Page.LANGUAGE.title(zh), languageSummary) { open(Page.LANGUAGE) }
            }
            ConsoleSectionTitle(packText("ui.console_settings_tab.system.3dbdcb80", "System", "系统", zh))
            MacGlassSectionCard(contentPadding = PaddingValues(6.dp)) {
                SettingsLink(ChromeGlyph.FILE_SHELF, Page.BACKUP.title(zh),
                    text("按类型导出、导入设置与布局", "Transfer selected settings and layouts")) { open(Page.BACKUP) }
                SettingsLink(ChromeGlyph.CONTROL_CENTER, Page.LABS.title(zh), stringResource(R.string.labs_link_hint)) { open(Page.LABS) }
                SettingsLink(ChromeGlyph.CONSOLE, Page.ADVANCED.title(zh)) { open(Page.ADVANCED) }
                SettingsLink(ChromeGlyph.RELOAD, Page.MAINTENANCE.title(zh)) { open(Page.MAINTENANCE) }
                SettingsLink(ChromeGlyph.HOME_HOUSE, Page.ABOUT.title(zh), currentVersion) { open(Page.ABOUT) }
            }
        }
        if (page == Page.DESKTOP) {
            SystemHomeSettingsCard(navController, profileState.workingConfig)
            OpalCollapsibleSectionCard(
                title = stringResource(R.string.settings_startup_title),
                sectionKey = Keys.STARTUP_APPS,
                controller = navController,
                subtitle = stringResource(R.string.console_startup_summary),
            ) {
                OpalSwitchRow(
                    title = stringResource(R.string.settings_auto_dex_title),
                    subtitle = stringResource(R.string.settings_auto_dex_sub),
                    checked = autoEnterDex,
                    onCheckedChange = { enabled -> AppPrefs.setAutoEnterDexEnabled(ctx, enabled) },
                )
                OpalSwitchRow(
                    title = stringResource(R.string.settings_sort_usage_title),
                    subtitle = stringResource(R.string.settings_sort_usage_sub),
                    checked = sortByUsage,
                    onCheckedChange = { enabled -> AppPrefs.setSortAppsByUsage(ctx, enabled) },
                )
                OpalSwitchRow(
                    title = stringResource(R.string.settings_guide_icon_title),
                    subtitle = stringResource(R.string.settings_guide_icon_sub),
                    checked = showDesktopGuideIcon,
                    onCheckedChange = { enabled -> AppPrefs.setDesktopGuideIconVisible(ctx, enabled) },
                )
                OpalSwitchRow(
                    title = stringResource(R.string.settings_dex_settings_icon_title),
                    subtitle = stringResource(R.string.settings_dex_settings_icon_sub),
                    checked = showDesktopDexSettingsIcon,
                    onCheckedChange = { enabled -> AppPrefs.setDesktopDexSettingsIconVisible(ctx, enabled) },
                )
                OpalSwitchRow(
                    title = stringResource(R.string.settings_swap_win_btns_title),
                    subtitle = stringResource(R.string.settings_swap_win_btns_sub),
                    checked = swapWindowHeaderButtons,
                    onCheckedChange = { enabled -> AppPrefs.setSwapWindowHeaderButtons(ctx, enabled) },
                )
            }
            val activeSlot = profileState.activeSavedSlot
            val slotSummary = if (profileState.hasUnsavedChanges) {
                stringResource(R.string.settings_slot_unsaved, profileState.activeSlotId + 1)
            } else {
                stringResource(R.string.settings_slot_named, profileState.activeSlotId + 1, activeSlot.name.take(6))
            }
            OpalCollapsibleSectionCard(
                title = stringResource(R.string.settings_slots_title),
                subtitle = stringResource(R.string.settings_slots_sub),
                sectionKey = Keys.SLOTS_AUTO_LAYOUT,
                controller = navController,
                summaryText = slotSummary,
                summaryAccent = if (profileState.hasUnsavedChanges) OpalPalette.AccentAmber else OpalPalette.AccentBlue,
                defaultExpanded = false,
            ) {
                ConsoleSlotsAndLayoutContent(status = status, scene = scene)
            }
        }
        if (page == Page.LANGUAGE) {
            OpalCollapsibleSectionCard(
                title = stringResource(R.string.lang_section_title),
                sectionKey = Keys.LANGUAGE,
                controller = navController,
                summaryText = languageSummary,
            ) {
                LanguagePriorityPanel(zh)
            }
        }
        if (page == Page.COMPANION) {
            ConsoleNotificationAndCompanionCard(
                notifAccessGranted = notifAccessGranted,
                callControlEnabled = callControlEnabled,
                bleNearbyEnabled = bleNearbyEnabled,
                bleRuntime = bleRuntime,
                permRefreshTick = permRefreshTick,
                navController = navController,
                onRequestCallPermissions = { callPermLauncher.launch(it) },
                onRequestBlePermissions = { blePermLauncher.launch(it) },
                onBumpPermTick = { permRefreshTick++ },
            )
        }
        if (page == Page.MEDIA) {
            ConsoleAudioMediaCard(
                splitAudioOn = splitAudioOn,
                forcePhoneSpeaker = forcePhoneSpeaker,
                remoteMicEnabled = remoteMicEnabled,
                effectiveCameraEnabled = effectiveCameraEnabled,
                navController = navController,
            )
        }
        if (page == Page.BACKUP) BackupSettingsPage(zh, Modifier.consoleSearchAnchor(navController, Keys.BACKUP))
        if (page == Page.LABS) {
            HostLabsPage(status.connected, zh, onOpenPlugins = { navController.jumpToSection(4, Keys.PLUGINS) }) {
                Modifier.consoleSearchAnchor(navController, it.consoleKey)
            }
        }
        if (page == Page.ABOUT) {
            MacGlassSectionCard(contentPadding = PaddingValues(15.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().consoleSearchAnchor(navController, Keys.APP_UPDATE_GUIDE),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        OpalText(text = stringResource(R.string.settings_update_guide_title), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                        OpalText(
                            text = stringResource(R.string.settings_current_ver_sub, currentVersion),
                            fontSize = 11.5.sp,
                            color = OpalPalette.TextSecondary,
                        )
                    }
                    when (val st = updateState) {
                        is AppUpdateManager.UpdateState.UpdateAvailable ->
                            OpalStatusBadge(label = stringResource(R.string.settings_badge_new_ver, st.release.tagName), color = OpalPalette.AccentBlue)
                        is AppUpdateManager.UpdateState.ReadyToInstall ->
                            OpalStatusBadge(label = stringResource(R.string.settings_badge_ready_install, st.release.tagName), color = OpalPalette.AccentEmerald)
                        is AppUpdateManager.UpdateState.Downloading -> {
                            val pct = if (st.totalBytes > 0L) ((st.downloadedBytes * 100L) / st.totalBytes).toInt() else 0
                            OpalStatusBadge(label = stringResource(R.string.settings_badge_downloading_pct, pct), color = OpalPalette.AccentBlue)
                        }
                        is AppUpdateManager.UpdateState.UpToDate ->
                            OpalStatusBadge(label = stringResource(R.string.settings_badge_up_to_date), color = OpalPalette.AccentEmerald)
                        is AppUpdateManager.UpdateState.Checking ->
                            OpalStatusBadge(label = stringResource(R.string.settings_badge_checking), color = OpalPalette.AccentCyan)
                        else -> {}
                    }
                }

                if (updateState is AppUpdateManager.UpdateState.Error) {
                    Spacer(Modifier.height(7.dp))
                    OpalText(
                        text = (updateState as AppUpdateManager.UpdateState.Error).message,
                        fontSize = 11.5.sp,
                        color = OpalPalette.AccentDanger,
                    )
                }

                Spacer(Modifier.height(6.dp))
                OpalSwitchRow(
                    title = stringResource(R.string.settings_auto_update_title),
                    subtitle = stringResource(R.string.settings_auto_update_sub),
                    checked = autoCheckUpdate,
                    onCheckedChange = { enabled -> AppPrefs.setAutoCheckUpdate(ctx, enabled) },
                )

                Spacer(Modifier.height(8.dp))
                OpalText(text = stringResource(R.string.settings_update_channel), fontSize = 13.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppUpdateLogic.UpdateChannel.entries.forEach { channel ->
                        OpalButton(
                            label = stringResource(if (channel == AppUpdateLogic.UpdateChannel.STABLE) R.string.settings_update_stable else R.string.settings_update_beta),
                            compact = true,
                            filled = updateChannel == channel,
                            enabled = updateState !is AppUpdateManager.UpdateState.Checking && updateState !is AppUpdateManager.UpdateState.Downloading,
                            onClick = {
                                if (updateChannel != channel && AppUpdateManager.switchUpdateChannel(ctx, channel)) updateChannel = channel
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                OpalText(text = stringResource(if (updateChannel == AppUpdateLogic.UpdateChannel.STABLE) R.string.settings_update_stable_hint else R.string.settings_update_beta_hint),
                    fontSize = 11.sp, color = OpalPalette.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val primaryLabel = when (val st = updateState) {
                        is AppUpdateManager.UpdateState.Checking -> stringResource(R.string.settings_btn_checking)
                        is AppUpdateManager.UpdateState.UpdateAvailable -> stringResource(R.string.settings_btn_update_to, st.release.tagName)
                        is AppUpdateManager.UpdateState.Downloading -> stringResource(R.string.settings_btn_view_download)
                        is AppUpdateManager.UpdateState.ReadyToInstall -> stringResource(R.string.settings_btn_install_ver, st.release.tagName)
                        else -> stringResource(R.string.settings_btn_check_update)
                    }
                    val primaryAccent = when (updateState) {
                        is AppUpdateManager.UpdateState.ReadyToInstall -> OpalPalette.AccentEmerald
                        else -> OpalPalette.AccentBlue
                    }
                    OpalButton(
                        label = primaryLabel,
                        compact = true,
                        filled = updateState is AppUpdateManager.UpdateState.UpdateAvailable ||
                            updateState is AppUpdateManager.UpdateState.ReadyToInstall,
                        enabled = updateState !is AppUpdateManager.UpdateState.Checking,
                        accent = primaryAccent,
                        onClick = {
                            when (updateState) {
                                is AppUpdateManager.UpdateState.UpdateAvailable,
                                is AppUpdateManager.UpdateState.Downloading,
                                is AppUpdateManager.UpdateState.ReadyToInstall,
                                -> onOpenUpdateModal()
                                else -> {
                                    AppUpdateManager.checkForUpdates(ctx, userInitiated = true)
                                    onOpenUpdateModal()
                                }
                            }
                        },
                        modifier = Modifier.weight(1.2f),
                    )
                    OpalButton(
                        label = "Releases ↗",
                        compact = true,
                        filled = false,
                        accent = OpalPalette.AccentCyan,
                        onClick = {
                            AppUpdateManager.openReleaseInBrowser(ctx, updateChannel.releasesUrl)
                        },
                        modifier = Modifier.weight(0.9f),
                    )
                }

                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.7.dp)
                        .background(OpalPalette.DividerColor),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        OpalText(text = stringResource(R.string.settings_guide_row_title), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        OpalText(
                            text = stringResource(R.string.settings_guide_row_sub),
                            fontSize = 11.sp,
                            color = OpalPalette.TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    OpalButton(
                        label = stringResource(R.string.settings_guide_open_btn),
                        compact = true,
                        filled = false,
                        accent = OpalPalette.AccentBlue,
                        onClick = onOpenFeatureGuide,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.7.dp)
                        .background(OpalPalette.DividerColor),
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        OpalText(text = stringResource(R.string.settings_faq_row_title), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        OpalText(
                            text = stringResource(R.string.settings_faq_row_sub),
                            fontSize = 11.sp,
                            color = OpalPalette.TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    OpalButton(
                        label = stringResource(R.string.settings_faq_open_btn),
                        compact = true,
                        filled = false,
                        accent = OpalPalette.AccentEmerald,
                        onClick = onOpenFaq,
                    )
                }
            }
        }
        if (page == Page.ADVANCED) {
            Box(Modifier.fillMaxWidth().consoleSearchAnchor(navController, Keys.AUTOMATION)) {
                AutomationMcpCard(daemonConnected = status.connected)
            }
            val effectiveQuota = status.maxVdCount.takeIf { it > 0 } ?: profileState.workingConfig.maxVdCount
            ConsoleEngineLowLevelCard(
                status = status,
                effectiveQuota = effectiveQuota,
                inputBlocked = inputBlocked,
                navController = navController,
            )
        }
        if (page == Page.MAINTENANCE) {
            SettingsLink(ChromeGlyph.CONSOLE, packText("ui.console_settings_tab.diagnostic_logs.b2ea84c8", "Diagnostic logs", "诊断日志", zh)) {
                navController.openSettingsLink(3, Keys.DIAGNOSTICS_LOGS)
            }
            ConsoleSessionMaintenanceCard(status = status, navController = navController, onStopEngine = onStopEngine)
        }
    }
}
