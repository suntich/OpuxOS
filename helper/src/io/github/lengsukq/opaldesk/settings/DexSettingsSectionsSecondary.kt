package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.settingSearchHighlight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.ui.NotificationAccessControls
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.GlobalTarget
import io.github.lengsukq.opaldesk.ui.DexImeCatalog
import io.github.lengsukq.opaldesk.ui.DexImeOption
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.SettingsLink
import io.github.lengsukq.opaldesk.ui.observePeripheralRouting
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalStatusBadge
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.MediaSettingsControls
import io.github.lengsukq.opaldesk.ui.OpalText
import java.util.Locale

@Composable
internal fun DexAudioSettingsSection(isZh: Boolean) {
    DexSettingsGroupCard(
        settingId = SettingId.AUDIO_OUTPUT,
        title = SettingId.AUDIO_OUTPUT.title(isZh),
    ) {
        MediaSettingsControls()
    }

    // 2. Media Control & Notification Listener Permission
    DexSettingsGroupCard(
        settingId = SettingId.NOTIFICATION_ACCESS,
        title = SettingId.NOTIFICATION_ACCESS.title(isZh),
    ) {
        NotificationAccessControls(showTitle = false)
    }
}

@Composable
internal fun DexInputImeSettingsSection(
    bridge: BridgeClient,
    isZh: Boolean,
    onOpenKeyBindings: () -> Unit,
    onOpenExperiment: (SettingId) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val imeState by bridge.imeStateFlow.collectAsState()
    val inputBindings by bridge.inputBindingsFlow.collectAsState()
    val dexImeDisplayMode by AppPrefs.dexImeDisplayModeFlow.collectAsState()
    val lockedImeId by AppPrefs.dexLockedImeIdFlow.collectAsState()
    val muteHostOnCast by AppPrefs.muteHostImeOnCastFlow.collectAsState()
    val hardKbdMode by AppPrefs.hardKbdSoftImeModeFlow.collectAsState()
    val autoBridgeOnCast by AppPrefs.autoBridgeImeOnCastFlow.collectAsState()
    val trackpadSensitivity by AppPrefs.trackpadSensitivityFlow.collectAsState()
    val mouseTarget by AppPrefs.mouseTargetFlow.collectAsState()
    val globalShortcuts by AppPrefs.globalShortcutsEnabledFlow.collectAsState()

    var localImes by remember { mutableStateOf<List<DexImeOption>>(emptyList()) }
    LaunchedEffect(Unit) {
        localImes = DexImeCatalog.loadLocalEnabledImes(ctx)
        bridge.refreshDexImeStateAsync()
    }
    val imeOptions = remember(localImes, imeState.enabledImeIds, lockedImeId, imeState.currentImeId) {
        DexImeCatalog.mergeOptions(
            localOptions = localImes,
            daemonEnabledIds = imeState.enabledImeIds,
            lockedImeId = lockedImeId,
            currentSystemImeId = imeState.currentImeId,
        )
    }

    DexSettingsGroupCard(
        settingId = SettingId.IME,
        title = SettingId.IME.title(isZh),
    ) {
        OpalText(
            modifier = Modifier.settingSearchHighlight(SettingId.IME_LOCATION),
            text = SettingId.IME_LOCATION.title(isZh),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = OpalPalette.TextPrimary,
        )
        OpalSegmentedRow(
            options = if (isZh) {
                listOf(
                    DexImeCatalog.displayModeTitle(BridgeProtocol.DexImeDisplayMode.AUTO),
                    DexImeCatalog.displayModeTitle(BridgeProtocol.DexImeDisplayMode.ALWAYS_LOCAL),
                    DexImeCatalog.displayModeTitle(BridgeProtocol.DexImeDisplayMode.FALLBACK_HOST),
                )
            } else {
                listOf("Auto", "In Window", "Phone Screen")
            },
            selectedIndex = dexImeDisplayMode.coerceIn(
                BridgeProtocol.DexImeDisplayMode.AUTO,
                BridgeProtocol.DexImeDisplayMode.FALLBACK_HOST,
            ),
            onSelect = { nextMode ->
                bridge.setDexImeConfigAsync(
                    ctx = ctx,
                    displayMode = nextMode,
                    lockedImeId = lockedImeId,
                    muteHostOnCast = muteHostOnCast,
                    showWithHardKbd = hardKbdMode,
                    autoBridgeImeOnCast = autoBridgeOnCast,
                )
            },
        )
        OpalText(
            text = if (isZh) {
                DexImeCatalog.displayModeDescription(dexImeDisplayMode)
            } else {
                when (dexImeDisplayMode) {
                    BridgeProtocol.DexImeDisplayMode.ALWAYS_LOCAL ->
                        "Always render the system IME natively inside app windows on local DeX and external displays"
                    BridgeProtocol.DexImeDisplayMode.FALLBACK_HOST ->
                        "Always route soft keyboards back to the phone screen (ideal for phone trackpad typing)"
                    else ->
                        "Auto: native in-window IME on external displays & physical keyboards, full-width phone IME on local touch, receiver IME on cast"
                }
            },
            fontSize = 11.5.sp,
            color = OpalPalette.TextSecondary,
        )
        DexSettingsDivider()
        OpalText(SettingId.LOCKED_IME.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.LOCKED_IME),
            fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        val firstChoices = imeOptions.take(3)
        val selected = imeOptions.find { it.id == lockedImeId }
        val visible = if (selected != null && selected !in firstChoices) firstChoices.take(2) + selected else firstChoices
        val displayChoices = listOf("" to (packText("ui.dex_settings_sections_secondary.auto.fbf0882e", "Auto", "自动（推荐）", isZh))) +
            visible.map { it.id to it.label }
        val selectedImeIdx = displayChoices.indexOfFirst { it.first == lockedImeId }.let { if (it >= 0) it else 0 }
        OpalSegmentedRow(
            options = displayChoices.map { it.second.take(8) },
            selectedIndex = selectedImeIdx,
            onSelect = { idx ->
                bridge.setDexImeConfigAsync(
                    ctx = ctx,
                    displayMode = dexImeDisplayMode,
                    lockedImeId = displayChoices[idx].first,
                    muteHostOnCast = muteHostOnCast,
                    showWithHardKbd = hardKbdMode,
                    autoBridgeImeOnCast = autoBridgeOnCast,
                )
            },
        )
    }

    DexSettingsGroupCard(
        settingId = SettingId.PERIPHERALS,
        title = SettingId.PERIPHERALS.title(isZh),
    ) {
        DexSettingsActionRow(
            settingId = SettingId.KEY_BINDINGS,
            title = SettingId.KEY_BINDINGS.title(isZh),
            subtitle = packText("ui.dex_settings_sections_secondary.arg1_rules.049ed489", "{arg1} rules", "{arg1} 条规则", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(inputBindings.size))),
            actionLabel = packText("ui.dex_settings_sections_secondary.edit.9ecefb29", "Edit", "编辑", isZh),
            filled = true,
            onClick = {
                onDismiss()
                onOpenKeyBindings()
            },
        )
        DexSettingsDivider()
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.SHORTCUTS),
            title = SettingId.SHORTCUTS.title(isZh),
            subtitle = "",
            checked = globalShortcuts,
            onCheckedChange = { AppPrefs.setGlobalShortcutsEnabled(ctx, it) },
        )
    }

    DexSettingsGroupCard(settingId = SettingId.POINTER, title = SettingId.POINTER.title(isZh)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(text = SettingId.TRACKPAD_SPEED.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.TRACKPAD_SPEED), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            OpalStatusBadge(label = String.format(Locale.US, "%.2fx", trackpadSensitivity), color = OpalPalette.AccentAmber)
        }
        io.github.lengsukq.opaldesk.ui.OpalNumericControl(
            value = trackpadSensitivity, range = AppPrefs.MIN_TRACKPAD_SENSITIVITY..AppPrefs.MAX_TRACKPAD_SENSITIVITY,
            defaultValue = AppPrefs.DEFAULT_TRACKPAD_SENSITIVITY, suffix = "×", decimals = 2,
            onCommit = { AppPrefs.setTrackpadSensitivity(ctx, it) },
        )
        DexSettingsDivider()
        io.github.lengsukq.opaldesk.ui.MousePointerSettings()
        DexSettingsDivider()
        OpalText(text = SettingId.MOUSE_TARGET.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.MOUSE_TARGET), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_settings_sections_secondary.host_screen.c82c9a4a", "Host Screen", "手机本机屏", isZh), packText("ui.dex_settings_sections_secondary.external_dex.cb1862bb", "External DeX", "外接 DeX 屏", isZh)),
            selectedIndex = mouseTarget.coerceIn(AppPrefs.MOUSE_TARGET_LOCAL, AppPrefs.MOUSE_TARGET_EXTERNAL),
            onSelect = { mode ->
                AppPrefs.setMouseTarget(ctx, mode)
                val session = io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge.sessionFlow.value
                if (session.isPhysicalActive && !session.isRemoteCastDisplay && !session.isWirelessDisplay) {
                    io.github.lengsukq.opaldesk.external.ExternalInputRescue.clear()
                    io.github.lengsukq.opaldesk.BridgeClient.setMouseTargetAsync(mode, session.displayId)
                }
            },
        )
    }

    val desktopTheme by androidx.compose.runtime.remember(ctx) { io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs.observe(ctx) }.collectAsState()
    DexSettingsGroupCard(settingId = SettingId.TOUCH_GESTURES, title = SettingId.TOUCH_GESTURES.title(isZh),
        subtitle = packText("ui.dex_settings_sections_secondary.works_on_empty_desktop_space.412fc5af", "Works on empty desktop space without intercepting app gestures", "仅在桌面空白区域生效，不拦截应用内手势", isZh)) {
        OpalSwitchRow(modifier = Modifier.settingSearchHighlight(SettingId.MULTI_TOUCH), title = SettingId.MULTI_TOUCH.title(isZh),
            subtitle = packText("ui.dex_settings_sections_secondary.three_fingers_up_for_overview.f8137415", "Three fingers: up for overview, sideways for stages, pinch for desktop", "三指上滑：调度中心 · 左右滑：切换任务组 · 捏合：显示桌面", isZh),
            checked = desktopTheme.desktopGestures,
            onCheckedChange = { enabled -> io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs.update(ctx) { it.copy(desktopGestures = enabled) } })
        DexSettingsDivider()
        SettingsLink(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.labs_link_to),
            stringResource(R.string.labs_gestures)) { onOpenExperiment(SettingId.EXTERNAL_GESTURES) }
    }

    DexSettingsGroupCard(settingId = SettingId.EXTERNAL_INPUT, title = SettingId.EXTERNAL_INPUT.title(isZh)) {
        val daemonStatus by bridge.statusFlow.collectAsState()
        val betaPeripheral = observePeripheralRouting(daemonStatus.connected)
        GlobalPeripheralBindingRow(betaPeripheral, daemonStatus.connected, isZh)
        SettingsLink(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.labs_link_to),
            stringResource(R.string.labs_peripheral)) { onOpenExperiment(SettingId.PERIPHERAL_ROUTING) }
        var showInputDiagnostics by remember { mutableStateOf(false) }
        DexSettingsActionRow(
            settingId = SettingId.PERIPHERAL_DIAG,
            title = SettingId.PERIPHERAL_DIAG.title(isZh),
            subtitle = packText("ui.dex_settings_sections_secondary.device_id_android_source_display.ef1b71eb", "Device · ID · Android source · Display · Binding state", "设备 · ID · 系统输入源 · 关联显示器 · 绑定状态", isZh),
            actionLabel = if (showInputDiagnostics) (packText("ui.dex_settings_sections_secondary.hide.d736426f", "Hide", "收起", isZh)) else (packText("ui.dex_settings_sections_secondary.view.7fb98776", "View", "查看", isZh)),
            filled = false,
            onClick = {
                showInputDiagnostics = !showInputDiagnostics
                if (showInputDiagnostics) io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.refreshStatus(includeDiagnostics = true)
            },
        )
        if (showInputDiagnostics) {
            LaunchedEffect(daemonStatus.connected) {
                while (daemonStatus.connected) {
                    io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.refreshStatus(includeDiagnostics = true)
                    kotlinx.coroutines.delay(2000L)
                }
            }
            OpalText(text = betaPeripheral.diagnostics.trim().ifEmpty {
                packText("ui.dex_settings_sections_secondary.no_readable_external_peripherals.2967daa4", "No readable external peripherals", "暂无可读取的外接设备", isZh)
            }, fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
            OpalText(text = packText("ui.dex_settings_sections_secondary.if_another_display_engine_covers.a6dc30f8", "If another display engine covers the external screen, stop it before rescanning.", "若外接屏被其他显示引擎遮挡，请先关闭其他引擎，再重新扫描外接显示器。", isZh), fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
            DexSettingsActionRow(
                title = packText("ui.dex_settings_sections_secondary.rescan_external_display.5f97e0ac", "Rescan External Display", "重新扫描外接屏", isZh),
                subtitle = packText("ui.dex_settings_sections_secondary.does_not_seize_other_apps.9255a460", "Does not seize other apps' render layers", "不抢占其他应用渲染层", isZh),
                actionLabel = packText("ui.dex_settings_sections_secondary.rescan.b89e622d", "Rescan", "扫描", isZh),
                filled = false,
                onClick = { io.github.lengsukq.opaldesk.BridgeService.requestExternalDisplayRescan(0L) },
            )
        }
    }

    InputCompatibilitySettings(bridge, isZh)
}

