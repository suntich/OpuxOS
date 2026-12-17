package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.settingSearchHighlight
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.compositor.WorkspaceUiState
import io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy
import io.github.lengsukq.opaldesk.ui.OpalNumericControl
import io.github.lengsukq.opaldesk.external.SlotResolutionPolicy
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.prefs.DockSizePreset
import io.github.lengsukq.opaldesk.ui.LanguagePriorityPanel
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalStatusBadge
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.observeDesktopStartupModeLock
import io.github.lengsukq.opaldesk.ui.desktopStartupModeLockHint
import io.github.lengsukq.opaldesk.ui.hostWorkspaceModeLabel
import io.github.lengsukq.opaldesk.ui.OpalText
import kotlin.math.roundToInt

@Composable
internal fun DexAppearanceSettingsSection(
    bridge: BridgeClient,
    uiState: WorkspaceUiState,
    isZh: Boolean,
    onOpenWidgetStore: () -> Unit,
    onToggleWidgetEdit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val languagePref by AppPrefs.languagePrefFlow.collectAsState()
    val autoEnterDex by AppPrefs.autoEnterDexFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val scene by bridge.sceneFlow.collectAsState()

    DexSettingsGroupCard(
        settingId = SettingId.PROFILE_SLOTS,
        title = SettingId.PROFILE_SLOTS.title(isZh),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            profileState.slots.forEach { slot ->
                val active = slot.id == profileState.activeSlotId
                DexSettingsInlineChip(
                    label = "${slot.id + 1}",
                    selected = active,
                    onClick = {
                        bridge.switchProfileSlotAndApplyDisplayAsync(ctx, slot.id) { loaded ->
                            Toast.makeText(
                                ctx,
                                packText("ui.dex_settings_sections_primary.switched_to_slot_arg1_arg2.702b846e", "Switched to Slot {arg1} · {arg2}", "已切换到槽位 {arg1} · {arg2}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(loaded.id + 1), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(loaded.name))),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        val activeSlot = profileState.activeSavedSlot
        val slotResBadge = SlotResolutionPolicy.formatSlotResolutionBadge(activeSlot, isZh, compact = true)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OpalText(
                    text = packText("ui.dex_settings_sections_primary.active_slot_arg1_arg2.5a643ddc", "Active Slot: {arg1} · {arg2}", "当前槽位：{arg1} · {arg2}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(activeSlot.id + 1), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(activeSlot.name))),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                OpalText(
                    text = if (profileState.hasUnsavedChanges) {
                        packText("ui.dex_settings_sections_primary.arg1_unsaved_live_tweaks.21dcea0f", "{arg1} · Unsaved live tweaks", "{arg1} · 有未保存的实时调整", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(slotResBadge)))
                    } else {
                        packText("ui.dex_settings_sections_primary.arg1_arg2_saved_windows.f20f1a7f", "{arg1} · {arg2} saved windows", "{arg1} · 已保存 {arg2} 个窗口布局", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(slotResBadge), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(activeSlot.savedLayout.size)))
                    },
                    fontSize = 11.5.sp,
                    color = if (profileState.hasUnsavedChanges) OpalPalette.AccentAmber else OpalPalette.TextSecondary,
                )
            }
            OpalButton(
                label = packText("ui.dex_settings_sections_primary.save_slot.479b3037", "Save Slot", "保存到当前槽位", isZh),
                compact = true,
                filled = profileState.hasUnsavedChanges,
                enabled = !uiState.stage.busy,
                onClick = {
                    val mode = io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode.valueOf(uiState.workMode.name)
                    val settled = uiState.memory.settled() &&
                        io.github.lengsukq.opaldesk.compositor.WorkspaceSnapshotPolicy.stable(scene, mode)
                    val desktop = scene.takeIf {
                        settled && !uiState.stageRequested && !uiState.multitaskRequested && it.windows.isNotEmpty()
                    }
                    val stage = if (settled) io.github.lengsukq.opaldesk.compositor.captureStageSlot(uiState, scene, ctx) else null
                    ProfileConfigStore.saveWorkingToSlot(
                        ctx = ctx,
                        targetSlotId = profileState.activeSlotId,
                        scene = desktop,
                        saveCurrentLayout = desktop != null || stage != null,
                        stageSnapshot = stage,
                        workspaceMode = mode,
                    )
                    Toast.makeText(
                        ctx,
                        packText("ui.dex_settings_sections_primary.saved_to_slot_arg1.d7a4ba74", "Saved to Slot {arg1}", "已保存到槽位 {arg1}", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(profileState.activeSlotId + 1))),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
        OpalText(SettingId.STARTUP_MODE.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.STARTUP_MODE),
            fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val modeLock = observeDesktopStartupModeLock()
        if (modeLock.locked) {
            OpalText(hostWorkspaceModeLabel(activeSlot.startupMode), fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold)
            OpalText(desktopStartupModeLockHint(modeLock), fontSize = 11.sp, color = OpalPalette.TextSecondary)
        } else {
            val modes = io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode.entries
            OpalSegmentedRow(
                options = modes.map { hostWorkspaceModeLabel(it) },
                selectedIndex = modes.indexOf(activeSlot.startupMode).coerceAtLeast(0),
                onSelect = { index -> modes.getOrNull(index)?.let {
                    ProfileConfigStore.persistSlotStartupMode(ctx, activeSlot.id, it)
                } },
            )
        }
        io.github.lengsukq.opaldesk.ui.WorkspaceMemoryButton(
            slot = activeSlot,
            initialMode = io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode.valueOf(uiState.workMode.name),
            modifier = Modifier.settingSearchHighlight(SettingId.AUTO_RESTORE),
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.KEEP_LAYOUT),
            title = SettingId.KEEP_LAYOUT.title(isZh),
            subtitle = packText("ui.dex_settings_sections_primary.save_this_profile_s_layout.cb86d3de", "Save this profile’s layout. Individual app size and position are remembered separately.", "当前槽位的整套布局；单个窗口的位置和大小会自动记忆。", isZh),
            checked = profileState.workingConfig.keepLayoutOnExit,
            onCheckedChange = { ProfileConfigStore.setWorkingKeepLayoutOnExit(it) },
        )
    }
    DexSettingsGroupCard(
        title = packText("ui.dex_settings_sections_primary.automatic_startup.e76f4faf", "Automatic startup", "自动启动与匹配", isZh),
        subtitle = packText("ui.dex_settings_sections_primary.shared_across_profiles.aea8b867", "Shared across profiles", "所有槽位共用", isZh),
    ) {
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.AUTO_MATCH),
            title = SettingId.AUTO_MATCH.title(isZh),
            subtitle = "",
            checked = profileState.autoMatchTargetSlot,
            onCheckedChange = { ProfileConfigStore.setAutoMatchTargetSlot(ctx, it) },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.AUTO_DEX),
            title = stringResource(R.string.settings_auto_dex_title),
            subtitle = stringResource(R.string.settings_auto_dex_sub),
            checked = autoEnterDex,
            onCheckedChange = { AppPrefs.setAutoEnterDexEnabled(ctx, it) },
        )
    }

    val canEdit = !uiState.stageRequested && !uiState.multitaskRequested
    DexSettingsGroupCard(
        settingId = SettingId.WIDGETS,
        title = SettingId.WIDGETS.title(isZh),
        subtitle = if (canEdit) "" else packText("ui.dex_settings_sections_primary.switch_to_dex_desktop_to.ba07d912", "Switch to DeX desktop to edit widgets.", "切回 DeX 桌面后可编辑桌面小组件。", isZh),
    ) {
        DexSettingsActionRow(
            settingId = SettingId.WIDGET_STORE,
            title = SettingId.WIDGET_STORE.title(isZh),
            subtitle = "",
            enabled = !uiState.stageRequested,
            actionLabel = packText("ui.dex_settings_sections_primary.open.b86f2d31", "Open", "打开", isZh),
            filled = true,
            onClick = {
                onDismiss()
                onOpenWidgetStore()
            },
        )
        DexSettingsDivider()
        DexSettingsActionRow(
            settingId = SettingId.EDIT_DESKTOP,
            title = SettingId.EDIT_DESKTOP.title(isZh),
            subtitle = "",
            enabled = canEdit || uiState.isWidgetEditMode,
            actionLabel = if (uiState.isWidgetEditMode) {
                packText("ui.dex_settings_sections_primary.done.4275f673", "Done", "退出编辑", isZh)
            } else {
                packText("ui.dex_settings_sections_primary.edit.cab78042", "Edit", "开始编辑", isZh)
            },
            accent = if (uiState.isWidgetEditMode) OpalPalette.AccentEmerald else OpalPalette.AccentCyan,
            onClick = {
                onDismiss()
                onToggleWidgetEdit()
            },
        )
    }

    DesktopAppSettings(isZh)

    DexSettingsGroupCard(
        settingId = SettingId.LANGUAGE,
        title = SettingId.LANGUAGE.title(isZh),
    ) {
        LanguagePriorityPanel(isZh)
    }
}

@Composable
private fun DesktopAppSettings(isZh: Boolean) {
    val ctx = LocalContext.current
    val sortByUsage by AppPrefs.sortAppsByUsageFlow.collectAsState()
    val showGuideIcon by AppPrefs.showDesktopGuideIconFlow.collectAsState()
    val showDexSettingsIcon by AppPrefs.showDesktopDexSettingsIconFlow.collectAsState()
    DexSettingsGroupCard(
        settingId = SettingId.MAINTENANCE,
        title = SettingId.MAINTENANCE.title(isZh),
    ) {
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.SORT_APPS),
            title = SettingId.SORT_APPS.title(isZh),
            subtitle = "",
            checked = sortByUsage,
            onCheckedChange = { AppPrefs.setSortAppsByUsage(ctx, it) },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.GUIDE_ICON),
            title = SettingId.GUIDE_ICON.title(isZh),
            subtitle = "",
            checked = showGuideIcon,
            onCheckedChange = { AppPrefs.setDesktopGuideIconVisible(ctx, it) },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.SETTINGS_ICON),
            title = stringResource(R.string.settings_dex_settings_icon_title),
            subtitle = stringResource(R.string.settings_dex_settings_icon_sub),
            checked = showDexSettingsIcon,
            onCheckedChange = { AppPrefs.setDesktopDexSettingsIconVisible(ctx, it) },
        )
    }
}

