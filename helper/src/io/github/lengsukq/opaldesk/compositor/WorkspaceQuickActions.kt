package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.os.Bundle
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.BridgeService
import io.github.lengsukq.opaldesk.DesktopSessionCoordinator
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.external.ExternalTrackpadPolicy
import io.github.lengsukq.opaldesk.external.TrackpadTargetMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Both local and authenticated cast actions enter the same renderer-local, lease checked queue. */
internal object WorkspaceQuickActions {
    private const val REQUEST_TIMEOUT_MS = 12_000L
    private const val PROVIDER_TIMEOUT_MS = 13_000L
    private val _access = MutableStateFlow<WorkspaceQuickAccess?>(null)
    val access = _access.asStateFlow()
    private val inFlight = Mutex()
    private var endpoint: WorkspaceQuickEndpoint? = null
    private var phone: WorkspaceQuickIssued? = null
    private var cast: Pair<RemoteWorkspaceQuickOrigin, WorkspaceQuickIssued>? = null
    private var lastRemoteCommand: Pair<RemoteWorkspaceQuickOrigin, String>? = null

    fun attach(next: WorkspaceQuickEndpoint) {
        endpoint = next
        _access.value = next.access
        phone = null
        cast = null
        lastRemoteCommand = null
    }

    fun detach(owner: WorkspaceQuickEndpoint) {
        if (endpoint !== owner) return
        endpoint = null
        _access.value = null
        phone = null
        cast = null
        lastRemoteCommand = null
    }

    suspend fun onPhone(access: WorkspaceQuickAccess, command: WorkspaceQuickCommand): WorkspaceQuickResult =
        execute(access, null, command)

    fun onDaemon(extras: Bundle?): Bundle {
        val input = extras ?: return Bundle()
        val requestId = input.getString("requestId").orEmpty()
        val origin = RemoteWorkspaceQuickOrigin(input.getInt("sessionId", -1), input.getInt("displayId", -1),
            input.getLong("generation", 0L))
        val op = WorkspaceQuickOp.entries.firstOrNull { it.wire == input.getString("op") }
        val command = WorkspaceQuickCommand(op ?: WorkspaceQuickOp.SNAPSHOT,
            input.getString("scope").orEmpty(), input.getString("id").orEmpty(), input.getBoolean("confirmed"))
        val result = if (BridgeService.sUserStopping || !origin.valid || op == null || requestId.length !in 1..64) {
            WorkspaceQuickResult(WorkspaceQuickState.UNSUPPORTED)
        } else runBlocking {
            withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                withContext(Dispatchers.Main.immediate) {
                    val identity = origin to requestId
                    if (lastRemoteCommand == identity) WorkspaceQuickResult(WorkspaceQuickState.STALE)
                    else {
                        lastRemoteCommand = identity
                        execute(null, origin, command)
                    }
                }
            } ?: WorkspaceQuickResult(WorkspaceQuickState.FAILED)
        }
        // An unsuccessful command is still a successful IPC delivery. The provider must not retry it.
        return Bundle().apply {
            putBoolean("ok", true)
            putString("result", result.json(requestId))
        }
    }

    private suspend fun execute(access: WorkspaceQuickAccess?, remote: RemoteWorkspaceQuickOrigin?,
        command: WorkspaceQuickCommand): WorkspaceQuickResult {
        val owner = endpoint?.takeIf { it.matches(access, remote) } ?: return WorkspaceQuickResult(WorkspaceQuickState.STALE)
        if (!inFlight.tryLock()) return WorkspaceQuickResult(WorkspaceQuickState.BUSY)
        try {
            val before = owner.boundary() ?: return WorkspaceQuickResult(WorkspaceQuickState.BUSY)
            fun live() = endpoint === owner && owner.matches(access, remote) && owner.boundary(requireSettled = false) == before
            val current = if (remote == null) phone else cast?.takeIf { it.first == remote }?.second
            val status = if (command.op == WorkspaceQuickOp.SNAPSHOT) WorkspaceQuickState.OK
                else current?.select(command, before)?.let { selection ->
                    val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                        owner.execute(before, command.op, selection, remote != null, ::live)
                    } ?: WorkspaceQuickState.PARTIAL
                    if (result == WorkspaceQuickState.OK && live()) owner.markRecent(before, selection)
                    result
                } ?: WorkspaceQuickState.STALE
            if (!live()) return WorkspaceQuickResult(WorkspaceQuickState.STALE)
            val snapshot = owner.boundary()?.let { owner.issue(it, remote != null) }
            if (remote == null) phone = snapshot else cast = snapshot?.let { remote to it }
            return WorkspaceQuickResult(status, snapshot?.snapshot)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RuntimeException) {
            io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.w(
                "WorkspaceQuick", "Command failed: ${failure.javaClass.simpleName}")
            return WorkspaceQuickResult(WorkspaceQuickState.FAILED)
        } finally {
            inFlight.unlock()
        }
    }
}

