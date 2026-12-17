package io.github.lengsukq.opaldesk.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.WiredRotationPolicy
import io.github.lengsukq.opaldesk.prefs.AppPrefs

@Composable
internal fun WiredDisplayRotationOptions() {
    val ctx = LocalContext.current
    val degrees by AppPrefs.externalRotationDegreesFlow.collectAsState()
    OpalText(text = stringResource(R.string.display_wired_rotation_title), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
    OpalText(text = stringResource(R.string.display_wired_rotation_hint), fontSize = 11.sp, color = OpalPalette.TextMuted)
    OpalSegmentedRow(
        options = WiredRotationPolicy.degrees.map { if (it == 0) stringResource(R.string.display_wired_rotation_off) else "${it}°" },
        selectedIndex = WiredRotationPolicy.rotationIndex(degrees),
        onSelect = { AppPrefs.setExternalRotationDegrees(ctx, WiredRotationPolicy.degrees[it]) },
    )
}
