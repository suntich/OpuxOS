package io.github.lengsukq.opaldesk.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.SystemHome
import io.github.lengsukq.opaldesk.SystemHomeChoice
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig

@Composable
internal fun SystemHomeSettingsCard(controller: ConsoleNavigationController, slot: WorkspaceProfileConfig) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var isDefault by remember(context) { mutableStateOf(SystemHome.isDefault(context)) }
    var choice by remember(context) { mutableStateOf(SystemHome.choice(context)) }
    val prompt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // A result code is not evidence that the user granted or retained the role.
        isDefault = SystemHome.isDefault(context)
    }
    LaunchedEffect(lifecycle) {
        if (lifecycle == Lifecycle.State.RESUMED) {
            isDefault = SystemHome.isDefault(context)
            choice = SystemHome.choice(context)
        }
    }
    fun save(next: SystemHomeChoice) {
        SystemHome.save(context, next)
        choice = next
    }
    OpalCollapsibleSectionCard(
        title = stringResource(R.string.system_home_title),
        sectionKey = ConsoleSectionKeys.SYSTEM_HOME,
        controller = controller,
        subtitle = when {
            !choice.automatic -> stringResource(R.string.system_home_apps)
            choice.overrideMode == null -> stringResource(R.string.system_home_slot)
            else -> hostWorkspaceModeLabel(requireNotNull(choice.overrideMode))
        },
        summaryText = stringResource(if (isDefault) R.string.system_home_held else R.string.system_home_not_held),
        summaryAccent = if (isDefault) OpalPalette.AccentEmerald else OpalPalette.TextSecondary,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OpalText(stringResource(R.string.system_home_explain), color = OpalPalette.TextSecondary, fontSize = 13.sp)
            if (!isDefault) {
                HostSessionLauncher(stringResource(R.string.system_home_request), ChromeGlyph.HOME_HOUSE,
                    { SystemHome.requestDefault(context) { prompt.launch(it) } }, Modifier.fillMaxWidth())
            }
            HostSessionAction(stringResource(if (isDefault) R.string.system_home_change else R.string.system_home_settings),
                { SystemHome.openChooser(context) }, Modifier.fillMaxWidth())
            OpalSwitchRow(
                title = stringResource(R.string.system_home_auto),
                subtitle = stringResource(R.string.system_home_auto_hint),
                checked = choice.automatic,
                onCheckedChange = { save(choice.copy(automatic = it)) },
            )
            if (choice.automatic) {
                OpalSwitchRow(
                    title = stringResource(R.string.system_home_slot),
                    subtitle = stringResource(R.string.host_mode_slot_summary, slot.id + 1, slot.name,
                        hostWorkspaceModeLabel(slot.startupMode)),
                    checked = choice.overrideMode == null,
                    onCheckedChange = { follow -> save(choice.copy(overrideMode = if (follow) null else slot.startupMode)) },
                )
                HostWorkspaceModeSelector(
                    selectedMode = choice.overrideMode,
                    onSelect = { save(choice.copy(overrideMode = it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OpalText(stringResource(R.string.system_home_mode_hint), color = OpalPalette.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}