internal data class WorkspaceQuickAccess(val displayId: Int, val generation: Long, val isRemote: Boolean, val trackpadEpoch: Long)
internal data class RemoteWorkspaceQuickOrigin(val sessionId: Int, val displayId: Int, val generation: Long) {
    val valid get() = sessionId > 0 && displayId > 0 && generation > 0
}

internal class WorkspaceQuickEndpoint(
    val access: WorkspaceQuickAccess,
    private val ui: WorkspaceUiState,
    private val context: Context,
    private val launcher: MultitaskLauncher,
    private val canvasDensity: () -> Float,
) {
    fun matches(access: WorkspaceQuickAccess?, session: RemoteWorkspaceQuickOrigin?): Boolean {
        if (access != null && access != this.access) return false
        if (session != null && (!this.access.isRemote || this.access.generation != session.generation ||
                this.access.displayId != session.displayId)) return false
        if (access == null && session == null || BridgeClient.statusFlow.value.restartRequired) return false
        val remote = BridgeClient.remoteStatusFlow.value
        val external = ExternalTrackpadBridge.sessionFlow.value
        val target = ExternalTrackpadPolicy.resolveTrackpadTarget(remote, external)
        return if (this.access.isRemote) target == TrackpadTargetMode.REMOTE_CAST &&
            remote.desktopDisplayId == this.access.displayId
        else access != null && target != TrackpadTargetMode.NONE && target != TrackpadTargetMode.REMOTE_CAST &&
            external.displayId == this.access.displayId &&
            ExternalTrackpadBridge.currentSessionEpoch() == this.access.trackpadEpoch
    }

    fun boundary(requireSettled: Boolean = true): WorkspaceQuickBoundary? {
        val memory = ui.memory
        val binding = memory.binding?.takeIf { !it.local && it.grant.generation == access.generation && memory.current(it) }
            ?: return null
        if (!ui.workspaceModeResolved || !DesktopSessionCoordinator.isCurrent(binding.grant)) return null
        if (requireSettled && (!memory.settled() || ui.hasAnyOpenOverlay() ||
                ui.stage.switchRequest != null || ui.stage.catalogDrop != null || ui.stage.catalogLaunch != null)) return null
        return WorkspaceQuickBoundary(binding, ui.workMode, ui.workspaceModeRevision)
    }

    private var recentBoundary: WorkspaceQuickBoundary? = null
    private var recent = WorkspaceQuickRecent()

    private fun recents(boundary: WorkspaceQuickBoundary): WorkspaceQuickRecent {
        if (recentBoundary != boundary) {
            recentBoundary = boundary
            recent = WorkspaceQuickRecent()
        }
        return recent
    }

    fun markRecent(boundary: WorkspaceQuickBoundary, selection: WorkspaceQuickSelection) {
        recent = recents(boundary).record(selection)
    }

    fun issue(boundary: WorkspaceQuickBoundary, remote: Boolean): WorkspaceQuickIssued =
        WorkspaceQuickCatalog.snapshot(ui, boundary, BridgeClient.sceneFlow.value, remote,
            io.github.lengsukq.opaldesk.prefs.AppPrefs.getAppLaunchCounts(context), recents(boundary), canvasDensity()) {
            AppCatalogRepository.formatProfileBadge(context, it.profileType, it.userId)
        }

    suspend fun execute(before: WorkspaceQuickBoundary, op: WorkspaceQuickOp, selection: WorkspaceQuickSelection,
        remote: Boolean, live: () -> Boolean): WorkspaceQuickState =
        withContext(DesktopSessionCoordinator.commandContext(before.workspace.grant)) {
            if (!live() || boundary() != before) return@withContext WorkspaceQuickState.BUSY
            WorkspaceQuickExecutor(ui, context, launcher, before, live).execute(op, selection, remote)
        }
}
