package io.github.lengsukq.opaldesk.compositor

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.prefs.OnlineWallpaperFile
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.prefs.WorkspaceSlotAppearance
import io.github.lengsukq.opaldesk.prefs.WorkspaceWallpaper
import io.github.lengsukq.opaldesk.ui.OnlineWallpaperPicker
import io.github.lengsukq.opaldesk.ui.*
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun WorkspaceUiState.canOfferSlotAppearance(owner: WorkspaceBinding): Boolean =
    workspaceModeResolved && !multitaskRequested && !memory.busy && consumedLaunchRequest != null &&
        owner.grant.remoteDisplayId <= 0 && memory.current(owner) && !BridgeClient.statusFlow.value.restartRequired &&
        BridgeClient.remoteStatusFlow.value.let { !it.connected && !it.moonlightActive }

@Composable
internal fun WorkspaceChromeOnboarding(
    ui: WorkspaceUiState, profile: ProfileStoreState, owner: WorkspaceBinding, fullscreen: Boolean,
) {
    if (profile.workingConfig.windowChromeStyle != null || fullscreen || !ui.canOfferSlotAppearance(owner)) return

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(owner) { mutableStateOf(false) }
    val failure = stringResource(R.string.window_chrome_save_failed)
    fun persist(appearance: WorkspaceSlotAppearance) {
        if (saving || !ui.canOfferSlotAppearance(owner)) return
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                ProfileConfigStore.updateSlotAppearance(ctx, owner.slot, owner.revision, true, verifyOwner = {
                    ui.canOfferSlotAppearance(owner) && BridgeClient.sceneFlow.value.visibleWindows.none { it.isFullscreen }
                }) { appearance }
            }
            if (!result && ui.canOfferSlotAppearance(owner)) Toast.makeText(ctx, failure, Toast.LENGTH_SHORT).show()
            saving = false
        }
    }

    val initial = profile.workingConfig.appearance.copy(windowChrome = WindowChromeStyle.STANDARD)
    OpalPortalDialog(modalKey = "window-chrome-slot-${owner.slot}-${owner.revision}",
        dismissible = !saving, onDismissRequest = { persist(initial) }) {
        WorkspaceChromeChoice(profile.workingConfig.name, initial, saving, onChoose = ::persist)
    }
}

@Composable
internal fun WorkspaceChromeChoice(
    slotName: String, initial: WorkspaceSlotAppearance, saving: Boolean, onChoose: (WorkspaceSlotAppearance) -> Unit,
) {
    val ctx = LocalContext.current
    var selected by remember(slotName, initial) { mutableStateOf(initial) }
    var showOnline by remember(slotName, initial) { mutableStateOf(false) }
    if (showOnline) OnlineWallpaperPicker(onDismiss = { showOnline = false }, onPicked = { path ->
        OnlineWallpaperFile.idFromPath(ctx, path)?.let {
            selected = selected.copy(wallpaper = WorkspaceWallpaper.ONLINE, onlineWallpaperId = it)
        }
        showOnline = false
    }, currentId = selected.onlineWallpaperId.takeIf { selected.wallpaper == WorkspaceWallpaper.ONLINE })
    WorkspaceSetupGlassSheet(slotName, selected, saving, onPreview = { selected = it },
        onOpenOnline = { showOnline = true }, onSkip = { onChoose(initial) }, onApply = { onChoose(selected) })
}
