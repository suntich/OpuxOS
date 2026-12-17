package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.input.FrameRatePolicy

private const val CUSTOM = -1
private val targets = FrameRatePolicy.PRESETS + CUSTOM

/** Edits stay local until Apply or IME Done, never renegotiate the stream per keystroke. */
@Composable
internal fun TargetFrameRatePicker(value: Int, slotId: Int? = null, onCommit: (Int) -> Unit) {
    val custom = value !in FrameRatePolicy.PRESETS
    val selected = if (custom) CUSTOM else value
    var editing by remember(value, slotId) { mutableStateOf(false) }
    var draft by remember(value, slotId) { mutableStateOf("") }
    val focus = LocalFocusManager.current
    fun finish(next: Int) {
        if (editing) focus.clearFocus()
        editing = false
        if (value != next) onCommit(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = when {
                width >= 580 -> 9
                width >= 315 -> 5
                width >= 190 -> 3
                else -> 2
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                targets.chunked(columns).forEach { group ->
                    OpalSegmentedRow(
                        options = group.map { fps ->
                            when (fps) {
                                FrameRatePolicy.AUTO -> packStringResource(R.string.common_auto)
                                CUSTOM -> if (custom) "$value FPS" else packStringResource(R.string.target_fps_custom)
                                else -> "$fps"
                            }
                        },
                        selectedIndex = group.indexOf(selected),
                        onSelect = { i ->
                            if (group[i] == CUSTOM) {
                                if (editing) finish(value) else {
                                    draft = if (custom) value.toString() else ""
                                    editing = true
                                }
                            } else finish(group[i])
                        },
                    )
                }
            }
        }
        if (editing) {
            val min = FrameRatePolicy.MIN_TARGET
            val max = FrameRatePolicy.MAX_TARGET
            val parsed = FrameRatePolicy.parseCustom(draft, max)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OpalTextInput(
                    value = draft,
                    onValueChange = { draft = it.take(10) },
                    placeholder = "$min–$max FPS",
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { parsed?.let(::finish) }),
                )
                OpalButton(
                    label = packStringResource(R.string.common_done),
                    onClick = { parsed?.let(::finish) },
                    compact = true,
                    enabled = parsed != null,
                )
            }
            if (parsed == null && draft.isNotEmpty()) {
                OpalText(packStringResource(R.string.target_fps_invalid, min, max), fontSize = 11.sp,
                    color = OpalPalette.AccentDanger)
            }
        }
        FrameRateTargetHint()
    }
}

@Composable
internal fun FrameRateTargetHint() {
    OpalText(packStringResource(R.string.target_fps_hint), fontSize = 11.sp, lineHeight = 15.sp,
        color = OpalPalette.TextMuted)
}
