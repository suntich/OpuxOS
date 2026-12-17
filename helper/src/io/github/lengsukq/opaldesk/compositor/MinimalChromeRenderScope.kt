package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.sendWindowActionAsyncImpl

/** Identify the renderer, slot and Stage group without coupling to transient view coordinates. */
internal data class MinimalChromeRenderScope(
    private val owner: WorkspaceBinding,
    private val ui: WorkspaceUiState,
    private val modeRevision: Long,
    private val groupId: Int?,
) {
    fun isCurrent(id: Int): Boolean = ui.workspaceModeRevision == modeRevision && !ui.multitaskRequested &&
        ui.memory.current(owner) && !ui.memory.busy && !ui.memory.switching && !ui.stage.busy &&
        ui.stage.switchRequest == null && ui.stage.moveRequest == null && ui.stage.mergeRequest == null &&
        (!ui.stageRequested || ui.stage.groups?.let {
            it.activeId == groupId && id in it.active.windows && ui.stage.slotRevision == owner.revision
        } == true)

    fun windowGuard(window: CompositorWindow): () -> Boolean = {
        isCurrent(window.windowId) && BridgeClient.sceneFlow.value.visibleWindows.any {
            it.windowId == window.windowId && it.appKey == window.appKey && it.displayId == window.displayId &&
                it.displayUniqueId == window.displayUniqueId && it.taskId == window.taskId && !it.isFullscreen
        }
    }

    fun close(window: CompositorWindow) {
        val expected = MultitaskCloseWindow.forWindow(window) ?: return
        val target = expected.verifiedTarget() ?: return
        BridgeClient.sendWindowActionAsyncImpl(window.windowId, BridgeProtocol.WinAction.CLOSE, owner.grant, verifiedClose = target) { scene ->
            isCurrent(window.windowId) && !BridgeClient.statusFlow.value.restartRequired &&
                scene.visibleWindows.none { it.isFullscreen } && scene.visibleWindows.any {
                    it.isLive && MultitaskCloseWindow.forWindow(it) == expected
                }
        }
    }
}
