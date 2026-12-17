package io.github.lengsukq.opaldesk.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.l10n.packString

/**
 * Flat inner content for [OpalCollapsibleSectionCard] in Tab 2 ("系统设置") combining 5-slot
 * selection, auto-match, slot renaming, and layout restore / window memory policies cleanly
 * without double-nested glass cards.
 */
@Composable
fun ConsoleSlotsAndLayoutContent(
    status: DaemonStatus,
    scene: CompositorScene,
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        ProfileConfigStore.hydrate(ctx)
        BridgeClient.bindAppContext(ctx)
    }

    val storeState by ProfileConfigStore.stateFlow.collectAsState()
    val working = storeState.workingConfig
    val activeSlot = storeState.activeSavedSlot

    var editingProfileName by remember(activeSlot.id, activeSlot.name) { mutableStateOf(activeSlot.name) }
    var showRenameRow by remember(activeSlot.id) { mutableStateOf(false) }
    val modeLock = observeDesktopStartupModeLock()
    var showStartupModePicker by remember(activeSlot.id) { mutableStateOf(false) }
    LaunchedEffect(modeLock.locked) { if (modeLock.locked) showStartupModePicker = false }
    if (showStartupModePicker && !modeLock.locked) {
        HostWorkspaceModePicker(activeSlot, onDismiss = { showStartupModePicker = false }, onEnter = { mode ->
            if (mode != activeSlot.startupMode) ProfileConfigStore.persistSlotStartupMode(ctx, activeSlot.id, mode)
            showStartupModePicker = false
        }, configureDefault = true)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            storeState.slots.forEach { slot ->
                val selected = slot.id == storeState.activeSlotId
                val shape = RoundedCornerShape(13.dp)
                Column(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (selected) OpalPalette.AccentBlue.copy(alpha = 0.18f) else OpalPalette.ChipFill)
                        .border(
                            width = if (selected) 1.2.dp else 0.75.dp,
                            color = if (selected) OpalPalette.AccentBlue else OpalPalette.BorderSubtle,
                            shape = shape,
                        )
                        .clickable {
                            BridgeClient.switchProfileSlotAndApplyDisplayAsync(ctx, slot.id) { loaded ->
                                Toast.makeText(ctx, ctx.packString(R.string.slot_loaded_toast, slot.id + 1, loaded.name), Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    OpalText(
                        text = "${slot.id + 1}. ${slot.name}",
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                        maxLines = 1,
                    )
                    val resBadge = formatSlotResolutionSummary(slot, compact = true)
                    val dpiBadge = if (slot.globalCustomDpi > 0) "${slot.globalCustomDpi} DPI" else stringResource(R.string.slot_auto_dpi)
                    OpalText(
                        text = stringResource(R.string.slot_meta_line, resBadge, dpiBadge, slot.appCustomDpis.size, slot.savedLayout.size),
                        fontSize = 10.sp,
                        color = OpalPalette.TextMuted,
                        maxLines = 1,
                    )
                }
            }
        }

        OpalSwitchRow(
            title = stringResource(R.string.slot_auto_match_title),
            subtitle = stringResource(R.string.slot_auto_match_sub),
            checked = storeState.autoMatchTargetSlot,
            onCheckedChange = { ProfileConfigStore.setAutoMatchTargetSlot(ctx, it) },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                text = stringResource(R.string.slot_current_summary, activeSlot.name, activeSlot.boundTargets.size, working.appWindowBounds.size),
                fontSize = 11.5.sp,
                color = OpalPalette.TextSecondary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OpalButton(
                label = stringResource(if (showRenameRow) R.string.common_collapse_short else R.string.common_rename),
                compact = true,
                filled = false,
                onClick = { showRenameRow = !showRenameRow },
            )
        }

        if (showRenameRow) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OpalTextInput(
                    value = editingProfileName,
                    onValueChange = { editingProfileName = it },
                    placeholder = stringResource(R.string.slot_rename_placeholder),
                    modifier = Modifier.weight(1f),
                )
                OpalButton(
                    label = stringResource(R.string.slot_save_name),
                    compact = true,
                    onClick = {
                        ProfileConfigStore.renameSlot(ctx, activeSlot.id, editingProfileName)
                        showRenameRow = false
                        Toast.makeText(ctx, ctx.packString(R.string.slot_name_updated_toast), Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.75.dp)
                .background(OpalPalette.DividerColor),
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OpalText(stringResource(R.string.host_mode_default_title), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            OpalText(if (modeLock.locked) desktopStartupModeLockHint(modeLock) else stringResource(R.string.host_mode_default_hint),
                fontSize = 11.5.sp, color = OpalPalette.TextSecondary)
            HostSessionAction(
                label = stringResource(R.string.host_mode_slot_summary, activeSlot.id + 1, activeSlot.name,
                    hostWorkspaceModeLabel(activeSlot.startupMode)),
                onClick = { showStartupModePicker = true },
                modifier = Modifier.fillMaxWidth(), enabled = !modeLock.locked,
            )
        }
        OpalSwitchRow(
            title = stringResource(R.string.slot_keep_layout_title),
            subtitle = stringResource(R.string.slot_keep_layout_sub),
            checked = working.keepLayoutOnExit,
            onCheckedChange = { ProfileConfigStore.setWorkingKeepLayoutOnExit(it) },
        )
        WorkspaceMemoryButton(activeSlot)
    }
}

/**
 * Compact horizontal 1–5 configuration slot quick-switcher strip shared by the Home Dashboard
 * and Desktop Control Center.
 */
@Composable
fun QuickSlotSwitcherStrip(
    compact: Boolean = false,
    showRestoreButton: Boolean = false,
    canvasW: Int = 1920,
    canvasH: Int = 1200,
    onSlotSelected: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val storeState by ProfileConfigStore.stateFlow.collectAsState()
    val activeSlot = storeState.activeSavedSlot

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OpalText(
                    text = stringResource(R.string.slot_quick_title),
                    fontSize = if (compact) 11.5.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OpalPalette.TextSecondary,
                )
                OpalText(
                    text = stringResource(if (storeState.autoMatchTargetSlot) R.string.slot_quick_auto_on else R.string.slot_quick_manual),
                    fontSize = 10.sp,
                    color = if (storeState.autoMatchTargetSlot) OpalPalette.AccentEmerald else OpalPalette.TextMuted,
                )
                OpalText(
                    text = "· ${formatSlotResolutionSummary(activeSlot, compact = true)}",
                    fontSize = 10.sp,
                    color = if (activeSlot.autoCustomResolutionEnabled || activeSlot.externalNative1To1) {
                        OpalPalette.AccentCyan
                    } else {
                        OpalPalette.TextMuted
                    },
                    maxLines = 1,
                )
            }
            if (showRestoreButton) WorkspaceMemoryButton(activeSlot, compact = true)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            storeState.slots.forEach { slot ->
                val selected = slot.id == storeState.activeSlotId
                val pillShape = RoundedCornerShape(10.dp)
                Box(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(if (selected) OpalPalette.AccentBlue.copy(alpha = 0.18f) else OpalPalette.ChipFill)
                        .border(
                            width = if (selected) 1.1.dp else 0.7.dp,
                            color = if (selected) OpalPalette.AccentBlue else OpalPalette.BorderHairline,
                            shape = pillShape,
                        )
                        .clickable {
                            BridgeClient.switchProfileSlotAndApplyDisplayAsync(ctx, slot.id) { loaded ->
                                Toast.makeText(ctx, ctx.packString(R.string.slot_switched_toast, slot.id + 1, loaded.name), Toast.LENGTH_SHORT).show()
                            }
                            onSlotSelected?.invoke(slot.id)
                        }
                        .padding(horizontal = if (compact) 9.dp else 10.dp, vertical = if (compact) 5.dp else 6.dp),
                ) {
                    OpalText(
                        text = "${slot.id + 1}. ${slot.name}",
                        fontSize = if (compact) 11.sp else 11.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
