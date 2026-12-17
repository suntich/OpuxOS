package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService as Connection

@Composable
internal fun ProjectionPanel(id: Id, version: Long, zh: Boolean) {
    val status by Connection.status.collectAsState()
    val requester = remember(id) { BringIntoViewRequester() }
    // The plugin center moves a live session above the plugin cards. Reveal the next action
    // after that move, but never reset scroll position as more BLE advertisements arrive.
    LaunchedEffect(id, status.id, status.state) {
        if (status.id == id && status.state in setOf(State.SCANNING, State.PAIRING, State.FAILED)) {
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(requester)) {
        when (id) {
            Id.ICCOA -> CarlinkPanel(version, zh)
            Id.CARPLAY -> CarPlayConnectionPanel(version, zh)
            Id.AIRPLAY -> AirPlayPanel(version, zh)
            else -> Unit
        }
    }
}
