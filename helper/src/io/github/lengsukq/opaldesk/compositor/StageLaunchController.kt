package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.performWindowActionSync
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Shared launch acknowledgement. Allocation is not proof of a running Android task. */
internal object StageLaunchController {
    fun isCurrent(revision: Long?) = BridgeClient.statusFlow.value.connected &&
        ProfileConfigStore.stateFlow.value.loadRevision == revision

    fun confirmed(scene: CompositorScene, id: Int, appKey: String): Boolean {
        val window = scene.windows.firstOrNull { it.windowId == id } ?: return false
        return window.appKey == appKey && window.taskId > 0 && window.displayId > 0 &&
            scene.windows.none { it.windowId != id && (it.taskId == window.taskId || it.displayId == window.displayId) }
    }

    suspend fun awaitConfirmed(id: Int, appKey: String, revision: Long?): Boolean =
        withTimeoutOrNull(9000L) {
            // Observe actual scene and ownership changes, not the next polling tick.
            combine(BridgeClient.sceneFlow, BridgeClient.statusFlow, ProfileConfigStore.stateFlow) { scene, status, profile ->
                when {
                    !status.connected || profile.loadRevision != revision -> false
                    scene.windows.none { it.windowId == id && it.appKey == appKey } -> false
                    confirmed(scene, id, appKey) -> true
                    else -> null
                }
            }.first { it != null }
        } == true

    /** Never destroy a pre-existing session, or a reused ID after disconnect. */
    suspend fun rollback(id: Int, priorIds: Set<Int>, appKey: String, revision: Long?) {
        if (id <= 0 || id in priorIds || !isCurrent(revision)) return
        withContext(NonCancellable + Dispatchers.IO) {
            if (isCurrent(revision) && BridgeClient.sceneFlow.value.windows.any { it.windowId == id && it.appKey == appKey }) {
                BridgeClient.performWindowActionSync(id, BridgeProtocol.WinAction.CLOSE)
                BridgeClient.refreshSceneSnapshot()
            }
        }
    }
}