@Composable
internal fun DexDockSettingsSection(uiState: WorkspaceUiState, isZh: Boolean) {
    val ctx = LocalContext.current
    val config by DockCustomizationStore.observe(ctx).collectAsState()
    val dockVisible by AppPrefs.dockVisibleFlow.collectAsState()
    val topBarVisible by AppPrefs.topBarVisibleFlow.collectAsState()
    val canChangePosition = DockCustomizationStore.canChangePosition(dockVisible, config.orbMode)
    val effectivePos = DockCustomizationStore.resolveEffectivePosition(config.position, config.orbMode, topBarVisible)
    val disabledPositionIndices = when {
        !canChangePosition -> DockPosition.entries.indices.toSet()
        topBarVisible -> setOf(DockPosition.entries.indexOf(DockPosition.TOP))
        else -> emptySet()
    }

    DexSettingsGroupCard(
        settingId = SettingId.DOCK_POSITION,
        title = SettingId.DOCK_POSITION.title(isZh),
        subtitle = when {
            uiState.stageRequested -> packText("ui.dex_settings_sections_primary.stage_manager_overrides_bar_visibili.ae108846", "Stage Manager overrides bar visibility. See Stage Manager layout in Windows & Multitasking.", "台前调度可单独控制顶栏与 Dock，见「窗口与多任务」中的台前调度布局。", isZh)
            uiState.multitaskRequested -> packText("ui.dex_settings_sections_primary.multitasking_hides_the_dock_these.3d6b9c01", "Multitasking hides the Dock. These changes apply to the DeX desktop.", "多任务模式不显示 Dock。这里调整的是 DeX 桌面。", isZh)
            else -> packText("ui.dex_settings_sections_primary.shared_across_profiles.aea8b867", "Shared across profiles", "所有槽位共用", isZh)
        },
    ) {
        OpalSwitchRow(
            title = SettingId.TOP_VISIBLE.title(isZh), subtitle = "", checked = topBarVisible,
            modifier = Modifier.settingSearchHighlight(SettingId.TOP_VISIBLE),
            onCheckedChange = { io.github.lengsukq.opaldesk.compositor.TopMenuBarPolicy.toggleTopBarVisible(ctx, it) },
        )
        OpalSwitchRow(
            title = SettingId.DOCK_VISIBLE.title(isZh), subtitle = "", checked = dockVisible,
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_VISIBLE),
            onCheckedChange = { AppPrefs.setDockVisible(ctx, it) },
        )
        DexSettingsDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                modifier = Modifier.settingSearchHighlight(SettingId.DOCK_EDGE),
                text = SettingId.DOCK_EDGE.title(isZh),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (canChangePosition) OpalPalette.TextSecondary else OpalPalette.TextMuted,
            )
            if (!canChangePosition) {
                OpalStatusBadge(
                    label = if (!dockVisible) {
                        packText("ui.dex_settings_sections_primary.enable_dock_first.78952755", "Enable Dock first", "请先开启 Dock", isZh)
                    } else {
                        packText("ui.dex_settings_sections_primary.orb_mode_active.633daefd", "Orb mode active", "小白点模式已启用", isZh)
                    },
                    color = OpalPalette.AccentAmber,
                )
            } else if (topBarVisible) {
                OpalStatusBadge(
                    label = packText("ui.dex_settings_sections_primary.top_edge_in_use.9f90944d", "Top edge in use", "顶栏开启时不可置顶", isZh),
                    color = OpalPalette.AccentAmber,
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth().alpha(if (canChangePosition) 1f else 0.42f)) {
            OpalSegmentedRow(
                options = listOf(packText("ui.dex_settings_sections_primary.bottom.508ad2c1", "Bottom", "底部", isZh), packText("ui.dex_settings_sections_primary.top.ee8347da", "Top", "顶部", isZh), packText("ui.dex_settings_sections_primary.left.d2d4f162", "Left", "左侧", isZh), packText("ui.dex_settings_sections_primary.right.b4a512b7", "Right", "右侧", isZh)),
                selectedIndex = DockPosition.entries.indexOf(effectivePos).coerceAtLeast(0),
                disabledIndices = disabledPositionIndices,
                onDisabledSelect = {
                    if (!canChangePosition) return@OpalSegmentedRow
                    Toast.makeText(
                        ctx,
                        packText("ui.dex_settings_sections_primary.top_bar_is_active_turn.a062bd3e", "Top Bar is active — turn it off to place Dock at Top", "已开启顶部菜单栏，Dock 不可置顶（关闭顶栏后可选择）", isZh),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onSelect = { idx ->
                    if (!canChangePosition) return@OpalSegmentedRow
                    val pos = DockPosition.entries.getOrElse(idx) { DockPosition.BOTTOM }
                    if (!DockCustomizationStore.setPositionIfAllowed(ctx, pos, topBarVisible)) {
                        Toast.makeText(
                            ctx,
                            packText("ui.dex_settings_sections_primary.top_bar_is_active_turn.a062bd3e", "Top Bar is active — turn it off to place Dock at Top", "已开启顶部菜单栏，Dock 不可置顶（关闭顶栏后可选择）", isZh),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
        }
    }

    DexDockLivePreviewCard(config = config, topBarVisible = topBarVisible, isZh = isZh)

    DexSettingsGroupCard(
        settingId = SettingId.DOCK_STYLE,
        title = SettingId.DOCK_STYLE.title(isZh),
    ) {
        OpalText(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_SIZE),
            text = SettingId.DOCK_SIZE.title(isZh),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = OpalPalette.TextSecondary,
        )
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_settings_sections_primary.compact.8d45c5a9", "Compact", "紧凑", isZh), packText("ui.dex_settings_sections_primary.standard.cb612cf6", "Standard", "标准", isZh), packText("ui.dex_settings_sections_primary.large.92829d22", "Large", "大号", isZh)),
            selectedIndex = DockSizePreset.entries.indexOf(config.sizePreset),
            onSelect = { idx ->
                val preset = DockSizePreset.entries.getOrElse(idx) { DockSizePreset.STANDARD }
                DockCustomizationStore.selectSizePreset(ctx, preset)
            },
        )
        val dockScale by AppPrefs.dockScaleFlow.collectAsState()
        val effectiveScale = DockAppearancePolicy.effectiveScale(dockScale, config.sizePreset)
        OpalNumericControl(
            value = effectiveScale,
            range = DockAppearancePolicy.MIN_SCALE..DockAppearancePolicy.MAX_SCALE,
            defaultValue = DockAppearancePolicy.DEFAULT_SCALE, suffix = "%", displayFactor = 100f, decimals = 1,
            onCommit = { DockCustomizationStore.setCustomScale(ctx, it) },
        )
        Spacer(Modifier.height(4.dp))
        OpalText(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_GLASS),
            text = SettingId.DOCK_GLASS.title(isZh),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = OpalPalette.TextSecondary,
        )
        DockFinishPreview(config, isZh) { style ->
            DockCustomizationStore.update(ctx) { it.copy(glassStyle = style) }
            AppPrefs.setDockOpacity(ctx, config.copy(glassStyle = style).toDockOpacity())
        }
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_PILL),
            title = SettingId.DOCK_PILL.title(isZh),
            subtitle = "",
            checked = config.floatingStyle,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(floatingStyle = enabled) }
            },
        )
    }

    DexSettingsGroupCard(
        title = packText("ui.dex_settings_sections_primary.dock_behavior.c552922b", "Dock Behavior", "Dock 行为", isZh),
    ) {
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_HIDE),
            title = SettingId.DOCK_HIDE.title(isZh),
            subtitle = "",
            checked = config.autoHide,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(autoHide = enabled) }
            },
        )
        if (config.autoHide) {
            DexSettingsDivider()
            val delaySec = config.clampedAutoHideDelaySec()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OpalText(
                    text = packText("ui.dex_settings_sections_primary.auto_hide_delay_2_10s.2f339bca", "Auto-hide Delay (2–10s)", "自动隐藏时长（2–10 秒）", isZh),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                OpalStatusBadge(label = "${delaySec}s", color = OpalPalette.AccentBlue)
            }
            io.github.lengsukq.opaldesk.ui.OpalNumericControl(
                value = delaySec.toFloat(),
                range = io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy.MIN_AUTO_HIDE_DELAY_SEC.toFloat()..
                    io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy.MAX_AUTO_HIDE_DELAY_SEC.toFloat(),
                defaultValue = 3f, suffix = " s", step = 1f,
                onCommit = { next -> DockCustomizationStore.update(ctx) { it.copy(autoHideDelaySec = next.roundToInt()) } },
            )
        }
        DexSettingsDivider()
        // Keep the existing settings search target even though the controls now live under behavior.
        OpalText(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_ELEMENTS),
            text = SettingId.DOCK_ELEMENTS.title(isZh),
            fontSize = 12.5.sp, color = OpalPalette.TextSecondary,
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_RUNNING),
            title = SettingId.DOCK_RUNNING.title(isZh),
            subtitle = "",
            checked = config.showRunningApps,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(showRunningApps = enabled) }
            },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.DOCK_DOTS),
            title = SettingId.DOCK_DOTS.title(isZh),
            subtitle = "",
            checked = config.showRunningDots,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(showRunningDots = enabled) }
            },
        )
    }

    DexTopBarAppearanceSettings(isZh)
    DexBarLayoutEditor(isZh)

    DexSettingsGroupCard(
        settingId = SettingId.ORB,
        title = SettingId.ORB.title(isZh),
        subtitle = if (config.orbMode) {
            packText("ui.dex_settings_sections_primary.on_turn_off_to_restore.387dd622", "On · Turn off to restore the Dock", "已开启 · 关闭后恢复 Dock", isZh)
        } else packText("ui.dex_settings_sections_primary.replace_the_dock_with_a.508c4c50", "Replace the Dock with a floating orb", "用悬浮球代替 Dock", isZh),
    ) {
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ORB_ENABLE),
            title = SettingId.ORB_ENABLE.title(isZh),
            subtitle = "",
            checked = config.orbMode,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(orbMode = enabled) }
            },
        )
        DexSettingsDivider()
        val orbOpacity = config.clampedOrbOpacity()
        val opacityPct = (orbOpacity * 100f).roundToInt().coerceIn(25, 100)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                modifier = Modifier.settingSearchHighlight(SettingId.ORB_OPACITY),
                text = SettingId.ORB_OPACITY.title(isZh),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
            )
            OpalStatusBadge(label = "$opacityPct%", color = OpalPalette.AccentBlue)
        }
        io.github.lengsukq.opaldesk.ui.OpalNumericControl(
            value = orbOpacity, range = .25f..1f, defaultValue = .86f, suffix = "%", displayFactor = 100f, decimals = 1,
            onCommit = { next -> DockCustomizationStore.update(ctx) { it.copy(orbOpacity = next) } },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ORB_SNAP),
            title = SettingId.ORB_SNAP.title(isZh),
            subtitle = "",
            checked = config.orbSnapToEdge,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(orbSnapToEdge = enabled) }
            },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ORB_HOVER),
            title = SettingId.ORB_HOVER.title(isZh),
            subtitle = "",
            checked = config.orbHoverExpand,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(orbHoverExpand = enabled) }
            },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ORB_DIM),
            title = SettingId.ORB_DIM.title(isZh),
            subtitle = "",
            checked = config.orbIdleDim,
            onCheckedChange = { enabled ->
                DockCustomizationStore.update(ctx) { it.copy(orbIdleDim = enabled) }
            },
        )
    }

    DexSettingsGroupCard(
        title = packText("ui.dex_settings_sections_primary.restore_dock_settings.751abb15", "Restore Dock Settings", "恢复 Dock 设置", isZh),
    ) {
        var confirmReset by remember { mutableStateOf(false) }
        if (!confirmReset) {
            DexSettingsActionRow(
                settingId = SettingId.DOCK_RESET,
                title = SettingId.DOCK_RESET.title(isZh),
                subtitle = packText("ui.dex_settings_sections_primary.replaces_your_current_dock_layout.8d4c8235", "Replaces your current Dock layout and appearance.", "将替换当前 Dock 的布局和外观。", isZh),
                actionLabel = if (isZh) "恢复默认…" else "Reset…",
                accent = OpalPalette.AccentAmber,
                onClick = { confirmReset = true },
            )
        } else {
            OpalText(
                text = packText("ui.dex_settings_sections_primary.replace_the_current_dock_configurati.a0f73df4", "Replace the current Dock configuration with its defaults?", "确定用默认设置替换当前 Dock 配置？", isZh),
                color = OpalPalette.TextSecondary,
                fontSize = 13.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OpalButton(
                    label = stringResource(android.R.string.cancel),
                    filled = false, compact = true, modifier = Modifier.weight(1f),
                    onClick = { confirmReset = false },
                )
                OpalButton(
                    label = if (isZh) "恢复默认" else "Reset Dock",
                    accent = OpalPalette.AccentAmber, compact = true, modifier = Modifier.weight(1f),
                    onClick = {
                        confirmReset = false
                        DockCustomizationStore.reset(ctx)
                        AppPrefs.resetDockAppearance(ctx)
                        io.github.lengsukq.opaldesk.bar.BarLayoutStore.reset(ctx, io.github.lengsukq.opaldesk.bar.BarKind.DOCK)
                        Toast.makeText(ctx, if (isZh) "已恢复默认 Dock 配置" else "Dock settings reset to defaults", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }
}
