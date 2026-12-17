package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.ui.OpalImeFocusTracker
import io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher

/** Local window chrome shortcuts run before the host forwards keys to the virtual display. */
internal class MinimalWindowKeys(private val ui: WorkspaceUiState, private val grant: DesktopRenderGrant) {
    private val menus = mutableMapOf<Int, () -> Boolean>()
    private var pointer: Pair<Int, () -> Unit>? = null

    fun register(id: Int, open: () -> Boolean) { menus[id] = open }
    fun remove(id: Int) { menus.remove(id); finish(id) }
    fun start(id: Int, cancel: () -> Unit) {
        pointer?.takeIf { it.first != id }?.second?.invoke()
        pointer = id to cancel
    }
    fun finish(id: Int) { if (pointer?.first == id) pointer = null }

    fun handleDown(key: KeyEvent): Boolean {
        if (!DesktopSessionCoordinator.isCurrent(grant) || ui.multitaskRequested) return false
        if (key.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            pointer?.let { (_, cancel) -> pointer = null; cancel(); return true }
            if (ui.windowHeaderMenu?.valid != null) {
                ui.windowHeaderMenu = null
                return true
            }
        }
        if (key.keyCode != KeyEvent.KEYCODE_MENU &&
            !(key.keyCode == KeyEvent.KEYCODE_F10 && key.isShiftPressed)) return false
        if (pointer != null || ui.hasAnyOpenOverlay() || OpalImeFocusTracker.localComposeTextFieldFocused) return false
        val id = BridgeClient.sceneFlow.value.focusedWindow?.windowId ?: return false
        return menus[id]?.invoke() == true
    }
}

@Composable
internal fun rememberMinimalWindowKeys(
    ui: WorkspaceUiState, grant: DesktopRenderGrant?, enabled: Boolean,
): MinimalWindowKeys? {
    if (!enabled || grant == null) return null
    val keys = remember(ui, grant) { MinimalWindowKeys(ui, grant) }
    DisposableEffect(keys) {
        val handler: (KeyEvent) -> Boolean = keys::handleDown
        WorkstationKeyDispatcher.setWindowChromeKeyHandler(handler)
        onDispose { WorkstationKeyDispatcher.clearWindowChromeKeyHandler(handler) }
    }
    return keys
}
