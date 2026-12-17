package io.github.lengsukq.opaldesk.compositor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.*

@Composable
internal fun MultitaskPresetPreviewPanel(
    title: String, preview: MultitaskPresetPreview, compact: Boolean, onApply: () -> Unit,
) {
    // Keep the draft list and the apply button reachable even with enlarged accessibility text.
    val thumbnail = if (compact) Modifier.size(52.dp, 48.dp) else Modifier.size(92.dp, 72.dp)
    Column(Modifier.fillMaxWidth().workspaceGlass(OpalShapes.card, selected = true)
        .padding(if (compact) 8.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MultitaskDiagram(preview.plan, thumbnail, OpalPalette.AccentBlue, keepAspect = true)
            val details = if (compact) Modifier.heightIn(max = 78.dp).verticalScroll(rememberScrollState()) else Modifier
            Column(Modifier.weight(1f).then(details), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                OpalText(title, fontSize = if (compact) 14.sp else 16.sp, fontWeight = FontWeight.SemiBold)
                OpalText(multitaskPreviewSummary(preview), fontSize = 12.sp, color = OpalPalette.TextSecondary)
                if (preview.isExample || preview.adapted) OpalText(
                    stringResource(if (preview.isExample) R.string.multitask_preview_example else R.string.multitask_preview_adapted),
                    fontSize = 12.sp, color = OpalPalette.TextSecondary,
                )
            }
        }
        WorkspaceAction(stringResource(R.string.multitask_preview_apply), onApply, Modifier.fillMaxWidth(), primary = true)
    }
}

@Composable
internal fun multitaskPreviewSummary(preview: MultitaskPresetPreview): String {
    if (preview.isExample) return stringResource(R.string.multitask_preview_slots, preview.plan.mainCapacity, preview.plan.railCapacity)
    val description = stringResource(R.string.multitask_preview_visible, preview.visibleMains, preview.visiblePreviews)
    return when {
        preview.plan.pages > 1 -> stringResource(R.string.multitask_preview_pages, description, preview.plan.pages)
        preview.hiddenWindows > 0 -> stringResource(R.string.multitask_preview_more, description, preview.hiddenWindows)
        else -> description
    }
}