@Composable
private fun InputCompatibilitySettings(bridge: BridgeClient, isZh: Boolean) {
    val status by bridge.statusFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val working = profileState.workingConfig
    DexSettingsGroupCard(
        settingId = SettingId.INPUT_COMPAT, title = SettingId.INPUT_COMPAT.title(isZh),
        subtitle = packText("ui.dex_settings_sections_secondary.mouse_emulation_system_passthrough_a.a79d8af2", "Mouse emulation, system passthrough and UHID", "鼠标触摸模拟、系统直通与 UHID", isZh),
    ) {
        val strictSystem = (if (status.connected) status.inputBackendMode else working.inputBackendMode) == BridgeProtocol.InputBackend.SYSTEM
        OpalText(text = SettingId.MOUSE_INPUT.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.MOUSE_INPUT), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_settings_sections_secondary.native_mouse.6a87b320", "Native Mouse", "原生鼠标", isZh), packText("ui.dex_settings_sections_secondary.touch_compatibility.b2ad49cf", "Touch Compatibility", "触摸兼容", isZh)),
            selectedIndex = if (!strictSystem && status.mouseTouchCompatibility) 1 else 0,
            disabledIndices = if (status.connected && !status.restartRequired && !strictSystem) emptySet() else setOf(0, 1),
            onSelect = { bridge.updateMouseTouchCompatibilityAsync(it == 1) },
        )
        OpalText(text = if (strictSystem) {
            packText("ui.dex_settings_sections_secondary.system_passthrough_disables_touch_em.97847cc8", "System passthrough disables touch emulation for real mice; Auto restores your preference.", "系统直通不对真实鼠标启用触摸模拟；切回智能自动可恢复原配置。", isZh)
        } else packText("ui.dex_settings_sections_secondary.native_mouse_button_events_by.f9fca1c9", "Native mouse button events by default; switch to touch emulation for specific apps. UHID keeps its compatibility behavior.", "默认保留真实鼠标按键事件；特殊应用可切换为左键模拟触摸。UHID 保留原有兼容行为。", isZh),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        OpalText(text = SettingId.INPUT_BACKEND.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.INPUT_BACKEND), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val backendIdx = when (if (status.connected) status.inputBackendMode else working.inputBackendMode) {
            BridgeProtocol.InputBackend.SYSTEM -> 1
            BridgeProtocol.InputBackend.UHID -> 2
            else -> 0
        }
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_settings_sections_secondary.auto.fbf0882e", "Auto", "智能自动", isZh), packText("ui.dex_settings_sections_secondary.system.d5287588", "System", "系统直通", isZh), packText("ui.dex_settings_sections_secondary.uhid.9d371e7b", "UHID", "UHID 虚拟外设", isZh)),
            selectedIndex = backendIdx,
            onSelect = { idx ->
                val mode = when (idx) {
                    1 -> BridgeProtocol.InputBackend.SYSTEM
                    2 -> BridgeProtocol.InputBackend.UHID
                    else -> BridgeProtocol.InputBackend.AUTO
                }
                ProfileConfigStore.setWorkingInputBackendMode(mode)
                bridge.updateCompositorConfigAsync(inputBackendMode = mode)
            },
        )
        OpalText(text = packText("ui.dex_settings_sections_secondary.system_preserves_original_input_with.f2eacb6b", "System preserves original input without automatic UHID fallback. If injection is blocked or native events are unavailable, switch to Auto or UHID.", "系统直通优先保留原生输入事件，不自动回退 UHID；若系统拒绝注入或原生事件不可用，请切回智能自动或 UHID。", isZh),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
internal fun DexSystemDiagSettingsSection(
    bridge: BridgeClient,
    isZh: Boolean,
    onOpenFaq: () -> Unit,
    onUploadLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val status by bridge.statusFlow.collectAsState()
    var autoShizuku by remember { mutableStateOf(AppPrefs.isAutoShizukuEnabled(ctx)) }
    var autoRoot by remember { mutableStateOf(AppPrefs.isAutoRootEnabled(ctx)) }

    // 1. Shizuku / Daemon Runtime Status
    DexSettingsGroupCard(
        settingId = SettingId.ENGINE,
        title = SettingId.ENGINE.title(isZh),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalStatusBadge(
                label = if (status.connected) {
                    packText("ui.dex_settings_sections_secondary.engine_running.41a5b562", "Engine Running", "引擎运行中", isZh)
                } else {
                    packText("ui.dex_settings_sections_secondary.daemon_offline.7cfc3c80", "Daemon Offline", "守护进程离线", isZh)
                },
                color = if (status.connected) OpalPalette.AccentEmerald else OpalPalette.AccentAmber,
            )
            OpalButton(
                label = packText("ui.dex_settings_sections_secondary.refresh.6743c9a0", "Refresh", "刷新", isZh),
                compact = true,
                filled = false,
                accent = OpalPalette.AccentCyan,
                onClick = {
                    Thread({
                        bridge.refreshStatus()
                        bridge.refreshRemoteStatus()
                    }, "DexSettingsStatusRefresh").start()
                },
            )
        }
        OpalText(text = status.privilegeSummary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
        OpalText(
            text = if (status.connected) {
                val base = "${status.canvasWidth}×${status.canvasHeight} · ${status.canvasDpi}dpi · VD ${status.activeVdCount}/${status.maxVdCount}"
                "$base · ${status.injectBackendLabel}"
            } else {
                packText("ui.dex_settings_sections_secondary.activate_engine_from_console.7b663baa", "Activate engine from Console", "请前往控制台激活引擎", isZh)
            },
            fontSize = 11.5.sp,
            color = OpalPalette.TextSecondary,
        )
        DexSettingsDivider()
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.SHIZUKU),
            title = SettingId.SHIZUKU.title(isZh),
            subtitle = "",
            checked = autoShizuku,
            onCheckedChange = { enabled ->
                autoShizuku = enabled
                AppPrefs.setAutoShizukuEnabled(ctx, enabled)
            },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ROOT),
            title = SettingId.ROOT.title(isZh),
            subtitle = "",
            checked = autoRoot,
            onCheckedChange = { enabled ->
                autoRoot = enabled
                AppPrefs.setAutoRootEnabled(ctx, enabled)
            },
        )
    }

    // Keep the negotiated protocol with engine diagnostics; application details live under About.
    DexSettingsGroupCard(
        settingId = SettingId.DIAGNOSTICS,
        title = SettingId.DIAGNOSTICS.title(isZh),
    ) {
        DexSettingsActionRow(
            settingId = SettingId.LOGS,
            title = SettingId.LOGS.title(isZh),
            subtitle = "",
            actionLabel = packText("ui.dex_settings_sections_secondary.upload.807c8d93", "Upload", "上传", isZh),
            filled = true,
            accent = OpalPalette.AccentBlue,
            onClick = {
                onDismiss()
                onUploadLogs()
            },
        )
        DexSettingsDivider()
        DexSettingsActionRow(
            settingId = SettingId.FAQ,
            title = SettingId.FAQ.title(isZh),
            subtitle = "",
            actionLabel = packText("ui.dex_settings_sections_secondary.open.8d5d2b7a", "Open", "查看", isZh),
            accent = OpalPalette.AccentEmerald,
            onClick = {
                onDismiss()
                onOpenFaq()
            },
        )
        DexSettingsDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(text = SettingId.PROTOCOL.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.PROTOCOL), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            OpalStatusBadge(label = "v${status.protocolVersion.takeIf { it > 0 } ?: BridgeProtocol.PROTOCOL_VERSION}", color = OpalPalette.AccentCyan)
        }
    }
}

