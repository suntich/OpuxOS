package io.github.lengsukq.opaldesk

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import io.github.lengsukq.opaldesk.compositor.ConsoleWorkspaceExit
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus
import io.github.lengsukq.opaldesk.ui.ExitSaveSlotModal
import kotlinx.coroutines.launch

@Composable
internal fun ConsoleExitSaveDialog(
    openWindowCount: Int,
    remote: RemoteStreamStatus,
    external: BridgeService.ExternalDisplayInfo?,
    onDismiss: () -> Unit,
    onCompleteExitApp: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val phase by DesktopSessionCoordinator.phase.collectAsState()
    val current = ConsoleWorkspaceExit.origin(displayTargetKey(remote, external), profile)
    val origin = remember { current }
    var saving by remember { mutableStateOf(false) }
    var changedDuringAction by remember { mutableStateOf(false) }
    fun displayKeyNow() = displayTargetKey(BridgeClient.remoteStatusFlow.value, BridgeService.externalDisplayFlow.value)
    val contentChanged = changedDuringAction || current != origin
    val note = if (origin.canSaveLayout) null else stringResource(when {
        phase == DesktopSessionPhase.ACTIVE && origin.desktop.canReturnToLocal -> R.string.wm_exit_config_only_local
        phase == DesktopSessionPhase.ACTIVE -> R.string.wm_exit_config_only_other
        else -> R.string.wm_exit_config_only
    })

    fun finish(action: suspend () -> Boolean) {
        if (saving || contentChanged) return
        saving = true
        scope.launch {
            if (action()) onCompleteExitApp()
            else {
                saving = false
                changedDuringAction = origin != ConsoleWorkspaceExit.origin(displayKeyNow())
                if (!changedDuringAction) Toast.makeText(ctx, R.string.wm_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val returnToDesktop: (() -> Unit)? =
        if (!origin.canSaveLayout && origin.desktop.canReturnToLocal && !contentChanged) ({
            val resumed = runCatching {
                DesktopSessionCoordinator.returnToLocalDesktop(ctx, origin.desktop)
            }.getOrDefault(false)
            if (resumed) onDismiss() else changedDuringAction = true
        }) else null
    val hint = if (openWindowCount > 0 && note == null)
        stringResource(R.string.exit_app_subtitle_base) + stringResource(R.string.exit_app_subtitle_windows, openWindowCount)
        else stringResource(R.string.exit_app_subtitle_base)

    ExitSaveSlotModal(
        title = stringResource(R.string.exit_app_title),
        subtitle = hint,
        confirmLabel = stringResource(R.string.exit_app_save_and_exit),
        openWindowCount = openWindowCount,
        busy = saving,
        onDismiss = { if (!saving) onDismiss() },
        onExitWithoutSaving = { finish { ConsoleWorkspaceExit.skip(ctx, origin, displayKeyNow()) } },
        onSaveToSlotAndExit = { target, include ->
            finish { ConsoleWorkspaceExit.save(ctx, target, include, origin, ::displayKeyNow) }
        },
        layoutUnavailableMessage = note,
        contentChanged = contentChanged,
        onReturnToDesktop = returnToDesktop,
    )
}

private fun displayTargetKey(remote: RemoteStreamStatus, external: BridgeService.ExternalDisplayInfo?): String =
    ProfileConfigStore.resolveDisplayTarget(
        isExternalMonitor = external != null,
        remoteConnected = remote.connected,
        remotePeerName = remote.peerName,
        externalDisplayName = external?.name.orEmpty(),
        externalWidth = external?.width ?: 0,
        externalHeight = external?.height ?: 0,
        externalNativeWidth = external?.nativeWidth ?: 0,
        externalNativeHeight = external?.nativeHeight ?: 0,
    ).key
