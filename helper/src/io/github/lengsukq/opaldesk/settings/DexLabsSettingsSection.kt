package io.github.lengsukq.opaldesk.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.ui.HostLabsPage
import io.github.lengsukq.opaldesk.ui.LabEntry
import io.github.lengsukq.opaldesk.ui.settingSearchHighlight

@Composable
internal fun DexLabsSettingsSection(bridge: BridgeClient, isZh: Boolean, onSelect: (SettingId) -> Unit) {
    val status by bridge.statusFlow.collectAsState()
    HostLabsPage(status.connected, isZh, onOpenPlugins = { onSelect(SettingId.PLUGIN_CENTER) }) { entry ->
        Modifier.settingSearchHighlight(when (entry) {
            LabEntry.OVERVIEW -> SettingId.LABS_OVERVIEW
            LabEntry.USB -> SettingId.USB_TETHER
            LabEntry.AV1 -> SettingId.PREFER_AV1
            LabEntry.EXTERNAL_GESTURES -> SettingId.EXTERNAL_GESTURES
            LabEntry.PERIPHERAL_ROUTING -> SettingId.PERIPHERAL_ROUTING
            LabEntry.MOONLIGHT -> SettingId.MOONLIGHT
        })
    }
}
