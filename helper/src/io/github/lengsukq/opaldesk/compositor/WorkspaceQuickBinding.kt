package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge

/** Use the active canvas owner; the phone controller must never be able to fall back to Display 0. */
@Composable
internal fun WorkspaceQuickBinding(ui: WorkspaceUiState, enabled: Boolean, displayId: Int, casting: Boolean, density: Float) {
    val ctx = LocalContext.current.applicationContext
    val grant = LocalDesktopRenderGrant.current
    val ownership by ExternalTrackpadBridge.ownershipFlow.collectAsState()
    val access = if (enabled && grant != null && displayId > 0 && (if (casting)
            grant.remoteDisplayId == displayId else grant.remoteDisplayId <= 0)) {
        WorkspaceQuickAccess(displayId, grant.generation, casting, ownership.epoch)
    } else null
    val launcher = rememberMultitaskLauncher(ui)
    val latestDensity by rememberUpdatedState(density)
    val endpoint = remember(ui, ctx, launcher, access) { access?.let { WorkspaceQuickEndpoint(it, ui, ctx, launcher) { latestDensity } } }
    DisposableEffect(endpoint) {
        if (endpoint != null) WorkspaceQuickActions.attach(endpoint)
        onDispose { if (endpoint != null) WorkspaceQuickActions.detach(endpoint) }
    }
}
