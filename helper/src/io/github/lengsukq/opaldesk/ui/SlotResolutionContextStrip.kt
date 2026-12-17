package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeService
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

@Composable
internal fun SlotResolutionContextStrip(
    slots: List<io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig>,
    activeSlotId: Int,
    onSelectSlot: (Int) -> Unit,
) {
    val activeSlot = slots.firstOrNull { it.id == activeSlotId } ?: slots.firstOrNull()
    val cardShape = RoundedCornerShape(13.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(OpalPalette.ChipFill)
            .border(0.75.dp, OpalPalette.BorderHairline, cardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OpalText(
                text = stringResource(R.string.res_binding_slot_header),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = OpalPalette.TextSecondary,
            )
            if (activeSlot != null) {
                OpalStatusBadge(
                    label = formatSlotResolutionSummary(activeSlot, compact = true),
                    color = if (activeSlot.autoCustomResolutionEnabled || activeSlot.externalNative1To1) {
                        OpalPalette.AccentCyan
                    } else {
                        OpalPalette.TextSecondary
                    },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .desktopHorizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            slots.forEach { slot ->
                val selected = slot.id == activeSlotId
                val pillShape = RoundedCornerShape(10.dp)
                Box(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(if (selected) OpalPalette.AccentBlue.copy(alpha = 0.18f) else LocalOpalColors.current.inputBg)
                        .border(
                            width = if (selected) 1.1.dp else 0.7.dp,
                            color = if (selected) OpalPalette.AccentBlue else OpalPalette.BorderHairline,
                            shape = pillShape,
                        )
                        .clickable { onSelectSlot(slot.id) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    OpalText(
                        text = "${slot.id + 1}. ${slot.name}",
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) OpalPalette.AccentBlue else OpalPalette.TextPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun formatSlotResolutionSummary(
    slot: io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig,
    compact: Boolean = false,
): String {
    if (slot.isLocalOnlySlot) {
        return stringResource(R.string.slot_res_local_native)
    }
    val spec = slot.customResolution
    if (slot.autoCustomResolutionEnabled && spec != null) {
        val hzTag = if (spec.fps > 0) "@${spec.fps}Hz" else ""
        val scalingTag = if (slot.externalNative1To1) " · 1:1" else ""
        return "${spec.width}×${spec.height}$hzTag$scalingTag"
    }
    if (slot.externalNative1To1) {
        return stringResource(R.string.slot_res_native_1to1)
    }
    if (!compact && spec != null) {
        val hzTag = if (spec.fps > 0) "@${spec.fps}Hz" else ""
        return stringResource(R.string.slot_res_adaptive_saved, "${spec.width}×${spec.height}$hzTag")
    }
    return stringResource(R.string.display_res_adaptive_edid)
}

/**
 * Centered Liquid Glass Custom Resolution floating window inside DeX Desktop.
 */
@Composable
fun DexCustomResolutionWindow(
    extDisplay: BridgeService.ExternalDisplayInfo?,
    remote: RemoteStreamStatus,
    maxHeight: Dp,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .desktopPanelEntrance()
            .widthIn(max = 580.dp)
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .liquidGlassSurface(
                shape = shape,
                fill = OpalPalette.SolidPopoverFill,
                rim = OpalPalette.SolidPopoverRim,
                elevation = 28.dp,
            )
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                OpalText(text = stringResource(R.string.display_res_section_title), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                OpalText(
                    text = stringResource(R.string.display_res_section_sub),
                    fontSize = 11.sp,
                    color = OpalPalette.TextSecondary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            OpalButton(
                label = stringResource(R.string.common_close),
                compact = true,
                filled = false,
                onClick = onDismiss,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .desktopVerticalScroll(rememberScrollState()),
        ) {
            OutputResolutionSectionContent(
                extDisplay = extDisplay,
                remote = remote,
                compactMode = true,
            )
        }
    }
}
