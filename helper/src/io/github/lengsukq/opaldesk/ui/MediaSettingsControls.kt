package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.ui.packText

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.settings.SettingId

/** The host and desktop edit the same preferences. Only an active engine can reject a live change. */
@Composable
internal fun MediaSettingsControls() {
    val ctx = LocalContext.current
    val zh = ctx.resources.configuration.locales[0].language == "zh"
    val status by BridgeClient.statusFlow.collectAsState()
    val route by AppPrefs.audioRouteModeFlow.collectAsState()
    val mic by AppPrefs.remoteMicEnabledFlow.collectAsState()
    val camera by AppPrefs.remoteCameraEnabledFlow.collectAsState()
    val cameraAvailable = status.connected && status.rootEnhanced
    var busy by remember { mutableStateOf(false) }

    fun complete(ok: Boolean, rollback: () -> Unit) {
        busy = false
        if (ok) return
        rollback()
        Toast.makeText(ctx, packText("ui.media_settings_controls.could_not_apply_settings_check.02ada8b5", "Could not apply settings. Check the engine connection and retry.", "引擎未能应用设置，请检查连接后重试。", zh), Toast.LENGTH_SHORT).show()
    }

    fun changeMedia(nextMic: Boolean, nextCamera: Boolean) {
        if (busy) return
        if (!status.connected) {
            AppPrefs.setRemoteMicEnabled(ctx, nextMic)
            return
        }
        val oldMic = mic
        val oldCamera = camera
        busy = true
        BridgeClient.setRemoteMediaConfigAsync(ctx, nextMic, nextCamera) { ok ->
            complete(ok) {
                if (AppPrefs.remoteMicEnabledFlow.value == nextMic) AppPrefs.setRemoteMicEnabled(ctx, oldMic)
                if (AppPrefs.remoteCameraEnabledFlow.value == nextCamera && BridgeClient.statusFlow.value.rootEnhanced)
                    AppPrefs.setRemoteCameraEnabled(ctx, oldCamera)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!status.connected || busy) {
            val message = when {
                busy -> packText("ui.media_settings_controls.applying.a357d9ce", "Applying…", "正在应用…", zh)
                zh -> "引擎未连接，音频偏好将保存在本机。"
                else -> "Engine offline. Audio preferences are saved locally."
            }
            OpalText(message, color = OpalPalette.TextSecondary, fontSize = 12.sp)
        }
        OpalText(stringResource(R.string.settings_audio_mode_label),
            modifier = Modifier.settingSearchHighlight(SettingId.AUDIO_ROUTE), fontSize = 13.sp)
        OpalSegmentedRow(
            options = listOf(stringResource(R.string.settings_audio_opt_all), stringResource(R.string.settings_audio_opt_split)),
            selectedIndex = route,
            onSelect = { mode ->
                if (busy || route == mode) return@OpalSegmentedRow
                if (!status.connected) AppPrefs.setAudioRouteMode(ctx, mode)
                else {
                    val previous = route
                    busy = true
                    BridgeClient.setAudioRouteModeAsync(ctx, mode) { ok ->
                        complete(ok) {
                            if (AppPrefs.audioRouteModeFlow.value == mode) AppPrefs.setAudioRouteMode(ctx, previous)
                        }
                    }
                }
            },
        )
        OpalText(stringResource(if (route == BridgeProtocol.AudioRoute.SPLIT_BY_APP)
            R.string.settings_audio_split_hint else R.string.settings_audio_all_hint),
            color = OpalPalette.TextSecondary, fontSize = 12.sp)
        HostAudioPreferenceSelector()
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.MIC),
            title = stringResource(R.string.settings_mic_title),
            subtitle = stringResource(R.string.settings_mic_sub),
            checked = mic, enabled = !busy,
            onCheckedChange = { changeMedia(it, cameraAvailable && camera) },
        )
        OpalSwitchRow(
            modifier = Modifier.settingSearchHighlight(SettingId.CAMERA),
            title = stringResource(R.string.settings_cam_title),
            subtitle = stringResource(if (cameraAvailable) R.string.settings_cam_sub_ready else R.string.settings_cam_sub_no_root),
            checked = cameraAvailable && camera, enabled = cameraAvailable && !busy,
            onCheckedChange = { changeMedia(mic, it) },
        )
    }
}
