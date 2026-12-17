package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.compositor.InstalledAppEntry
import io.github.lengsukq.opaldesk.compositor.rememberCatalogAppIcon
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import kotlin.math.roundToInt

/**
 * Unified Exit & Save-to-Slot confirmation modal used both when exiting Desktop ("退出 DeX")
 * and when completely exiting OpalDesk ("完全退出 OpalDesk").
 * Lets the user choose whether to save the current working config & layout and which of the 5 slots
 * (1..5) to save into, without forcing saves on every minor tweak during use.
 */
@Composable
fun ExitSaveSlotModal(
    title: String,
    subtitle: String,
    confirmLabel: String,
    openWindowCount: Int,
    busy: Boolean = false,
    onDismiss: () -> Unit,
    onExitWithoutSaving: () -> Unit,
    onSaveToSlotAndExit: (slotId: Int, saveLayout: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    layoutUnavailableMessage: String? = null,
    contentChanged: Boolean = false,
    onReturnToDesktop: (() -> Unit)? = null,
) {
    val storeState by ProfileConfigStore.stateFlow.collectAsState()
    var selectedSlotId by remember { mutableIntStateOf(storeState.activeSlotId) }
    var includeLayout by remember { mutableStateOf(storeState.workingConfig.keepLayoutOnExit) }
    var showSlotPicker by remember { mutableStateOf(false) }
    val selectedSlot = storeState.slots.firstOrNull { it.id == selectedSlotId } ?: storeState.activeSavedSlot
    val canIncludeLayout = layoutUnavailableMessage == null
    val canConfirm = !busy && !contentChanged
    val hasChangesToSave = storeState.hasUnsavedChanges || canIncludeLayout && openWindowCount > 0

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(OpalPalette.ScrimColor)
            .clickable(enabled = !busy, onClick = onDismiss)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        val modalMaxH = (maxHeight - 16.dp).coerceAtLeast(240.dp)
        OpalGlassCard(
            modifier = Modifier
                .desktopPanelEntrance()
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .heightIn(max = modalMaxH)
                .pointerInput(Unit) { detectTapGestures {} },
            cornerRadius = 24.dp,
            fillColor = OpalPalette.GlassPopover,
            contentPadding = PaddingValues(18.dp),
        ) {
            OpalText(text = title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            OpalText(
                text = if (hasChangesToSave) subtitle else stringResource(R.string.slot_exit_no_changes),
                fontSize = 12.sp,
                color = OpalPalette.TextSecondary,
                lineHeight = 17.sp,
            )

            if (contentChanged) {
                Spacer(Modifier.height(8.dp))
                OpalText(stringResource(R.string.wm_exit_scope_changed), fontSize = 12.sp, color = OpalPalette.AccentDanger)
            }
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .desktopVerticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExitSlotSummaryBanner(
                    selectedSlot = selectedSlot,
                    showSlotPicker = showSlotPicker,
                    busy = !canConfirm,
                    onTogglePicker = { showSlotPicker = !showSlotPicker },
                )

                if (showSlotPicker) {
                    ExitSlotPickerList(
                        slots = storeState.slots,
                        selectedSlotId = selectedSlotId,
                        busy = !canConfirm,
                        onSelectSlot = { slotId ->
                            selectedSlotId = slotId
                            showSlotPicker = false
                        },
                    )
                }

                if (layoutUnavailableMessage != null) {
                    OpalText(layoutUnavailableMessage, fontSize = 12.sp, color = OpalPalette.TextSecondary, lineHeight = 17.sp)
                    if (onReturnToDesktop != null) OpalButton(
                        label = stringResource(R.string.wm_exit_return_local),
                        onClick = onReturnToDesktop,
                        enabled = canConfirm,
                        filled = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (openWindowCount > 0 && !contentChanged) {
                    OpalSwitchRow(
                        title = stringResource(R.string.slot_exit_include_layout, openWindowCount),
                        subtitle = stringResource(R.string.slot_exit_include_layout_sub),
                        checked = includeLayout,
                        onCheckedChange = { includeLayout = it },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            if (!canIncludeLayout) {
                OpalButton(
                    label = stringResource(if (busy) R.string.slot_exit_saving else R.string.wm_exit_save_config_only),
                    enabled = canConfirm,
                    onClick = { onSaveToSlotAndExit(selectedSlotId, false) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OpalButton(
                    label = stringResource(R.string.common_cancel),
                    compact = true,
                    filled = false,
                    enabled = !busy,
                    onClick = onDismiss,
                    modifier = Modifier.weight(0.7f),
                )
                OpalButton(
                    label = stringResource(if (hasChangesToSave || !canIncludeLayout) R.string.slot_exit_discard else R.string.slot_exit_direct),
                    compact = true,
                    filled = canIncludeLayout && !hasChangesToSave,
                    accent = if (hasChangesToSave) OpalPalette.AccentDanger else OpalPalette.AccentBlue,
                    enabled = canConfirm,
                    onClick = onExitWithoutSaving,
                    modifier = Modifier.weight(1f),
                )
                if (canIncludeLayout) OpalButton(
                    label = if (busy) stringResource(R.string.slot_exit_saving) else confirmLabel,
                    compact = true,
                    filled = hasChangesToSave,
                    enabled = canConfirm,
                    onClick = { onSaveToSlotAndExit(selectedSlotId, includeLayout) },
                    modifier = Modifier.weight(1.25f),
                )
            }
        }
    }
}

@Composable
private fun ExitSlotSummaryBanner(
    selectedSlot: WorkspaceProfileConfig,
    showSlotPicker: Boolean,
    busy: Boolean,
    onTogglePicker: () -> Unit,
) {
    val summaryShape = OpalShapes.control
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(summaryShape)
            .background(OpalPalette.AccentBlue.copy(alpha = 0.14f))
            .border(1.dp, OpalPalette.AccentBlue.copy(alpha = 0.55f), summaryShape)
            .clickable(enabled = !busy, onClick = onTogglePicker)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            OpalText(
                text = stringResource(R.string.slot_exit_save_to, selectedSlot.id + 1, selectedSlot.name),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = OpalPalette.AccentBlue,
                maxLines = 1,
            )
            val resSummary = formatSlotResolutionSummary(selectedSlot, compact = true)
            val dpiSummary = if (selectedSlot.globalCustomDpi > 0) "${selectedSlot.globalCustomDpi} DPI" else stringResource(R.string.slot_auto_dpi)
            OpalText(
                text = stringResource(R.string.slot_exit_saved_meta, resSummary, dpiSummary, selectedSlot.appCustomDpis.size, selectedSlot.savedLayout.size),
                fontSize = 10.5.sp,
                color = OpalPalette.TextSecondary,
                maxLines = 1,
            )
        }
        OpalText(
            text = stringResource(if (showSlotPicker) R.string.common_collapse else R.string.slot_exit_switch_slot),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = OpalPalette.AccentBlue,
        )
    }
}

@Composable
private fun ExitSlotPickerList(
    slots: List<WorkspaceProfileConfig>,
    selectedSlotId: Int,
    busy: Boolean,
    onSelectSlot: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        slots.forEach { slot ->
            val selected = slot.id == selectedSlotId
            val rowShape = OpalShapes.control
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(rowShape)
                    .background(if (selected) OpalPalette.AccentBlue.copy(alpha = 0.16f) else OpalPalette.ChipFill)
                    .border(
                        width = if (selected) 1.1.dp else 0.7.dp,
                        color = if (selected) OpalPalette.AccentBlue else OpalPalette.BorderSubtle,
                        shape = rowShape,
                    )
                    .clickable(enabled = !busy) { onSelectSlot(slot.id) }
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    OpalText(
                        text = stringResource(R.string.slot_exit_slot_label, slot.id + 1, slot.name),
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                        maxLines = 1,
                    )
                    val resSummary = formatSlotResolutionSummary(slot, compact = true)
                    val dpiSummary = if (slot.globalCustomDpi > 0) "${slot.globalCustomDpi} DPI" else stringResource(R.string.slot_auto_dpi)
                    OpalText(
                        text = stringResource(R.string.slot_meta_line, resSummary, dpiSummary, slot.appCustomDpis.size, slot.savedLayout.size),
                        fontSize = 10.sp,
                        color = OpalPalette.TextMuted,
                        maxLines = 1,
                    )
                }
                if (selected) {
                    OpalStatusBadge(label = stringResource(R.string.slot_exit_current_badge), color = OpalPalette.AccentBlue)
                }
            }
        }
    }
}

/** Percentage drags commit on release; absolute DPI commits only on Apply or IME Done. */
@Composable
fun PerAppDpiEditorModal(
    pkg: String,
    appLabel: String,
    currentCustomDpi: Int,
    baseDpi: Int,
    globalScalePercent: Int,
    onChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    isOpen: Boolean = true,
    panelModifier: Modifier = Modifier,
    liveDpi: Int? = null,
) {
    val scale = ProfileConfigStore.appScalePercent(currentCustomDpi, baseDpi, globalScalePercent)
    var draft by remember(pkg) { mutableStateOf<Float?>(null) }
    val dismiss by rememberUpdatedState(onDismiss)
    val acceptsInput by rememberUpdatedState(isOpen)
    fun commit(percent: Int) {
        if (!isOpen) return
        val value = ProfileConfigStore.encodeAppScalePercent(percent)
        if (value != currentCustomDpi) onChange(value)
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { if (acceptsInput) dismiss() }
        })
        OpalGlassCard(
            modifier = panelModifier.padding(horizontal = 16.dp).widthIn(max = 440.dp)
                .fillMaxWidth().heightIn(max = (maxHeight - 24.dp).coerceAtLeast(1.dp))
                .pointerInput(Unit) { detectTapGestures {} },
            cornerRadius = 22.dp,
            fillColor = OpalPalette.GlassPopover.copy(alpha = 1f),
            contentPadding = PaddingValues(16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().desktopVerticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val ctx = LocalContext.current
                val appIcon = rememberCatalogAppIcon(pkg)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (appIcon != null) Image(bitmap = appIcon, contentDescription = appLabel,
                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)))
                    Column(Modifier.weight(1f)) {
                        OpalText(stringResource(R.string.app_display_editor_title), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        OpalText(appLabel, fontSize = 11.5.sp, color = OpalPalette.TextSecondary, maxLines = 1)
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(OpalPalette.ChipFill).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        OpalText(stringResource(R.string.app_display_editor_scale), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        val preview = draft
                        val label = when {
                            preview != null -> "${(preview / 5f).roundToInt() * 5}%"
                            currentCustomDpi > 0 -> ProfileConfigStore.appDisplayPreferenceLabel(currentCustomDpi)
                            else -> stringResource(R.string.app_display_editor_follow_global)
                        }
                        OpalText(label, fontSize = 13.sp,
                            fontWeight = FontWeight.Bold, color = OpalPalette.AccentBlue)
                    }
                    OpalText(stringResource(R.string.app_display_editor_scale_hint),
                        fontSize = 11.sp, color = OpalPalette.TextSecondary)
                    OpalGlassSlider(value = scale.toFloat(), valueRange = 50f..200f,
                        onCommit = { commit((it / 5f).roundToInt() * 5) },
                        onDraft = { draft = it }, modifier = Modifier.fillMaxWidth())
                    AppScalePresets(currentCustomDpi, ::commit)
                    AppDpiInput(pkg, currentCustomDpi, isOpen, onChange)
                    DpiStatusLine(liveDpi, currentCustomDpi)
                }
                PerAppRenderResolutionEditor(pkg, isOpen)
                val monitoredApps by io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.enabledApps.collectAsState()
                OpalSwitchRow(
                    title = stringResource(R.string.app_performance_hud),
                    subtitle = stringResource(R.string.app_performance_hud_hint),
                    checked = pkg in monitoredApps,
                    onCheckedChange = { io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.setEnabled(ctx, pkg, it) },
                )
                if (pkg in monitoredApps) {
                    val configured by io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.metrics.collectAsState()
                    val selected = configured[pkg] ?: io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.defaults
                    io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.Metric.entries.forEach { metric ->
                        OpalSwitchRow(
                            title = stringResource(metric.labelRes),
                            subtitle = "",
                            checked = metric in selected,
                            onCheckedChange = {
                                io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.setMetric(ctx, pkg, metric, it)
                            },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OpalButton(label = stringResource(R.string.app_display_editor_follow_global), enabled = isOpen && currentCustomDpi != 0,
                        compact = true, filled = false, onClick = { onChange(0) }, modifier = Modifier.weight(1f))
                    OpalButton(label = stringResource(R.string.app_display_editor_done), enabled = isOpen,
                        compact = true, onClick = onDismiss, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * Compact in-DeX live-preview floating DPI panel (no opaque scrim so open windows remain visible
 * while adjusting DPI in real time). App overrides persist immediately for the active slot;
 * global DPI remains a working change until the user saves the slot.
 */
@Composable
fun DexDpiSettingsPopover(
    openWindows: List<CompositorWindow>,
    allApps: List<InstalledAppEntry>,
    maxHeight: Dp = 560.dp,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val storeState = ProfileConfigStore.stateFlow.collectAsState().value
    val working = storeState.workingConfig
    val activeSlot = storeState.activeSavedSlot

    val appLabelByPkg = remember(allApps) { allApps.associate { it.pkg to it.label } }
    // DPI is per package within the slot. Prefer a focused, live instance for the readout.
    val openByPkg = remember(openWindows) {
        openWindows.groupBy { it.pkg }.mapValues { (_, windows) ->
            windows.firstOrNull { it.isLive && it.focused } ?: windows.firstOrNull { it.isLive } ?: windows.first()
        }
    }
    val distinctOpenWindows = openByPkg.values

    val shape = OpalShapes.panel
    val cardShape = OpalShapes.card

    Column(
        modifier = modifier
            .desktopPanelEntrance()
            .widthIn(max = 344.dp)
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .liquidGlassSurface(
                shape = shape,
                fill = OpalPalette.LiquidPopoverFill,
                rim = OpalPalette.LiquidGlassRim,
                elevation = 24.dp,
            )
            .pointerInput(Unit) { detectTapGestures {} }
            .desktopVerticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                OpalText(text = stringResource(R.string.app_dpi_live), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                OpalStatusBadge(
                    label = stringResource(if (storeState.hasUnsavedChanges) R.string.app_dpi_slot_unsaved else R.string.app_dpi_slot, activeSlot.id + 1),
                    color = if (storeState.hasUnsavedChanges) OpalPalette.AccentAmber else OpalPalette.AccentBlue,
                )
            }
            OpalButton(label = stringResource(R.string.app_display_editor_done), compact = true, filled = false, onClick = onDismiss)
        }

        GlobalDpiControlCard(
            profile = storeState,
            cardShape = cardShape,
            onCommitDpi = { dpi -> if (storeState.isCurrentDpiSlot()) BridgeClient.setGlobalCustomDpiAsync(ctx, dpi) },
        )

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OpalText(
                    text = stringResource(R.string.app_dpi_windows, distinctOpenWindows.size),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OpalPalette.TextSecondary,
                )
                OpalText(
                    text = stringResource(R.string.app_dpi_release),
                    fontSize = 10.sp,
                    color = OpalPalette.TextMuted,
                )
            }

            if (distinctOpenWindows.isEmpty()) {
                OpalText(
                    text = stringResource(R.string.app_dpi_open_hint),
                    fontSize = 11.sp,
                    color = OpalPalette.TextMuted,
                )
            } else {
                distinctOpenWindows.forEach { win ->
                    key(storeState.activeSlotId, storeState.loadRevision, win.pkg) {
                        OpenWindowDpiControlCard(
                            win = win,
                            customDpi = working.appCustomDpis[win.pkg] ?: 0,
                            baseDpi = BridgeClient.sceneFlow.value.canvasDpi,
                            globalScalePercent = if (working.globalCustomDpi > 0)
                                ProfileConfigStore.appScalePercent(working.globalCustomDpi, BridgeClient.sceneFlow.value.canvasDpi)
                                else working.windowDpiScalePct,
                            cropDp = working.appTopCropDps[win.pkg] ?: 0,
                            cardShape = cardShape,
                            onCommitDpi = { dpi -> if (storeState.isCurrentDpiSlot()) BridgeClient.setAppCustomDpiAsync(ctx, win.pkg, dpi) },
                            onToggleTopCrop = { ProfileConfigStore.toggleWorkingAppTopCrop(win.pkg) },
                            onUpdateTopCropDp = { dp -> ProfileConfigStore.setWorkingAppTopCropDp(win.pkg, dp) },
                        )
                    }
                }
            }
        }

        val closedOverrides = working.appCustomDpis.entries.filter { !openByPkg.containsKey(it.key) }
        if (closedOverrides.isNotEmpty()) {
            ClosedAppDpiOverridesSection(
                closedOverrides = closedOverrides,
                appLabelByPkg = appLabelByPkg,
                onRemoveOverride = { pkg -> if (storeState.isCurrentDpiSlot()) BridgeClient.setAppCustomDpiAsync(ctx, pkg, 0) },
            )
        }
    }
}

@Composable
private fun GlobalDpiControlCard(
    profile: ProfileStoreState,
    cardShape: RoundedCornerShape,
    onCommitDpi: (Int) -> Unit,
) {
    val globalCustomDpi = profile.workingConfig.globalCustomDpi
    val isCustomGlobal = globalCustomDpi > 0
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(OpalPalette.ChipFill)
            .border(0.7.dp, OpalPalette.BorderHairline, cardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(text = stringResource(R.string.display_dpi_global_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            OpalText(
                text = if (isCustomGlobal) "$globalCustomDpi DPI" else stringResource(R.string.display_dpi_auto),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = OpalPalette.AccentBlue,
            )
        }
        OpalSegmentedRow(
            options = listOf(stringResource(R.string.display_dpi_auto), stringResource(R.string.app_display_editor_custom)),
            selectedIndex = if (isCustomGlobal) 1 else 0,
            onSelect = { idx -> if ((idx == 1) != isCustomGlobal) onCommitDpi(if (idx == 1) 240 else 0) },
        )
        if (isCustomGlobal) {
            GlobalDpiInput(globalCustomDpi, profile, onCommitDpi)
            GlobalDpiPresets(globalCustomDpi, onCommitDpi)
        }
    }
}

@Composable
private fun OpenWindowDpiControlCard(
    win: CompositorWindow,
    customDpi: Int,
    baseDpi: Int,
    globalScalePercent: Int,
    cropDp: Int,
    cardShape: RoundedCornerShape,
    onCommitDpi: (Int) -> Unit,
    onToggleTopCrop: () -> Unit,
    onUpdateTopCropDp: (Int) -> Unit,
) {
    val effectiveScale = ProfileConfigStore.appScalePercent(customDpi, baseDpi, globalScalePercent)
    val icon = rememberCatalogAppIcon(win.pkg, win.userId, win.profileType)
    val isCropTop = cropDp > 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(OpalPalette.ChipFill)
            .border(
                width = if (customDpi > 0) 0.9.dp else 0.65.dp,
                color = if (customDpi > 0) OpalPalette.AccentBlue.copy(alpha = 0.55f) else OpalPalette.BorderHairline,
                shape = cardShape,
            )
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (icon != null) {
                    Image(
                        bitmap = icon,
                        contentDescription = win.title,
                        modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)),
                    )
                }
                OpalText(text = win.title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OpalText(
                    text = if (customDpi > 0) ProfileConfigStore.appDisplayPreferenceLabel(customDpi) else stringResource(R.string.app_display_editor_follow_global),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (customDpi > 0) OpalPalette.AccentBlue else OpalPalette.TextSecondary,
                )
                if (customDpi > 0) {
                    OpalText(
                        text = stringResource(R.string.app_display_editor_follow_global),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OpalPalette.AccentAmber,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onCommitDpi(0) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
        }
        key(customDpi) {
            OpalNumericControl(
                value = effectiveScale.toFloat(),
                range = 50f..200f,
                defaultValue = 100f, suffix = "%", step = 5f,
                // A matching percentage still replaces a fixed DPI with a responsive preference.
                commitUnchanged = customDpi == 0 || customDpi in ProfileConfigStore.MIN_DPI..ProfileConfigStore.MAX_DPI,
                resetLabel = "100%",
                onCommit = { onCommitDpi(ProfileConfigStore.encodeAppScalePercent(it.roundToInt())) },
            )
        }
        AppDpiInput(win.pkg, customDpi, onCommit = onCommitDpi)
        DpiStatusLine(win.contentDpi.takeIf { win.isLive }, customDpi)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isCropTop) OpalPalette.AccentBlue.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(onClick = onToggleTopCrop)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OpalText(
                    text = stringResource(R.string.app_display_editor_crop),
                    fontSize = 10.5.sp,
                    color = if (isCropTop) OpalPalette.AccentBlue else OpalPalette.TextSecondary,
                    fontWeight = if (isCropTop) FontWeight.SemiBold else FontWeight.Normal,
                )
                OpalText(
                    text = if (isCropTop) stringResource(R.string.app_dpi_crop_active, cropDp) else stringResource(R.string.app_dpi_crop_off),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isCropTop) OpalPalette.AccentBlue else OpalPalette.TextMuted,
                )
            }
            if (isCropTop) {
                OpalNumericControl(
                    value = cropDp.toFloat(), range = 8f..ProfileConfigStore.MAX_TOP_CROP_DP.toFloat(),
                    defaultValue = ProfileConfigStore.DEFAULT_TOP_CROP_DP.toFloat(), suffix = " dp", step = 1f,
                    onCommit = { onUpdateTopCropDp(it.roundToInt()) },
                )
            }
        }
    }
}

@Composable
private fun ClosedAppDpiOverridesSection(
    closedOverrides: List<Map.Entry<String, Int>>,
    appLabelByPkg: Map<String, String>,
    onRemoveOverride: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OpalText(
            text = stringResource(R.string.app_dpi_inactive, closedOverrides.size),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = OpalPalette.TextSecondary,
        )
        closedOverrides.forEach { (pkg, dpi) ->
            val label = appLabelByPkg[pkg] ?: pkg
            val icon = rememberCatalogAppIcon(pkg)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(OpalPalette.ChipFill)
                    .border(0.6.dp, OpalPalette.BorderHairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (icon != null) {
                        Image(
                            bitmap = icon,
                            contentDescription = label,
                            modifier = Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)),
                        )
                    }
                    OpalText(text = label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OpalText(
                        text = ProfileConfigStore.appDisplayPreferenceLabel(dpi),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = OpalPalette.AccentBlue,
                    )
                    OpalText(
                        text = stringResource(R.string.app_dpi_remove),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OpalPalette.AccentDanger,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onRemoveOverride(pkg) }
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}
