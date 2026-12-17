package io.github.lengsukq.opaldesk.settings

import io.github.lengsukq.opaldesk.ui.packText

import io.github.lengsukq.opaldesk.ui.settingSearchHighlight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalSegmentedRow
import io.github.lengsukq.opaldesk.ui.OpalSwitchRow
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.compositor.WorkspaceMode
import io.github.lengsukq.opaldesk.compositor.WorkspaceUiState
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.StageModePrefs
import io.github.lengsukq.opaldesk.prefs.StageBarVisibility
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.ui.HostWorkspaceModeSelector

@Composable
internal fun DexWindowsSettingsSection(
    bridge: BridgeClient,
    uiState: WorkspaceUiState,
    isZh: Boolean,
) {
    val ctx = LocalContext.current
    val status by bridge.statusFlow.collectAsState()
    val swapHeaderButtons by AppPrefs.swapWindowHeaderButtonsFlow.collectAsState()

    val canSwitch = status.connected && !uiState.stage.busy
    DexSettingsGroupCard(
        settingId = SettingId.CURRENT_MODE,
        title = SettingId.CURRENT_MODE.title(isZh),
        subtitle = when {
            !status.connected -> packText("ui.dex_windows_settings.connect_the_engine_to_switch.6b14ddd0", "Connect the engine to switch modes.", "连接引擎后可切换模式。", isZh)
            uiState.stage.busy -> packText("ui.dex_windows_settings.wait_for_the_current_group.b6fb6b04", "Wait for the current group change.", "正在切换任务组，请稍候。", isZh)
            else -> packText("ui.dex_windows_settings.switch_this_session_without_changing.3895bdfa", "Switch this session without changing the profile’s startup mode.", "只切换本次桌面，不改变槽位的默认启动模式。", isZh)
        },
    ) {
        HostWorkspaceModeSelector(
            selectedMode = WorkspaceLaunchMode.valueOf(uiState.workMode.name),
            modifier = Modifier.settingSearchHighlight(SettingId.STAGE).settingSearchHighlight(SettingId.MULTITASK),
            enabled = canSwitch,
            onSelect = { next ->
                if (status.connected && !uiState.stage.busy) uiState.switchWorkspace(WorkspaceMode.valueOf(next.name))
            },
        )
    }

    StageLayoutSettings(isZh, active = uiState.stageRequested)
    DexSettingsGroupCard(
        settingId = SettingId.WINDOWS,
        title = SettingId.WINDOWS.title(isZh),
        subtitle = if (!status.connected || status.restartRequired) {
            packText("ui.dex_windows_settings.size_and_orientation_are_available.10a53e05", "Size and orientation are available once the engine is ready.", "引擎就绪后可修改窗口尺寸与方向。", isZh)
        } else "",
    ) {
        OpalText(SettingId.WINDOW_SIZE.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_SIZE), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_windows_settings.portrait.409bda27", "Portrait", "竖屏", isZh), packText("ui.dex_windows_settings.tablet.0c82ddef", "Tablet", "平板", isZh), packText("ui.dex_windows_settings.desktop.a281371f", "Desktop", "桌面", isZh)),
            selectedIndex = status.defaultWindowPreset,
            disabledIndices = if (status.connected && !status.restartRequired) emptySet() else setOf(0, 1, 2),
            onSelect = { bridge.updateDefaultWindowPresetAsync(it) },
        )
        OpalText(
            packText("ui.dex_windows_settings.portrait_9_16_tablet_4.38c2ca05", "Portrait 9:16 · Tablet 4:3 · Desktop 16:10. Applies to apps without saved bounds; remembered size and position take priority.", "竖屏 9:16 · 平板 4:3 · 桌面 16:10。仅用于没有窗口记忆的新应用，已记住的位置和大小优先。", isZh),
            fontSize = 11.sp, color = OpalPalette.TextSecondary,
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.ORIENTATION),
            title = SettingId.ORIENTATION.title(isZh),
            subtitle = packText("ui.dex_windows_settings.adapt_floating_windows_to_app.8804b4e1", "Adapt floating windows to app orientation requests; manual changes take priority and saved bounds stay intact.", "应用请求横竖屏时自动调整浮动窗口；手动调整优先，不改变长期窗口记忆。", isZh),
            checked = status.followAppOrientation,
            enabled = status.connected && !status.restartRequired,
            onCheckedChange = { bridge.updateFollowAppOrientationAsync(it) },
        )
        DexSettingsDivider()
        OpalText(
            packText("ui.dex_windows_settings.remember_app_window_automatically_sa.e77ce9b5", "Remember App Window: automatically saves each app's position, size and window mode.", "窗口记忆：自动保存单个应用的位置、大小和窗口模式。", isZh),
            modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_MEMORY), fontSize = 11.sp, color = OpalPalette.TextSecondary,
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.SWAP_HEADER),
            title = SettingId.SWAP_HEADER.title(isZh),
            subtitle = "",
            checked = swapHeaderButtons,
            onCheckedChange = { AppPrefs.setSwapWindowHeaderButtons(ctx, it) },
        )
    }

    WindowResourceSettings(bridge, isZh)
    if (status.connected && status.windowCount > 0) {
        CloseWindowsAction(status.windowCount, isZh) { bridge.closeAllWindowsAsync(removeTasks = false) }
    }
}

