package io.github.lengsukq.opaldesk

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.search.ConsoleSpotlightState
import io.github.lengsukq.opaldesk.ui.DexImeCatalog
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.WorkstationShortcutCatalog
import io.github.lengsukq.opaldesk.ui.formatCompactResolutionBadge
import java.util.Locale
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.l10n.packString

@Composable
internal fun buildConsoleSpotlightState(
    status: io.github.lengsukq.opaldesk.protocol.DaemonStatus,
    scene: io.github.lengsukq.opaldesk.protocol.CompositorScene,
    remote: io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus,
    extDisplay: BridgeService.ExternalDisplayInfo?,
    trustedPeerCount: Int,
    imeState: io.github.lengsukq.opaldesk.protocol.DexImeRuntimeState,
    peerRole: OpalPeerCastMutex.CastRoleState,
    profileState: io.github.lengsukq.opaldesk.prefs.ProfileStoreState,
    themeMode: Int,
    extUiScale: Float,
    trackpadSens: Float,
    customWallpaperPath: String,
    globalShortcutsEnabled: Boolean,
    disabledShortcutIds: Set<String>,
    dexImeDisplayMode: Int,
    dexLockedImeId: String,
    autoBridgeImeOnCast: Boolean,
    audioRouteMode: Int,
    usbTetherEnabled: Boolean,
    callControlEnabled: Boolean,
    bleNearbyEnabled: Boolean,
    notifAccessGranted: Boolean,
    currentVersion: String,
    availableReleaseTag: String?,
): ConsoleSpotlightState {
    val working = profileState.workingConfig
    val activeSlot = profileState.activeSavedSlot
    val activeShortcuts = WorkstationShortcutCatalog.countActiveGlobalShortcuts(
        globalShortcutsEnabled,
        disabledShortcutIds,
    )
    val backendShort = when (status.inputBackendMode) {
        BridgeProtocol.InputBackend.SYSTEM -> stringResource(R.string.settings_backend_system)
        BridgeProtocol.InputBackend.UHID -> "UHID"
        else -> stringResource(R.string.common_auto)
    }
    val effectiveQuota = status.maxVdCount.takeIf { it > 0 } ?: working.maxVdCount
    return ConsoleSpotlightState(
        connected = status.connected,
        rootEnhanced = status.rootEnhanced,
        windowCount = scene.windows.size,
        remoteConnected = remote.connected,
        lanShareActive = remote.isLanShareActive && !peerRole.isReceiving,
        lanEndpoint = remote.lanEndpoint,
        extDisplaySummary = extDisplay?.let { "${it.name} · ${it.width}×${it.height} @ ${it.refreshRateHz}Hz" }.orEmpty(),
        themeModeLabel = when (themeMode) {
            AppPrefs.THEME_DARK -> stringResource(R.string.common_dark)
            AppPrefs.THEME_SYSTEM -> stringResource(R.string.common_follow_system)
            else -> stringResource(R.string.common_light)
        },
        targetFpsLabel = if (status.targetFps > 0) "${status.targetFps}Hz" else stringResource(R.string.common_auto),
        uiScaleLabel = "${(extUiScale * 100f).roundToInt()}%",
        resolutionSummary = when {
            extDisplay != null -> formatCompactResolutionBadge(extDisplay.width, extDisplay.height, extDisplay.refreshRateHz)
            remote.connected -> formatCompactResolutionBadge(remote.width, remote.height, (remote.fpsX100 / 100f).roundToInt().coerceAtLeast(24))
            !activeSlot.isLocalOnlySlot && activeSlot.autoCustomResolutionEnabled && activeSlot.customResolution != null ->
                formatCompactResolutionBadge(activeSlot.customResolution.width, activeSlot.customResolution.height, activeSlot.customResolution.fps)
            !activeSlot.isLocalOnlySlot && activeSlot.externalNative1To1 -> stringResource(R.string.slot_res_native_1to1)
            else -> stringResource(R.string.display_res_adaptive_edid)
        },
        perAppDpiSummary = when {
            working.appCustomDpis.isNotEmpty() -> stringResource(R.string.display_dpi_custom_count, working.appCustomDpis.size)
            working.globalCustomDpi > 0 -> stringResource(R.string.display_dpi_global_val, working.globalCustomDpi)
            else -> stringResource(R.string.display_dpi_auto)
        },
        peripheralsSummary = if (customWallpaperPath.isNotBlank()) {
            stringResource(R.string.display_album_wallpaper_short, String.format(Locale.US, "%.2f×", trackpadSens))
        } else {
            String.format(Locale.US, "%.2f×", trackpadSens)
        },
        imeSummary = if (dexLockedImeId.isNotBlank()) {
            DexImeCatalog.fallbackLabelForImeId(dexLockedImeId).substringBefore(" (").take(10)
        } else {
            DexImeCatalog.displayModeTitle(dexImeDisplayMode)
        },
        shortcutsSummary = if (!globalShortcutsEnabled || activeShortcuts == 0) {
            stringResource(R.string.common_disabled)
        } else {
            stringResource(R.string.display_shortcuts_active_count, activeShortcuts)
        },
        notifAccessGranted = notifAccessGranted,
        callControlEnabled = callControlEnabled,
        bleNearbyEnabled = bleNearbyEnabled,
        slotSummary = stringResource(R.string.settings_slot_named, profileState.activeSlotId + 1, activeSlot.name.take(6)),
        audioSummary = stringResource(if (audioRouteMode == BridgeProtocol.AudioRoute.SPLIT_BY_APP) R.string.settings_audio_sum_split else R.string.settings_audio_sum_all),
        usbTetherEnabled = usbTetherEnabled,
        inputBackendSummary = stringResource(R.string.settings_engine_lowlevel_summary, backendShort, effectiveQuota),
        currentVersion = currentVersion,
        availableReleaseTag = availableReleaseTag,
        hostScreenOff = status.hostScreenOff,
        trustedPeerCount = trustedPeerCount,
    )
}

@Composable
internal fun ConsoleBlackoutWakeOverlay() {
    val ctx = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        BridgeClient.setHostScreenPowerAsync(true) { ok ->
                            if (ok) {
                                Toast.makeText(ctx, ctx.packString(R.string.toast_host_screen_on), Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OpalText(
                text = stringResource(R.string.blackout_overlay_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.28f),
            )
            OpalText(
                text = stringResource(R.string.blackout_overlay_hint),
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.20f),
            )
        }
    }
}
