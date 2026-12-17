package io.github.lengsukq.opaldesk.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.cast.PeerAv1Capabilities
import io.github.lengsukq.opaldesk.cast.UsbTetherPeerDetector
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.CastAndCompanionPrefs
import io.github.lengsukq.opaldesk.prefs.DesktopThemePrefs
import io.github.lengsukq.opaldesk.prefs.withDefaultExternalNavigation
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys as Keys

internal enum class LabEntry(val consoleKey: String) {
    OVERVIEW(Keys.LABS),
    USB(Keys.USB_TETHER_BETA),
    AV1(Keys.LABS_AV1),
    EXTERNAL_GESTURES(Keys.LABS_GESTURES),
    PERIPHERAL_ROUTING(Keys.LABS_PERIPHERAL),
    MOONLIGHT(Keys.LABS_MOONLIGHT),
}

/** One set of controls and preference stores for the phone console and DeX settings. */
@Composable
internal fun HostLabsPage(
    connected: Boolean,
    isZh: Boolean,
    onOpenPlugins: () -> Unit,
    anchor: @Composable (LabEntry) -> Modifier,
) {
    val ctx = LocalContext.current
    val gesturePrefs = remember(ctx) { DesktopThemePrefs.observe(ctx) }
    val theme by gesturePrefs.collectAsState()
    val usbEnabled by AppPrefs.usbTetherCastEnabledFlow.collectAsState()
    val av1Enabled by CastAndCompanionPrefs.peerAv1Flow.collectAsState()
    val av1Supported = remember { PeerAv1Capabilities.available() }
    val peripheral = observePeripheralRouting(connected)
    var confirmingReset by remember { mutableStateOf(false) }
    val changed = usbEnabled || av1Enabled || theme != theme.withDefaultExternalNavigation()

    MacGlassSectionCard(modifier = anchor(LabEntry.OVERVIEW), contentPadding = PaddingValues(14.dp)) {
        OpalStatusBadge(label = "Beta", color = OpalPalette.AccentAmber)
        OpalText(text = stringResource(R.string.labs_intro), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        LabNote(R.string.labs_scope)
    }
    ConsoleSectionTitle(stringResource(R.string.labs_cast))
    MacGlassSectionCard(contentPadding = PaddingValues(12.dp)) {
        OpalSwitchRow(
            modifier = anchor(LabEntry.USB),
            title = stringResource(R.string.labs_usb),
            subtitle = stringResource(R.string.labs_usb_hint),
            checked = usbEnabled,
            onCheckedChange = { ctx.setUsbExperiment(it) },
        )
        LabDivider()
        OpalSwitchRow(
            modifier = anchor(LabEntry.AV1),
            title = stringResource(R.string.labs_av1),
            subtitle = stringResource(when {
                av1Supported -> R.string.labs_av1_hint
                av1Enabled -> R.string.labs_av1_saved_unavailable
                else -> R.string.labs_av1_unavailable
            }),
            checked = av1Enabled,
            enabled = av1Supported || av1Enabled, // Allow disabling an existing opt-in after hardware changes.
            onCheckedChange = { if (!it || av1Supported) CastAndCompanionPrefs.setPeerAv1(ctx, it) },
        )
        LabDivider()
        Column(
            modifier = anchor(LabEntry.MOONLIGHT).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            MoonlightSharingSection(connected, isZh, serviceControl = true, onOpenRelated = onOpenPlugins)
        }
    }
    ConsoleSectionTitle(stringResource(R.string.labs_external))
    MacGlassSectionCard(contentPadding = PaddingValues(12.dp)) {
        ExternalNavigationExperiment(ctx, theme, anchor(LabEntry.EXTERNAL_GESTURES))
        LabDivider()
        PeripheralRoutingExperiment(connected, peripheral, anchor(LabEntry.PERIPHERAL_ROUTING))
    }
    MacGlassSectionCard(contentPadding = PaddingValues(12.dp)) {
        OpalButton(
            label = stringResource(R.string.labs_restore),
            modifier = Modifier.fillMaxWidth(),
            filled = false,
            enabled = changed,
            onClick = { confirmingReset = true },
        )
        LabNote(R.string.labs_restore_hint)
    }
    if (confirmingReset) {
        LabsResetDialog(onDismiss = { confirmingReset = false }) {
            confirmingReset = false
            if (AppPrefs.usbTetherCastEnabledFlow.value) ctx.setUsbExperiment(false)
            if (CastAndCompanionPrefs.peerAv1Flow.value) CastAndCompanionPrefs.setPeerAv1(ctx, false)
            DesktopThemePrefs.update(ctx) { it.withDefaultExternalNavigation() }
        }
    }
}

private fun Context.setUsbExperiment(enabled: Boolean) {
    AppPrefs.setUsbTetherCastEnabled(this, enabled)
    if (enabled) {
        UsbTetherPeerDetector.start(this)
        Thread({ BridgeClient.refreshRemoteStatus() }, "OpalUsbPrefRefresh").start()
    } else {
        UsbTetherPeerDetector.stop()
        if (BridgeClient.remoteStatusFlow.value.isUsbTetherOnlyMode) {
            BridgeClient.setWifiStreamEnabledAsync(false)
        }
    }
}
