package io.github.lengsukq.opaldesk.compositor

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.*
import io.github.lengsukq.opaldesk.*
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull

/** One owner, one entry command, one strict scene lease. A recomposition is never an entry command. */
@Composable
internal fun WorkspaceMemoryCoordinator(ui: WorkspaceUiState, profile: ProfileStoreState, scene: CompositorScene,
    ctx: Context, launch: WorkspaceLaunchRequest?, target: String?, local: Boolean,
    canvasW: Int, canvasH: Int, density: Float) {
    val memory = ui.memory
    val grant = LocalDesktopRenderGrant.current
    val binding = if (grant != null && grant == memory.readyGrant && target != null &&
        profile.loadRevision > 0 && canvasW >= 360 && canvasH >= 360) {
        WorkspaceBinding(grant, profile.activeSlotId, profile.loadRevision, target, local, canvasW, canvasH)
    } else null
    val latestDensity by rememberUpdatedState(density)
    SideEffect { memory.reconcileWarm(scene) }
    DisposableEffect(binding, ui) {
        memory.binding = binding
        if (binding != null) {
            memory.moveToSlot(binding.slot)
            WorkspaceMemoryExit.attach(memory)
        }
        onDispose {
            if (binding != null) {
                memory.epoch++
                memory.activeLease?.let(WorkspaceReplay::cancel)
                memory.draftJob?.cancel()
                memory.close = null
                memory.binding = null
                memory.authoritative = false
                WorkspaceMemoryExit.detach(memory, binding.grant.generation)
            }
        }
    }
    LaunchedEffect(binding, launch) {
        val owner = binding ?: return@LaunchedEffect
        if (!memory.current(owner)) return@LaunchedEffect
        val now = ProfileConfigStore.stateFlow.value
        val ticket = launch?.takeIf { it.sequence != ui.consumedLaunchRequest }?.claim()
        val manualStage = now.stageRestoreRequested || now.pendingStageTemplate != null
        val currentMode = memory.mode.takeIf { ui.workspaceModeResolved }
            ?: DesktopSessionCoordinator.workspaceModeFor(owner.grant)
        val desired = WorkspaceLaunchMode.forRenderer(ticket?.mode, now.workingConfig.startupMode, currentMode, manualStage)
        val explicit = ticket?.explicit?.takeIf { owner.local && now.activeSlotId == owner.slot }
        val manual = if (manualStage && explicit == null && desired == WorkspaceLaunchMode.STAGE)
            WorkspaceSnapshot(desired, stage = now.pendingStageTemplate ?: now.activeSavedSlot.stageWorkspace).checked() else null
        val allowAuto = ticket?.allowAutomatic == true && owner.local &&
            (ui.consumedLaunchRequest != null || memory.epoch == 0L)
        if (ticket != null) ui.consumedLaunchRequest = ticket.sequence
        ui.stage.slotRevision = owner.revision
        ui.stage.failedSlotRevision = null
        ui.stage.failedRestoreGroup = null
        ProfileConfigStore.consumeStageRestore(owner.revision)
        memory.restore(ctx, owner, desired, latestDensity, manual, allowAuto && !manualStage, ticket?.mode != null, explicit = explicit)
        if (!memory.current(owner)) return@LaunchedEffect
        WorkspaceMemoryActions.requests.filterNotNull().collect { request ->
            if (request.slotId != owner.slot || request.generation != owner.grant.generation ||
                !memory.current(owner) || !WorkspaceMemoryActions.consume(request.id)) return@collect
            if ((request.expectedMode != null && memory.mode != request.expectedMode) ||
                (request.expectedRevision != null && owner.revision != request.expectedRevision)) {
                request.completion?.invoke(false)
                return@collect
            }
            memory.restore(ctx, owner, request.snapshot.mode, latestDensity, request.snapshot, false,
                onCompletion = request.completion)
        }
    }
    if (binding != null) {
        // Input can legitimately interrupt hydration or lease acquisition. Re-establish only
        // read access for capture/manual requests; never repeat the consumed launch command.
        LaunchedEffect(binding, memory.busy, memory.authoritative) {
            if (memory.busy || memory.authoritative) return@LaunchedEffect
            repeat(30) {
                delay(120)
                if (!memory.current(binding) || memory.busy) return@LaunchedEffect
                val fresh = binding.fresh() ?: return@repeat
                if (!memory.current(binding) || memory.busy) return@LaunchedEffect
                if (fresh.windows.isNotEmpty()) memory.freeze(fresh)
                memory.authoritative = true
                return@LaunchedEffect
            }
        }
        PublishWorkspace(ctx, memory, binding, scene)
        if (profile.workingConfig.windowChromeStyle == null) {
            WorkspaceChromeOnboarding(ui, profile, binding, scene.visibleWindows.any { it.isFullscreen })
        }
    }
}

