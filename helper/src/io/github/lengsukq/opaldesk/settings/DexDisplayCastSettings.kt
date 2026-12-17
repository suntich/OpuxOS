package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.settingSearchHighlight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.ui.GlobalDpiInput
import io.github.lengsukq.opaldesk.ui.isCurrentDpiSlot
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.ui.CastAudioQualitySetting
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.SettingsLink
import io.github.lengsukq.opaldesk.ui.CastBlackoutModeSetting
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.OpalText
import kotlin.math.roundToInt

@Composable
internal fun DexDisplayCastSettingsSection(bridge: BridgeClient, isZh: Boolean, onOpenLabs: () -> Unit) {
    val ctx = LocalContext.current
    val status by bridge.statusFlow.collectAsState()
    val remoteStatus by bridge.remoteStatusFlow.collectAsState()
    val profileState = ProfileConfigStore.stateFlow.collectAsState().value
    val activeSlot = profileState.activeSavedSlot
    val isLocalSlot = activeSlot.isLocalOnlySlot
    val projectionMode by AppPrefs.externalProjectionModeFlow.collectAsState()
    val native1To1 = !isLocalSlot && activeSlot.externalNative1To1
    val autoCustomRes = !isLocalSlot && activeSlot.autoCustomResolutionEnabled
    val slotCustomRes = activeSlot.effectiveCustomResolution
    val autoBlackout by AppPrefs.autoBlackoutOnCastFlow.collectAsState()
    val autoTrackpad by AppPrefs.autoShowPhoneTrackpadFlow.collectAsState()
    val castBitrateKbps by AppPrefs.castBitrateKbpsFlow.collectAsState()

    val curFps = if (status.connected) status.targetFps else profileState.workingConfig.targetFps
    val curDpiPct = if (status.connected) status.windowDpiScalePct else profileState.workingConfig.windowDpiScalePct
    val curGlobalDpi = if (status.connected) status.globalCustomDpi else profileState.workingConfig.globalCustomDpi

    DesktopScaleSettings(isZh)
    DexSettingsGroupCard(
        settingId = SettingId.DISPLAY,
        title = SettingId.DISPLAY.title(isZh),
        subtitle = when {
            !status.connected -> packText("ui.dex_display_cast_settings.engine_offline_frame_rate_and.4c66a9b7", "Engine offline. Frame rate and window scale are saved locally.", "引擎未连接，帧率和窗口缩放将保存在本机。", isZh)
            isZh -> "当前槽位 ${activeSlot.id + 1} · ${activeSlot.name} · 窗口缩放 $curDpiPct%"
            else -> "Slot ${activeSlot.id + 1} · ${activeSlot.name} · Window scale $curDpiPct%"
        },
    ) {
        OpalText(text = SettingId.FPS.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.FPS), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        io.github.lengsukq.opaldesk.ui.TargetFrameRatePicker(curFps, activeSlot.id) { fps ->
            bridge.updateDisplayPrefsAsync(fps, curDpiPct)
        }

        OpalText(text = SettingId.WINDOW_DPI.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_DPI), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        io.github.lengsukq.opaldesk.ui.OpalNumericControl(
            value = curDpiPct.toFloat(),
            range = io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MIN_DPI_SCALE_PERCENT.toFloat()..
                io.github.lengsukq.opaldesk.input.DisplayTuningBounds.MAX_DPI_SCALE_PERCENT.toFloat(),
            defaultValue = 100f, suffix = "%", step = 1f,
            onCommit = { bridge.updateDisplayPrefsAsync(curFps, it.roundToInt()) },
        )

        OpalText(text = SettingId.CUSTOM_DPI.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.CUSTOM_DPI), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_display_cast_settings.auto.cd2e755c", "Auto", "自动", isZh), packText("ui.dex_display_cast_settings.custom.85fd9c66", "Custom", "自定义", isZh)),
            selectedIndex = if (curGlobalDpi > 0) 1 else 0,
            onSelect = { idx ->
                if ((idx == 1) != (curGlobalDpi > 0) && profileState.isCurrentDpiSlot()) {
                    bridge.setGlobalCustomDpiAsync(ctx, if (idx == 0) 0 else 240)
                }
            },
        )
        if (curGlobalDpi > 0) GlobalDpiInput(curGlobalDpi, profileState) { bridge.setGlobalCustomDpiAsync(ctx, it) }

        OpalText(text = SettingId.CLARITY.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.CLARITY), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val supersampling = if (status.connected) status.windowSupersampleMode
            else profileState.workingConfig.displayPreferences.windowSupersampleMode ?: status.windowSupersampleMode
        val ssIdx = supersampling.coerceIn(BridgeProtocol.WindowSupersample.COMPAT, BridgeProtocol.WindowSupersample.NATIVE_1X)
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_display_cast_settings.compat.560feefc", "Compat", "兼容优先", isZh), packText("ui.dex_display_cast_settings.balanced.d6bad4b6", "Balanced", "均衡清晰", isZh), packText("ui.dex_display_cast_settings.native_1x.7233fe1b", "Native 1x", "原生 1:1", isZh)),
            selectedIndex = ssIdx,
            onSelect = { idx -> bridge.updateDisplayPrefsAsync(curFps, curDpiPct, idx) },
        )

    }

    DexSettingsGroupCard(
        settingId = SettingId.WIRED,
        title = SettingId.WIRED.title(isZh),
        subtitle = packText("ui.dex_display_cast_settings.display_mode_compatibility_rotation_.d1ad950c", "Display mode, compatibility, rotation and profile resolution", "显示模式、兼容性、旋转与当前槽位的分辨率", isZh),
    ) {
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_display_cast_settings.auto_external.362b32d2", "Auto External", "外接屏自动模式", isZh), packText("ui.dex_display_cast_settings.presentation.655cefa3", "Presentation", "独立演示模式", isZh)),
            selectedIndex = projectionMode.coerceIn(AppPrefs.PROJECTION_MODE_AUTO, AppPrefs.PROJECTION_MODE_PRESENTATION),
            onSelect = { AppPrefs.setExternalProjectionMode(ctx, it) },
        )
        Column(Modifier.settingSearchHighlight(SettingId.WIRED_COMPAT)) {
            io.github.lengsukq.opaldesk.ui.WiredStabilityCompatibilitySetting()
        }
        Column(Modifier.settingSearchHighlight(SettingId.WIRED_ROTATION), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            io.github.lengsukq.opaldesk.ui.WiredDisplayRotationOptions()
        }
        DexSettingsDivider()
        if (isLocalSlot) OpalText(
            packText("ui.dex_display_cast_settings.profile_1_uses_the_phone.881ecff9", "Profile 1 uses the phone display. Select profiles 2–5 in Desktop & Startup to change resolution.", "槽位 1 跟随本机主屏。如需修改下方分辨率，请在「桌面与启动」选择槽位 2–5。", isZh),
            fontSize = 12.sp, color = OpalPalette.TextSecondary,
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.NATIVE_OUTPUT),
            title = SettingId.NATIVE_OUTPUT.title(isZh),
            subtitle = if (isLocalSlot) "" else packText("ui.dex_display_cast_settings.saved_to_profile_arg1.9b6b5561", "Saved to profile {arg1}", "随槽位 {arg1} 保存", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(activeSlot.id + 1))),
            enabled = !isLocalSlot,
            checked = native1To1,
            onCheckedChange = { enabled ->
                if (!isLocalSlot) {
                    ProfileConfigStore.persistSlotResolutionConfig(
                        ctx = ctx,
                        slotId = activeSlot.id,
                        externalNative1To1 = enabled,
                    )
                }
            },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.AUTO_RESOLUTION),
            title = SettingId.AUTO_RESOLUTION.title(isZh),
            enabled = !isLocalSlot,
            subtitle = if (isLocalSlot) {
                packText("ui.dex_display_cast_settings.local_slot_keeps_device_native.547cecc9", "Local slot keeps device native", "本机桌面槽位不可覆写主屏", isZh)
            } else {
                packText("ui.dex_display_cast_settings.slot_arg1_arg2.e65e70ae", "Slot {arg1} · {arg2}", "槽位 {arg1} · {arg2}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(activeSlot.id + 1), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(slotCustomRes.displayText)))
            },
            checked = autoCustomRes,
            onCheckedChange = { enabled ->
                if (!isLocalSlot) {
                    val initSpec = if (enabled && activeSlot.customResolution == null) slotCustomRes else null
                    ProfileConfigStore.persistSlotResolutionConfig(
                        ctx = ctx,
                        slotId = activeSlot.id,
                        customResolution = initSpec,
                        autoCustomResolutionEnabled = enabled,
                    )
                }
            },
        )
    }

    DexSettingsGroupCard(
        settingId = SettingId.WIRELESS,
        title = SettingId.WIRELESS.title(isZh),
    ) {
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.WIFI),
            title = SettingId.WIFI.title(isZh),
            subtitle = remoteStatus.lanEndpoint,
            checked = remoteStatus.wifiEnabled,
            onCheckedChange = { enabled ->
                bridge.setWifiStreamEnabledAsync(enabled, bindScope = BridgeProtocol.TlsBindScope.ALL)
            },
        )
        OpalText(
            modifier = Modifier.settingSearchHighlight(SettingId.BITRATE),
            text = SettingId.BITRATE.title(isZh),
            fontSize = 12.5.sp,
            color = OpalPalette.TextSecondary,
        )
        val bitratePresets = AppPrefs.CAST_BITRATE_PRESETS_KBPS.toList()
        val bitrateIdx = bitratePresets.indexOf(castBitrateKbps).let { if (it >= 0) it else 0 }
        OpalSegmentedRow(
            options = bitratePresets.map { AppPrefs.formatCastBitrateLabel(it) },
            selectedIndex = bitrateIdx,
            onSelect = { idx -> AppPrefs.setCastBitrateKbps(ctx, bitratePresets[idx]) },
        )
        Column(Modifier.settingSearchHighlight(SettingId.CAST_AUDIO_QUALITY)) { CastAudioQualitySetting() }
        SettingsLink(ChromeGlyph.CONTROL_CENTER, stringResource(R.string.labs_link_to),
            stringResource(R.string.labs_av1), onClick = onOpenLabs)
    }

    DexSettingsGroupCard(
        settingId = SettingId.CAST_AUTOMATION,
        title = SettingId.CAST_AUTOMATION.title(isZh),
    ) {
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.BLACKOUT),
            title = SettingId.BLACKOUT.title(isZh),
            subtitle = "",
            checked = autoBlackout,
            onCheckedChange = { AppPrefs.setAutoBlackoutOnCast(ctx, it) },
        )
        Column(Modifier.settingSearchHighlight(SettingId.BLACKOUT_MODE)) { CastBlackoutModeSetting() }
        if (status.connected) {
            DexSettingsActionRow(
                settingId = SettingId.HOST_SCREEN_POWER,
                title = SettingId.HOST_SCREEN_POWER.title(isZh),
                subtitle = if (status.hostScreenOff) ctx.getString(io.github.lengsukq.opaldesk.hostScreenStateLabel(status)) else "",
                actionLabel = if (status.hostScreenOff) (packText("ui.dex_display_cast_settings.wake.7c664747", "Wake", "点亮", isZh)) else (packText("ui.dex_display_cast_settings.off.519a8e71", "Off", "息屏", isZh)),
                accent = if (status.hostScreenOff) OpalPalette.AccentEmerald else OpalPalette.AccentAmber,
                onClick = { io.github.lengsukq.opaldesk.ui.toggleHostScreenPowerWithToast(ctx, screenOn = status.hostScreenOff) },
            )
        }
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.TRACKPAD_AUTO),
            title = SettingId.TRACKPAD_AUTO.title(isZh),
            subtitle = "",
            checked = autoTrackpad,
            onCheckedChange = { AppPrefs.setAutoShowPhoneTrackpadEnabled(ctx, it) },
        )
    }
}
