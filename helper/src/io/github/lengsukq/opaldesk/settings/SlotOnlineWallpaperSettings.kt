package io.github.lengsukq.opaldesk.settings

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.prefs.OnlineWallpaperFile
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.WorkspaceSlotAppearance
import io.github.lengsukq.opaldesk.prefs.WorkspaceWallpaper
import io.github.lengsukq.opaldesk.ui.OnlineWallpaperPicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SlotOnlineWallpaperSettings(appearance: WorkspaceSlotAppearance, saveFailed: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var owner by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    val profile by ProfileConfigStore.stateFlow.collectAsState()
    val current = profile.activeSlotId to profile.loadRevision
    LaunchedEffect(current) { if (owner != current) owner = null }
    SlotOnlineWallpaperEntry(appearance.wallpaper == WorkspaceWallpaper.ONLINE) { owner = current }
    val target = owner?.takeIf { it == current } ?: return
    val savedAppearance = profile.workingConfig.appearance
    val currentId = savedAppearance.onlineWallpaperId.takeIf { savedAppearance.wallpaper == WorkspaceWallpaper.ONLINE }
    OnlineWallpaperPicker(onDismiss = { owner = null }, onPicked = { path ->
        owner = null
        val id = OnlineWallpaperFile.idFromPath(ctx, path)
        scope.launch {
            val success = id != null && withContext(Dispatchers.IO) {
                ProfileConfigStore.updateSlotAppearance(ctx, target.first, target.second, false, { true }) {
                    it.copy(wallpaper = WorkspaceWallpaper.ONLINE, onlineWallpaperId = id)
                }
            }
            if (!success) Toast.makeText(ctx, saveFailed, Toast.LENGTH_SHORT).show()
        }
    }, currentId = currentId)
}
