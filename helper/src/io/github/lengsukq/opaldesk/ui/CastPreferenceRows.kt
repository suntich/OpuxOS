package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.CastAndCompanionPrefs
import io.github.lengsukq.opaldesk.window.CastDockPreferences

@Composable
internal fun CastAudioQualitySetting() {
    val context = LocalContext.current
    val bitrate by CastAndCompanionPrefs.castAudioBitrateFlow.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OpalText(text = stringResource(R.string.cast_quality_title), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(
                stringResource(R.string.cast_quality_smooth),
                stringResource(R.string.cast_quality_standard),
                stringResource(R.string.cast_quality_high),
            ),
            selectedIndex = CastAndCompanionPrefs.castAudioBitrates.indexOf(bitrate).coerceAtLeast(0),
            onSelect = { BridgeClient.setCastAudioBitrateAsync(context, CastAndCompanionPrefs.castAudioBitrates[it]) },
        )
        OpalText(text = stringResource(R.string.cast_quality_hint), fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
internal fun CastBlackoutModeSetting() {
    val context = LocalContext.current
    val pseudo by CastAndCompanionPrefs.pseudoBlackoutFlow.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OpalText(text = stringResource(R.string.cast_blackout_mode_title), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(stringResource(R.string.cast_blackout_physical), stringResource(R.string.cast_blackout_pseudo)),
            selectedIndex = if (pseudo) 1 else 0,
            onSelect = { BridgeClient.setPseudoBlackoutModeAsync(context, it == 1) },
        )
        OpalText(text = stringResource(R.string.cast_blackout_mode_hint), fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}


@Composable
internal fun CastEdgeDockSetting() {
    val context = LocalContext.current
    val preferences = remember(context) { CastDockPreferences(context) }
    var enabled by remember(preferences) { mutableStateOf(preferences.snapEnabled) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OpalText(text = stringResource(R.string.cast_edge_title), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(stringResource(R.string.cast_edge_off), stringResource(R.string.cast_edge_on)),
            selectedIndex = if (enabled) 1 else 0,
            onSelect = { enabled = it == 1; preferences.snapEnabled = enabled },
        )
        OpalText(text = stringResource(R.string.cast_edge_hint), fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}

@Composable
internal fun CastToolbarVisibilitySetting() {
    val context = LocalContext.current
    val preferences = remember(context) { CastDockPreferences(context) }
    var visible by remember(preferences) { mutableStateOf(preferences.toolbarVisible) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OpalText(text = stringResource(R.string.cast_tools_title), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
        OpalSegmentedRow(
            options = listOf(stringResource(R.string.cast_tools_hide), stringResource(R.string.cast_tools_show)),
            selectedIndex = if (visible) 1 else 0,
            onSelect = { visible = it == 1; preferences.toolbarVisible = visible },
        )
        if (visible) CastHandleSettings(preferences)
        else OpalText(text = stringResource(R.string.cast_tools_hint), fontSize = 11.sp, color = OpalPalette.TextSecondary)
    }
}