@Composable
private fun StageLayoutSettings(isZh: Boolean, active: Boolean) {
    val ctx = LocalContext.current
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val slot = profile.activeSlotId + 1
    DexSettingsGroupCard(
        settingId = SettingId.STAGE_LAYOUT, title = SettingId.STAGE_LAYOUT.title(isZh),
        subtitle = packText("ui.dex_windows_settings.profile_arg1_menu_bar_dock.77fc9918", "Profile {arg1} · Menu bar, Dock and group previews in Stage Manager only", "槽位 {arg1} · 顶栏、Dock 和任务组预览栏，仅台前调度生效", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(slot))),
        initiallyExpanded = active,
    ) {
        val stagePrefs by remember(ctx) { StageModePrefs.observe(ctx) }.collectAsState(initial = StageModePrefs.current(ctx))
        val bars = listOf(StageBarVisibility.FOLLOW, StageBarVisibility.SHOW, StageBarVisibility.HIDE)
        OpalText(SettingId.STAGE_TOP.title(isZh), Modifier.settingSearchHighlight(SettingId.STAGE_TOP), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = listOf(packText("ui.dex_windows_settings.follow.b6f04987", "Follow", "跟随桌面", isZh), packText("ui.dex_windows_settings.show.57e25a17", "Show", "显示", isZh), packText("ui.dex_windows_settings.hide.f7de3095", "Hide", "隐藏", isZh)),
            selectedIndex = bars.indexOf(stagePrefs.top).coerceAtLeast(0), onSelect = { i -> StageModePrefs.update(ctx) { it.copy(top = bars[i]) } })
        OpalText(SettingId.STAGE_DOCK.title(isZh), Modifier.settingSearchHighlight(SettingId.STAGE_DOCK), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = listOf(packText("ui.dex_windows_settings.auto_hide.67c04d73", "Auto-hide", "自动隐藏", isZh), packText("ui.dex_windows_settings.always_show.177cfe60", "Always show", "始终显示", isZh)),
            selectedIndex = if (stagePrefs.dock == StageBarVisibility.SHOW) 1 else 0,
            onSelect = { i -> StageModePrefs.update(ctx) { it.copy(dock = if (i == 1) StageBarVisibility.SHOW else StageBarVisibility.AUTO_HIDE) } })
        OpalText(SettingId.STAGE_RAIL.title(isZh), Modifier.settingSearchHighlight(SettingId.STAGE_RAIL), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = listOf(packText("ui.dex_windows_settings.auto.a453022d", "Auto", "自动", isZh), packText("ui.dex_windows_settings.left.39b3b36e", "Left", "左", isZh), packText("ui.dex_windows_settings.right.d4596e9d", "Right", "右", isZh), packText("ui.dex_windows_settings.top.b29a154f", "Top", "上", isZh), packText("ui.dex_windows_settings.bottom.9ad8e9ee", "Bottom", "下", isZh)),
            selectedIndex = stagePrefs.railPosition.ordinal,
            onSelect = { i -> StageModePrefs.update(ctx) {
                it.copy(railPosition = StageRailPosition.entries[i])
            } })
        OpalText(packText("ui.dex_windows_settings.preview_rail_density.d3a7c467", "Preview rail density", "预览栏密度", isZh), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(options = listOf(packText("ui.dex_windows_settings.standard.0f2e1912", "Standard", "标准", isZh), packText("ui.dex_windows_settings.compact.a203f5a2", "Compact", "紧凑", isZh), packText("ui.dex_windows_settings.icons.7fa6e393", "Icons", "图标", isZh)),
            selectedIndex = stagePrefs.railDensity.ordinal, onSelect = { index ->
                StageModePrefs.update(ctx) { it.copy(railDensity = io.github.lengsukq.opaldesk.prefs.StageRailDensity.entries[index]) }
            })
        OpalSwitchRow(title = SettingId.STAGE_AUTO_HIDE.title(isZh),
            modifier = Modifier.settingSearchHighlight(SettingId.STAGE_AUTO_HIDE),
            subtitle = packText("ui.dex_windows_settings.expand_the_workspace_and_tap.ab74f71a", "Expand the workspace and tap the edge handle to reveal groups", "扩大工作区，轻触边缘的把手显示预览栏", isZh),
            checked = stagePrefs.autoHideRail, onCheckedChange = { enabled -> StageModePrefs.update(ctx) { it.copy(autoHideRail = enabled) } })
    }
}

