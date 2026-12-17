package io.github.lengsukq.opaldesk.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.DesktopSessionPhase
import io.github.lengsukq.opaldesk.DesktopStartupModeLock
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchState
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge

@Composable
internal fun observeDesktopStartupModeLock(): DesktopStartupModeLock {
    val phase by DesktopSessionCoordinator.phase.collectAsState()
    val pending by DesktopSessionCoordinator.pendingStarts.collectAsState()
    val physicalPending by ExternalAutoLaunchState.tracker.pending.collectAsState()
    val external by ExternalTrackpadBridge.sessionFlow.collectAsState()
    val remote by BridgeClient.remoteStatusFlow.collectAsState()
    val live by DesktopSessionCoordinator.liveWorkspaceMode.collectAsState()
    return DesktopStartupModeLock.resolve(
        phase, pending.isNotEmpty(), physicalPending, external.isPhysicalActive, remote.hasActiveDesktopCast, live,
    )
}

@Composable
internal fun desktopStartupModeLockHint(lock: DesktopStartupModeLock): String = stringResource(when (lock.phase) {
    DesktopSessionPhase.STARTING -> R.string.host_mode_locked_starting
    DesktopSessionPhase.STOPPING -> R.string.host_mode_locked_stopping
    DesktopSessionPhase.RECOVERING -> R.string.host_mode_locked_recovering
    else -> R.string.host_mode_locked_active
})