private suspend fun WorkspaceMemorySession.restore(ctx: Context, owner: WorkspaceBinding,
    requested: WorkspaceLaunchMode, density: Float, manual: WorkspaceSnapshot?, allowAuto: Boolean,
    explicitMode: Boolean = false, onCompletion: ((Boolean) -> Unit)? = null,
    explicit: HomeWorkspaceChoice? = null) {
    val token = ++operation
    val start = epoch
    val requestedKey = WorkspaceMemoryKey(owner.slot, requested)
    val manualRequest = manual != null
    val job = currentCoroutineContext().job
    var complete = false
    var attempted: WorkspaceSnapshot? = null
    var lease: WorkspaceReplay.Lease? = null
    var selected = requested
    fun valid() = job.isActive && token == operation && current(owner) && epoch == start
    fun active() = valid() && mode == selected
    busy = true
    close = null
    unfreeze()
    draftJob?.cancel()
    WorkspaceMemoryActions.publish(owner.slot, owner.grant.generation, null)
    try {
        withContext(Dispatchers.IO) { WorkspaceMemoryStore.hydrate(ctx) }
        val state = WorkspaceMemoryStore.stateFlow.value
        protectPriorDrafts(owner, state)
        if (!valid()) return
        val entry = state.entry(owner.slot, requested)
        val skipped = allowAuto && entry.skipOnce
        if (skipped) withContext(Dispatchers.IO) { WorkspaceMemoryStore.consumeSkip(ctx, owner.slot, requested) }
        val source = explicit?.resolve(owner.slot, state) ?: manual ?: if (allowAuto && !skipped) state.automatic(owner.slot, requested)?.checked() else null
        if (!valid()) return
        // A manual request may change mode. Release outgoing transient frames *before* leasing;
        // doing so later would invalidate the expected initial scene sequence.
        if (manualRequest) {
            ui.stage.failedSlotRevision = null
            ui.stage.failedRestoreGroup = null
            switching = true
            ui.switchWorkspace(WorkspaceMode.valueOf(requested.name))
        }
        val acquired = withTimeoutOrNull(5_000L) {
            var candidate: WorkspaceReplay.Lease? = null
            while (valid() && candidate == null) {
                if (!ui.stage.busy && !ui.multitask.busy && !ui.multitask.launchInProgress &&
                    (!manualRequest || (ui.stageRequested || ui.stage.groups == null) &&
                        (ui.multitaskRequested || !ui.multitask.ownsFrame))) {
                    candidate = WorkspaceReplay.begin(owner.grant, owner.width, owner.height, allowNonEmpty = manualRequest)
                    if (manualRequest && candidate != null && candidate.initial.windows.any {
                            (!ui.stageRequested && (it.stageParked || it.stageFrame)) ||
                                (!ui.multitaskRequested && it.multitaskFrame == true)
                        }) {
                        WorkspaceReplay.cancel(candidate)
                        candidate = null
                    }
                }
                if (candidate == null) delay(100)
            }
            candidate
        } ?: return
        lease = acquired
        activeLease = acquired
        if (!valid()) return
        authoritative = true
        if (explicit != null && (source == null || acquired.initial.windows.isNotEmpty())) {
            if (acquired.initial.windows.isNotEmpty()) freeze(acquired.initial)
            return
        }
        val decision = WorkspaceSnapshotPolicy.entry(acquired.initial, mode, requested, manualRequest, explicitMode)
        val warm = decision.attached != null
        selected = decision.mode
        switching = true
        ui.switchWorkspace(WorkspaceMode.valueOf(selected.name))
        if (decision.switchesOwner) {
            // A real shortcut outranks left-over ownership. Only unwind old geometry and let
            // the ordinary new mode take over; never restore a saved layout on a warm switch.
            withFrameNanos { }
            complete = withTimeoutOrNull(5_000L) {
                while (active()) {
                    val current = owner.fresh()
                    if (current != null && !ui.stage.busy && !ui.multitask.busy &&
                        (ui.stageRequested || ui.stage.groups == null) &&
                        (ui.multitaskRequested || !ui.multitask.ownsFrame) &&
                        current.windows.none { (!ui.stageRequested && (it.stageParked || it.stageFrame)) ||
                            (!ui.multitaskRequested && it.multitaskFrame == true) }) return@withTimeoutOrNull true
                    delay(100)
                }
                false
            } == true
            if (!complete && active()) {
                ui.switchWorkspace(WorkspaceMode.valueOf(requireNotNull(decision.attached).name))
                freeze(BridgeClient.sceneFlow.value)
            }
            return
        }
        switching = false
        val snapshot = source?.takeIf { it.mode == selected }
        if (ui.stageRequested && !warm) snapshot?.stage?.let { saved ->
            if (StageModePrefs.current(ctx) != saved.config) StageModePrefs.update(ctx) { saved.config }
        }
        // Wait for the selected mode to supply its actual insets, density and rail area.
        withFrameNanos { }
        if (ui.stageRequested && withTimeoutOrNull(2_500L) {
                while (active() && ui.stage.workArea?.let { it.width >= 260 && it.height >= 260 } != true) delay(32)
                active()
            } != true) return
        if (!active()) return
        if (!warm) attempted = snapshot
        complete = applySnapshot(owner, acquired, snapshot, manualRequest, density, ::active)
        if (complete && active()) {
            val recovery = state.entry(owner.slot, selected).draft
            // Keep a previous process's draft intact until the user restores or discards it.
            if (manualRequest) {
                guard(key(selected), false)
                if (recovery != null && recovery == manual) ownDraft[key(selected)] = recovery
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.i("Replay", "restore stopped: " + e.javaClass.simpleName)
    } finally {
        val confirmed = complete && active()
        lease?.let(WorkspaceReplay::cancel)
        if (operation == token) {
            activeLease = null
            switching = false
            if (complete) lastOwner = owner
            if (!complete) {
                guardInterrupted(requestedKey, attempted)
                ui.stage.slotRestore = null
                if ((manualRequest || explicitMode) && valid()) Toast.makeText(ctx, ctx.getString(
                    io.github.lengsukq.opaldesk.R.string.workspace_restore_incomplete), Toast.LENGTH_SHORT).show()
            }
            ProfileConfigStore.finishStageTemplateRestore(owner.revision, complete)
            busy = false
        }
        onCompletion?.invoke(confirmed)
    }
}

/** Structural equality excludes scene sequence, animation frames, surface/snapshot versions and time. */
@Composable
private fun PublishWorkspace(ctx: Context, memory: WorkspaceMemorySession, owner: WorkspaceBinding, scene: CompositorScene) {
    val model by WorkspaceMemoryStore.stateFlow.collectAsState()
    val mode = memory.mode
    val policy = model.entry(owner.slot, mode).policy
    val candidate = if (memory.settled()) memory.capture(ctx, scene) else null
    val close = memory.close
    val empty = scene.windows.isEmpty()
    val protect = memory.protected()
    LaunchedEffect(owner, mode, candidate, empty, close, policy, protect, memory.exiting, memory.busy) {
        if (!memory.current(owner)) return@LaunchedEffect
        WorkspaceMemoryActions.publish(owner.slot, owner.grant.generation, null)
        if (!memory.settled() || candidate == null && (close == null || !empty)) return@LaunchedEffect
        val job = currentCoroutineContext().job
        val ticket = WorkspaceMemoryStore.draftTicket(owner.slot, mode)
        memory.draftJob = job
        fun valid() = job.isActive && memory.current(owner) && memory.settled() && mode == memory.mode
        delay(320)
        if (!valid()) return@LaunchedEffect
        val fresh = owner.fresh() ?: return@LaunchedEffect
        if (!valid() || memory.capture(ctx, fresh) != candidate) return@LaunchedEffect
        if (close != null && close.confirms(mode, fresh, SystemClock.elapsedRealtime()) &&
            memory.ui.stage.groups?.groups.orEmpty().none { it.deferred.isNotEmpty() }) {
            val cleared = withContext(Dispatchers.IO) {
                valid() && WorkspaceMemoryStore.clear(ctx, owner.slot, mode)
            }
            if (cleared && valid()) {
                memory.guard(memory.key(), false)
                memory.dormant.remove(memory.key())
                memory.close = null
            }
            return@LaunchedEffect
        }
        val snapshot = candidate?.copy(savedAtMs = System.currentTimeMillis()) ?: return@LaunchedEffect
        WorkspaceMemoryActions.publish(owner.slot, owner.grant.generation, snapshot, protectedDraft = protect)
        if (protect) return@LaunchedEffect
        snapshot.stage?.let { ProfileConfigStore.updateWorkingStageWorkspace(owner.revision, it) }
        if (policy != WorkspaceMemoryPolicy.CONTINUE) return@LaunchedEffect
        delay(1_000)
        if (!valid() || memory.protected()) return@LaunchedEffect
        val settled = owner.fresh() ?: return@LaunchedEffect
        if (!valid() || memory.capture(ctx, settled) != candidate) return@LaunchedEffect
        // Once the atomic write begins, record its exact ownership even if normal exit cancels
        // this effect in the same frame. cancelAndJoin() will wait for this short critical section.
        withContext(NonCancellable) {
            val written = withContext(Dispatchers.IO) {
                valid() && !memory.protected() && WorkspaceMemoryStore.saveDraft(ctx, owner.slot, snapshot, ticket)
            }
            if (written && memory.binding == owner && owner.valid()) {
                val draft = WorkspaceMemoryStore.stateFlow.value.entry(owner.slot, mode).draft
                if (draft != null && draft.copy(savedAtMs = 0) == candidate)
                    memory.ownDraft[WorkspaceMemoryKey(owner.slot, mode)] = draft
            }
        }
    }
}