@Composable
private fun WindowResourceSettings(bridge: BridgeClient, isZh: Boolean) {
    val status by bridge.statusFlow.collectAsState()
    val profileState by ProfileConfigStore.stateFlow.collectAsState()
    val working = profileState.workingConfig
    val effectiveQuota = status.maxVdCount.takeIf { it > 0 } ?: working.maxVdCount
    DexSettingsGroupCard(
        settingId = SettingId.RESOURCES, title = SettingId.RESOURCES.title(isZh),
        subtitle = packText("ui.dex_windows_settings.profile_arg1_up_to_arg2.4b979434", "Profile {arg1} · Up to {arg2} active windows, memory & scheduling", "槽位 {arg1} · 最多 {arg2} 个活跃窗口，内存与资源调度", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(profileState.activeSlotId + 1), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(effectiveQuota))),
    ) {
        val scene by bridge.sceneFlow.collectAsState()
        OpalText(text = SettingId.WINDOW_QUOTA.title(isZh), modifier = Modifier.settingSearchHighlight(SettingId.WINDOW_QUOTA), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        val quotaOptions = listOf(4, 6, 8, 10)
        val quotaIdx = quotaOptions.indexOf(effectiveQuota).let { if (it >= 0) it else 1 }
        OpalSegmentedRow(
            options = quotaOptions.map { packText("ui.dex_windows_settings.arg1_wins.f310bf8d", "{arg1} Wins", "{arg1} 窗口", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(it))) },
            selectedIndex = quotaIdx,
            onSelect = { idx ->
                val nextQuota = quotaOptions[idx]
                ProfileConfigStore.setWorkingMaxVdCount(nextQuota)
                bridge.updateCompositorConfigAsync(maxVdCount = nextQuota)
            },
        )
        OpalText(SettingId.RESOURCE_MODE.title(isZh), Modifier.settingSearchHighlight(SettingId.RESOURCE_MODE), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(packText("ui.dex_windows_settings.auto.a453022d", "Auto", "自动", isZh), packText("ui.dex_windows_settings.performance.9c61ecd6", "Performance", "性能优先", isZh), packText("ui.dex_windows_settings.memory.b45f6949", "Memory", "省内存", isZh)),
            selectedIndex = scene.resourceMode,
            disabledIndices = if (status.connected) emptySet() else setOf(0, 1, 2),
            onSelect = { mode -> if (status.connected) bridge.updateCompositorConfigAsync(resourceMode = mode) },
        )
        if (!status.connected) {
            OpalText(packText("ui.dex_windows_settings.connect_the_engine_to_adjust.3aee833b", "Connect the engine to adjust scheduling and see memory usage.", "连接引擎后可切换资源调度并查看内存状态。", isZh),
                fontSize = 11.sp, color = OpalPalette.TextSecondary)
            return@DexSettingsGroupCard
        }
        val pressure = scene.memoryPressure.coerceIn(0, 2)
        val pressureLabel = if (isZh) listOf("充足", "偏紧", "紧张")[pressure]
            else listOf("Normal", "Elevated", "High")[pressure]
        OpalText(text = packText("ui.dex_windows_settings.memory_arg1_active_arg2_arg3.26fd1128", "Memory · {arg1}    Active {arg2} / {arg3} (soft budget)", "内存 · {arg1}    活跃窗口 {arg2} / {arg3}（软预算）", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(pressureLabel), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(scene.activeVdCount), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(scene.softVdBudget))),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        val sleeping = scene.windows.count { it.isMinimized && it.displayId <= 0 || it.isHibernated }
        OpalText(packText("ui.dex_windows_settings.sleeping_arg1_reclaimed_arg2_quota.1afb991a", "Sleeping {arg1} · Reclaimed {arg2} · Quota recovery {arg3}", "深度休眠 {arg1} · 已回收 {arg2} 次 · 配额恢复 {arg3} 次", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(sleeping), "arg2" to io.github.lengsukq.opaldesk.l10n.packArgument(scene.reclaimedCount), "arg3" to io.github.lengsukq.opaldesk.l10n.packArgument(scene.quotaRecoveryCount))),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        if (scene.resourceProtected) OpalText(packText("ui.dex_windows_settings.active_media_session_protected_extra.4999c285", "Active media/session protected; extra reclamation paused", "重要业务运行中，已暂停额外回收", isZh),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
        OpalText(text = packText("ui.dex_windows_settings.extra_reclamation_applies_only_to.1545dd7a", "Extra reclamation applies only to long-minimized windows. Performance disables the soft budget.", "仅对长时间最小化的窗口进行额外回收；性能优先关闭软预算。", isZh),
            fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
private fun CloseWindowsAction(count: Int, isZh: Boolean, close: () -> Unit) {
    var confirming by remember(count) { mutableStateOf(false) }
    val action = packText("ui.dex_windows_settings.close_all_windows.5172228f", "Close all windows", "关闭全部窗口", isZh)
    DexSettingsGroupCard(
        title = packText("ui.dex_windows_settings.current_session.75f08ef4", "Current session", "当前会话", isZh),
    ) {
        if (!confirming) {
            DexSettingsActionRow(
                title = action,
                subtitle = packText("ui.dex_windows_settings.arg1_open.0154a7a8", "{arg1} open", "{arg1} 个运行中", isZh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(count))),
                actionLabel = packText("ui.dex_windows_settings.close_all.f9ebaf83", "Close all", "全部关闭", isZh),
                accent = OpalPalette.AccentAmber, onClick = { confirming = true },
            )
        } else {
            OpalText(if (isZh) "确认关闭当前 $count 个窗口？请先保存工作。" else "Close all $count windows? Save your work first.", fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OpalButton(packText("ui.dex_windows_settings.cancel.54b6b221", "Cancel", "取消", isZh), onClick = { confirming = false }, compact = true, filled = false)
                Spacer(Modifier.width(8.dp))
                OpalButton(if (isZh) "确认关闭" else "Close all", onClick = {
                    confirming = false
                    close()
                }, compact = true, accent = OpalPalette.AccentDanger)
            }
        }
    }
}