@Composable
private fun GlobalPeripheralBindingRow(
    state: BetaPeripheralLockClient.State,
    connected: Boolean,
    zh: Boolean,
) {
    val explanation = when {
        state.recovery > 0 -> if (zh) "有外设尚未确认恢复，建议重新连接外设或重启引擎。" else "Restoration is unverified. Reconnect the device or restart the engine."
        state.failed -> packText("ui.dex_settings_sections_secondary.could_not_change_bindings_check.371f3db3", "Could not change bindings. Check engine version and system support.", "无法切换绑定，请检查引擎版本和系统支持。", zh)
        !connected -> packText("ui.dex_settings_sections_secondary.connect_the_engine_to_use.b0fe39ad", "Connect the engine to use this on a wired desktop.", "连接引擎后可使用，仅适用于有线外接桌面。", zh)
        !state.globalSupported -> packText("ui.dex_settings_sections_secondary.reactivate_opaldesk_to_update_the.2f6ca6b1", "Reactivate OpalDesk to update the engine.", "当前引擎不支持，请重新激活以更新引擎。", zh)
        state.enabled && !state.global -> packText("ui.dex_settings_sections_secondary.turn_off_native_peripheral_routing.e9e694db", "Turn off Native Peripheral Routing in Labs first.", "请先在实验室关闭原生外设路由。", zh)
        state.global && state.transitioning > 0 -> packText("ui.dex_settings_sections_secondary.switching_arg1_verified.68cf58e5", "Switching · {arg1} verified", "正在切换 · 已验证 {arg1} 个", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound)))
        state.global && state.globalTarget == GlobalTarget.WAITING -> packText("ui.dex_settings_sections_secondary.waiting_for_a_wired_desktop.d05fe1e8", "Waiting for a wired desktop. Exiting the desktop releases bindings.", "等待有线外接桌面；退出桌面后自动解除绑定。", zh)
        state.global && state.globalTarget == GlobalTarget.SYSTEM_CONFLICT -> packText("ui.dex_settings_sections_secondary.arg1_verified_some_devices_are.b63a7e9f", "{arg1} verified · Some devices are unverified or already bound", "已验证 {arg1} 个 · 有外设无法验证或已由系统绑定", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound)))
        state.global && state.globalTarget == GlobalTarget.UNSUPPORTED_DISPLAY -> packText("ui.dex_settings_sections_secondary.could_not_verify_the_physical.12f3a1c3", "Could not verify the physical display. No binding was applied.", "当前外接屏无法验证物理身份，未应用绑定。", zh)
        state.global && state.unsupported > 0 -> packText("ui.dex_settings_sections_secondary.arg1_verified_arg2_failed_or.65b2a26b", "{arg1} verified · {arg2} failed or retrying", "已验证 {arg1} 个 · {arg2} 个失败或重试中", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(state.unsupported)))
        state.global -> packText("ui.dex_settings_sections_secondary.arg1_verified_peripheral_bindings.dec4700f", "{arg1} verified peripheral bindings", "已验证绑定 {arg1} 个外设", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(state.bound)))
        else -> packText("ui.dex_settings_sections_secondary.routes_supported_external_keyboards_.e5e1970f", "Routes supported external keyboards, pointers, touch, and pens to the wired desktop. Releases on exit. System shortcuts and gamepads are unchanged.", "将支持的外接键鼠、触控和笔切到有线桌面。关闭或退出时解除；不接管系统快捷键，手柄保持原路由。", zh)
    }
    OpalSwitchRow(
        modifier = Modifier.settingSearchHighlight(SettingId.GLOBAL_PERIPHERAL_BINDING),
        title = SettingId.GLOBAL_PERIPHERAL_BINDING.title(zh),
        subtitle = explanation,
        checked = state.global,
        enabled = connected && state.globalSupported && !state.pending && (!state.enabled || state.global),
        onCheckedChange = { BetaPeripheralLockClient.setEnabled(it, global = true) },
    )
}
