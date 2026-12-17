package io.github.lengsukq.opaldesk.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.bar.BarIconStyle
import io.github.lengsukq.opaldesk.bar.BarActionIcon
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.prefs.WorkspaceWallpaper
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.ui.OpalButton
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

@Composable
internal fun SlotIconOptions(selected: BarIconStyle?, enabled: Boolean = true, onSelect: (BarIconStyle?) -> Unit) =
    SlotAppearanceOptions(stringResource(R.string.window_chrome_icon_theme), selected, enabled,
        listOf(null to stringResource(R.string.window_chrome_shared_icons),
            BarIconStyle.CLASSIC to stringResource(R.string.window_chrome_classic_icons),
            BarIconStyle.ROUND to stringResource(R.string.window_chrome_round_icons),
            BarIconStyle.DUO to stringResource(R.string.window_chrome_duo_icons)), onSelect, artwork = { style ->
            Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val tint = OpalPalette.TextPrimary
                BarActionIcon(ChromeGlyph.NOTIFICATIONS, style ?: BarIconStyle.CLASSIC, tint, 14.dp)
                BarActionIcon(ChromeGlyph.SETTINGS, style ?: BarIconStyle.CLASSIC, tint, 14.dp)
            }
        })

@Composable
internal fun SlotWallpaperOptions(selected: WorkspaceWallpaper?, enabled: Boolean = true, onSelect: (WorkspaceWallpaper?) -> Unit) =
    SlotAppearanceOptions(stringResource(R.string.window_chrome_wallpaper), selected, enabled,
        listOf(null to stringResource(R.string.window_chrome_shared_wallpaper),
            WorkspaceWallpaper.GLACIER to stringResource(R.string.window_chrome_glacier),
            WorkspaceWallpaper.SOLID to stringResource(R.string.window_chrome_solid)), onSelect)

@Composable
internal fun SlotOnlineWallpaperEntry(selected: Boolean, enabled: Boolean = true, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (selected) OpalText(stringResource(R.string.window_chrome_online_selected), fontSize = 11.sp, color = OpalPalette.TextSecondary)
        else Spacer(Modifier.weight(1f))
        OpalButton(stringResource(R.string.window_chrome_browse_online), onClick = onOpen, compact = true, filled = false, enabled = enabled)
    }
}

@Composable
private fun <T> SlotAppearanceOptions(
    label: String, selected: T, enabled: Boolean, options: List<Pair<T, String>>, onSelect: (T) -> Unit,
    artwork: (@Composable (T) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OpalText(label, fontSize = 12.sp, color = OpalPalette.TextSecondary)
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val columns = if (options.size >= 4 && maxWidth < 390.dp) 2 else options.size
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                options.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        row.forEach { (value, name) ->
                            val shape = RoundedCornerShape(10.dp)
                            val active = selected == value
                            Box(Modifier.weight(1f).heightIn(min = 44.dp)
                                .background(if (active) OpalPalette.ChipActiveFill else OpalPalette.ChipFill, shape)
                                .border(1.dp, if (active) OpalPalette.AccentBlue else OpalPalette.BorderSubtle, shape)
                                .selectable(active, enabled, role = Role.RadioButton, onClick = { onSelect(value) })
                                .padding(horizontal = 4.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    artwork?.invoke(value)
                                    OpalText(name, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
