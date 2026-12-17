package io.github.lengsukq.opaldesk.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlin.math.roundToInt

/** A detached text field must not apply a pending IME action to a newly loaded slot. */
internal fun ProfileStoreState.isCurrentDpiSlot(): Boolean {
    val current = ProfileConfigStore.stateFlow.value
    return activeSlotId == current.activeSlotId && loadRevision == current.loadRevision
}

@Composable
internal fun DpiStatusLine(liveDpi: Int?, preference: Int) {
    val description = stringResource(R.string.app_dpi_fixed_hint)
    val status = if (liveDpi != null && liveDpi > 0 && liveDpi != preference) {
        stringResource(R.string.app_dpi_actual, liveDpi) + " · "
    } else ""
    OpalText(status + description, fontSize = 11.sp, color = OpalPalette.TextSecondary)
}

@Composable
internal fun GlobalDpiInput(value: Int, profile: ProfileStoreState, onCommit: (Int) -> Unit) {
    key(profile.activeSlotId, profile.loadRevision) {
        OpalNumericControl(
            value = value.toFloat(), range = ProfileConfigStore.MIN_DPI.toFloat()..ProfileConfigStore.MAX_DPI.toFloat(),
            defaultValue = 240f, suffix = " DPI", step = 1f, exactDpi = true,
            onCommit = { if (profile.isCurrentDpiSlot()) onCommit(it.roundToInt()) },
        )
    }
}

private val dpiPresets = listOf(160, 200, 240, 320, 400)
private val dpiLabels = dpiPresets.map(Int::toString)
private val percentPresets = listOf(75, 100, 125, 150)
private val percentLabels = percentPresets.map { "$it%" }

@Composable
internal fun GlobalDpiPresets(value: Int, onCommit: (Int) -> Unit) {
    OpalSegmentedRow(dpiLabels, dpiPresets.indexOf(value),
        onSelect = { if (dpiPresets[it] != value) onCommit(dpiPresets[it]) })
}

@Composable
internal fun AppScalePresets(preference: Int, onCommit: (Int) -> Unit) {
    // Do not highlight a percentage just because today's DPI happens to match it.
    val selected = percentPresets.indexOfFirst { ProfileConfigStore.encodeAppScalePercent(it) == preference }
    OpalSegmentedRow(percentLabels, selected, onSelect = { onCommit(percentPresets[it]) })
}
