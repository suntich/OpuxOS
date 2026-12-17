package io.github.lengsukq.opaldesk.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig

internal enum class HostWorkspaceEntry(
    val mode: WorkspaceLaunchMode,
    @StringRes val title: Int,
    @StringRes val shortTitle: Int,
    @StringRes val detail: Int,
    val glyph: ChromeGlyph,
) {
    DESKTOP(WorkspaceLaunchMode.DESKTOP, R.string.host_mode_desktop, R.string.host_mode_short_desktop,
        R.string.host_mode_desktop_detail, ChromeGlyph.HOME_DESKTOP),
    STAGE(WorkspaceLaunchMode.STAGE, R.string.host_mode_stage, R.string.host_mode_short_stage,
        R.string.host_mode_stage_detail, ChromeGlyph.STAGE_MANAGER),
    MULTITASK(WorkspaceLaunchMode.MULTITASK, R.string.multitask_name, R.string.host_mode_short_multitask,
        R.string.host_mode_multitask_detail, ChromeGlyph.TILE_LEFT);

    val launchGlyph get() = if (this == DESKTOP) ChromeGlyph.EXTERNAL_MONITOR else glyph
}

/** Mode selection only. Launching a workspace is a separate, explicit target action. */
@Composable
internal fun HostWorkspaceModeSelector(
    selectedMode: WorkspaceLaunchMode?, onSelect: (WorkspaceLaunchMode) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    BoxWithConstraints(modifier) {
        val entries = HostWorkspaceEntry.entries
        val gap = if (maxWidth < 260.dp) 6.dp else 8.dp
        val inset = 4.dp
        val textWidth = with(LocalDensity.current) {
            (constraints.maxWidth - gap.roundToPx() * (entries.size - 1)) / entries.size - 2 * inset.roundToPx()
        }
        val measurer = rememberTextMeasurer()
        val labelStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        val accent = OpalPalette.AccentBlue
        val shape = OpalShapes.control
        val glass = LocalDesktopChromeAppearance.current.glass > 0
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            entries.forEach { entry ->
                val selected = entry.mode == selectedMode
                val title = stringResource(entry.title)
                val fits = measurer.measure(title, style = labelStyle, softWrap = false).size.width <= textWidth
                // The hero already supplies the blurred backdrop. Add just a film and rim per tile.
                val film = when {
                    selected -> Modifier.background(OpalPalette.ChipActiveFill).border(1.dp, accent.copy(alpha = .54f), shape)
                    glass -> Modifier.background(OpalPalette.LiquidDockFill).border(.85.dp, OpalPalette.LiquidGlassRim, shape)
                    else -> Modifier.background(OpalPalette.ChipFill).border(.85.dp, OpalPalette.BorderSubtle, shape)
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape).then(film)
                        .semantics { contentDescription = title }
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(entry.mode) })
                        .heightIn(min = 72.dp).padding(horizontal = inset, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OpalGlyphIcon(entry.launchGlyph, tint = when {
                        selected -> accent
                        enabled -> OpalPalette.TextSecondary
                        else -> OpalPalette.TextMuted
                    }, size = 24.dp)
                    OpalText(if (fits) title else stringResource(entry.shortTitle),
                        Modifier.clearAndSetSemantics {}, fontSize = labelStyle.fontSize,
                        color = if (enabled || selected) OpalPalette.TextPrimary else OpalPalette.TextMuted,
                        fontWeight = FontWeight.SemiBold, lineHeight = 18.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
internal fun hostWorkspaceModeLabel(mode: WorkspaceLaunchMode): String =
    stringResource(HostWorkspaceEntry.entries.first { it.mode == mode }.title)

@Composable
internal fun HostWorkspaceModePicker(
    slot: WorkspaceProfileConfig,
    onDismiss: () -> Unit,
    onEnter: (WorkspaceLaunchMode) -> Unit,
    configureDefault: Boolean = false,
) {
    OpalPortalDialog(modalKey = if (configureDefault) "host-slot-startup-mode" else "host-workspace-mode",
        onDismissRequest = onDismiss) {
        Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor).padding(16.dp),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 430.dp).fillMaxWidth()
                    .liquidGlassSurface(OpalShapes.panel, fill = OpalPalette.LiquidPopoverFill,
                        rim = OpalPalette.LiquidGlassRim, elevation = 18.dp)
                    .desktopVerticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OpalText(stringResource(if (configureDefault) R.string.host_mode_default_title else R.string.host_mode_choose),
                    Modifier.semantics { heading() },
                    fontSize = 20.sp, fontWeight = FontWeight.Bold)
                OpalText(stringResource(R.string.host_mode_slot_summary, slot.id + 1, slot.name,
                    hostWorkspaceModeLabel(slot.startupMode)), fontSize = 12.5.sp, color = OpalPalette.TextSecondary)
                OpalText(stringResource(if (configureDefault) R.string.host_mode_default_hint else R.string.host_mode_one_shot),
                    fontSize = 12.sp, color = OpalPalette.TextMuted, modifier = Modifier.padding(bottom = 5.dp))
                HostWorkspaceEntry.entries.forEach { entry ->
                    val isDefault = entry.mode == slot.startupMode
                    Row(
                        Modifier.fillMaxWidth().clip(OpalShapes.card)
                            .background(if (isDefault) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
                            .then(if (configureDefault) Modifier.selectable(
                                selected = isDefault, role = Role.RadioButton, onClick = { onEnter(entry.mode) },
                            ) else Modifier.clickable(role = Role.Button) { onEnter(entry.mode) })
                            .heightIn(min = 57.dp).padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(35.dp).clip(OpalShapes.compact)
                            .background(OpalPalette.AccentBlue.copy(alpha = .13f)),
                            contentAlignment = Alignment.Center) {
                            OpalGlyphIcon(entry.glyph, tint = OpalPalette.AccentBlue, size = 19.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            OpalText(stringResource(entry.title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                color = if (isDefault) OpalPalette.AccentBlue else OpalPalette.TextPrimary)
                            OpalText(stringResource(entry.detail), fontSize = 11.5.sp,
                                color = OpalPalette.TextSecondary)
                        }
                    }
                }
                HostSessionAction(stringResource(android.R.string.cancel), onDismiss, Modifier.fillMaxWidth())
            }
        }
    }
}
