package io.github.lengsukq.opaldesk.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient
import io.github.lengsukq.opaldesk.prefs.DesktopThemeConfig
import io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun LabNote(resource: Int) {
    OpalText(stringResource(resource), fontSize = 12.sp, color = OpalPalette.TextSecondary)
}

@Composable
internal fun LabDivider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(OpalPalette.DividerColor))
}

@Composable
internal fun ExternalNavigationExperiment(ctx: Context, theme: DesktopThemeConfig, modifier: Modifier) {
    OpalSwitchRow(
        modifier = modifier,
        title = stringResource(R.string.labs_gestures),
        subtitle = stringResource(R.string.labs_gestures_hint),
        checked = theme.externalNavigationGestures,
        onCheckedChange = { enabled ->
            DesktopThemePrefs.update(ctx) { it.copy(externalNavigationGestures = enabled) }
        },
    )
    if (theme.externalNavigationGestures) {
        var edgeDraft by remember(theme.externalNavigationEdgeDp) { mutableStateOf<Float?>(null) }
        val edge = (edgeDraft?.roundToInt() ?: theme.externalNavigationEdgeDp)
        OpalText(stringResource(R.string.labs_edge_width, edge), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        val range = DesktopThemePrefs.EXTERNAL_NAV_EDGE_RANGE
        OpalGlassSlider(
            value = theme.externalNavigationEdgeDp.toFloat(),
            valueRange = range.first.toFloat()..range.last.toFloat(),
            onDraft = { edgeDraft = it },
            onCommit = { width ->
                edgeDraft = null
                DesktopThemePrefs.update(ctx) { it.copy(externalNavigationEdgeDp = width.roundToInt()) }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        LabNote(R.string.labs_edge_hint)
        OpalButton(
            label = stringResource(R.string.labs_edge_reset),
            compact = true,
            filled = false,
            enabled = edge != DesktopThemePrefs.DEFAULT_EXTERNAL_NAV_EDGE_DP,
            onClick = {
                edgeDraft = null
                DesktopThemePrefs.update(ctx) {
                    it.copy(externalNavigationEdgeDp = DesktopThemePrefs.DEFAULT_EXTERNAL_NAV_EDGE_DP)
                }
            },
        )
        OpalSwitchRow(
            title = stringResource(R.string.labs_four_fingers),
            subtitle = stringResource(R.string.labs_four_fingers_hint),
            checked = theme.externalFourFingerExit,
            onCheckedChange = { enabled ->
                DesktopThemePrefs.update(ctx) { it.copy(externalFourFingerExit = enabled) }
            },
        )
    }
}

/** Both stable global binding and the experiment observe the engine's actual binding state. */
@Composable
internal fun observePeripheralRouting(connected: Boolean): BetaPeripheralLockClient.State {
    val state by BetaPeripheralLockClient.state.collectAsState()
    val needsPoll = state.enabled || state.transitioning > 0 || state.recovery > 0
    LaunchedEffect(connected, needsPoll) {
        if (connected) {
            BetaPeripheralLockClient.refreshStatus()
            while (needsPoll) {
                delay(1_500L)
                BetaPeripheralLockClient.refreshStatus()
            }
        }
    }
    return state
}

@Composable
internal fun PeripheralRoutingExperiment(
    connected: Boolean,
    state: BetaPeripheralLockClient.State,
    modifier: Modifier,
) {
    val activated = state.enabled && !state.global
    val summary = when {
        !connected -> stringResource(R.string.labs_peripheral_offline)
        state.global -> stringResource(R.string.labs_peripheral_global)
        state.recovery > 0 -> stringResource(R.string.labs_peripheral_recovery)
        state.failed -> stringResource(R.string.labs_peripheral_failed)
        state.pending || state.transitioning > 0 -> stringResource(R.string.labs_peripheral_changing, state.bound)
        activated -> stringResource(R.string.labs_peripheral_active, state.bound, state.unsupported)
        else -> ""
    }
    OpalSwitchRow(
        modifier = modifier,
        title = stringResource(R.string.labs_peripheral),
        subtitle = stringResource(R.string.labs_peripheral_hint),
        checked = activated,
        enabled = connected && !state.global && !state.pending,
        onCheckedChange = { BetaPeripheralLockClient.setEnabled(it) },
    )
    if (summary.isNotEmpty()) {
        OpalText(summary, fontSize = 12.sp, color = OpalPalette.TextSecondary)
    }
    if (activated) {
        val targets = listOf(stringResource(R.string.labs_host_target), stringResource(R.string.labs_external_target))
        val disabled = if (state.pending || !connected) targets.indices.toSet() else emptySet()
        OpalText(stringResource(R.string.labs_pen_target), fontSize = 13.sp)
        OpalSegmentedRow(targets, if (state.penExternal) 1 else 0, onSelect = {
            BetaPeripheralLockClient.setRouting(it == 1, state.touchExternal)
        }, disabledIndices = disabled)
        OpalText(stringResource(R.string.labs_touch_target), fontSize = 13.sp)
        OpalSegmentedRow(targets, if (state.touchExternal) 1 else 0, onSelect = {
            BetaPeripheralLockClient.setRouting(state.penExternal, it == 1)
        }, disabledIndices = disabled)
        LabNote(R.string.labs_peripheral_targets_hint)
    }
}

@Composable
internal fun LabsResetDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    OpalPortalDialog(modalKey = "restore-labs-preferences", onDismissRequest = onDismiss) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = .44f))
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = onDismiss)
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            MacGlassSectionCard(
                modifier = Modifier.widthIn(max = 410.dp)
                    .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {},
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OpalText(stringResource(R.string.labs_restore), modifier = Modifier.semantics { heading() },
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    LabNote(R.string.labs_restore_confirmation)
                    OpalButton(
                        label = stringResource(R.string.labs_restore_confirm),
                        accent = OpalPalette.AccentDanger,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onConfirm,
                    )
                    OpalButton(label = stringResource(android.R.string.cancel), onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(), filled = false)
                }
            }
        }
    }
}
