package io.github.lengsukq.opaldesk

import android.os.Parcel
import io.github.lengsukq.opaldesk.compositor.LiveWindowPreviewRegistry
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorSceneParser
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One lease per explicit workspace entry. Call serially; cancel on mode/target changes or input.
 * Never downgrade to ordinary OPEN_WINDOW: it can promote, reparent or restart an existing task.
 */
internal object WorkspaceReplay {
    private val tickets = AtomicLong()

    internal class Lease internal constructor(
        internal val grant: DesktopRenderGrant,
        val initial: CompositorScene,
        internal val allowNonEmpty: Boolean,
    ) {
        internal val ticket = tickets.incrementAndGet()
        internal val issued = mutableMapOf<Int, SavedLayoutWindow>()
        internal val confirmed = mutableMapOf<Int, CompositorWindow>()
        internal var claimed = false
        @Volatile internal var cancelled = false
        val canCreate: Boolean get() = !cancelled && (allowNonEmpty || initial.windows.isEmpty())

        internal fun current() = !cancelled && DesktopSessionCoordinator.isCurrent(grant)
    }

    internal data class Result(val windowId: Int, val reason: String)

    /** Cached sceneFlow and the tolerant UI parser are deliberately not authority for replay or deletion. */
    suspend fun fresh(grant: DesktopRenderGrant, canvasW: Int, canvasH: Int): CompositorScene? =
        withContext(Dispatchers.IO) {
            if (!DesktopSessionCoordinator.isCurrent(grant)) return@withContext null
            val json = BridgeClient.transact(grant.daemon, BridgeProtocol.Tx.WORKSPACE_REPLAY, false,
                { it.writeDesktopGrant(grant); it.writeInt(BridgeProtocol.Replay.SCENE) },
                { if (it.readInt() == 1) it.readString() else null }) ?: return@withContext null
            val scene = CompositorSceneParser.parseAuthoritative(json, canvasW, canvasH) ?: return@withContext null
            if (!DesktopSessionCoordinator.isCurrent(grant)) return@withContext null
            // Publish reservations so a TextureView can attach. Never replace a later Binder callback.
            BridgeClient._sceneFlow.update { prior ->
                if (DesktopSessionCoordinator.isCurrent(grant) && scene.seq >= prior.seq) scene else prior
            }
            scene.takeIf { DesktopSessionCoordinator.isCurrent(grant) && it.seq >= BridgeClient.sceneFlow.value.seq }
        }

    suspend fun begin(grant: DesktopRenderGrant, canvasW: Int, canvasH: Int, allowNonEmpty: Boolean = false): Lease? =
        fresh(grant, canvasW, canvasH)?.let { Lease(grant, it, allowNonEmpty) }

    private fun write(lease: Lease, operation: Int, args: (Parcel) -> Unit = {}): Int? {
        if (!DesktopSessionCoordinator.isCurrent(lease.grant) || lease.cancelled && operation != BridgeProtocol.Replay.CANCEL) return null
        return BridgeClient.transact(lease.grant.daemon, BridgeProtocol.Tx.WORKSPACE_REPLAY, false, { out ->
            out.writeDesktopGrant(lease.grant)
            out.writeInt(operation)
            out.writeLong(lease.ticket)
            args(out)
        }) { it.readInt() }
    }

    private suspend fun read(lease: Lease): CompositorScene? {
        if (!lease.current()) return null
        val scene = fresh(lease.grant, lease.initial.canvasWidth, lease.initial.canvasHeight) ?: return null
        return scene.takeIf { lease.current() && it.canvasDpi == lease.initial.canvasDpi && it.seq >= lease.initial.seq }
    }

    suspend fun create(lease: Lease, entry: SavedLayoutWindow, frame: WindowRect,
                       stillCurrent: () -> Boolean = { true }): Result {
        if (!lease.canCreate || !lease.current() || !stillCurrent()) return Result(-1, "inactive")
        if (entry.minimized || entry.hibernated) return Result(-1, "deferred")
        if (entry.userId < 0 || entry.geometryInstanceSlot !in 0..9999 || frame.isEmpty) return Result(-1, "invalid")
        val scene = read(lease) ?: return Result(-1, "unavailable")
        if (!stillCurrent() || !lease.current()) return Result(-1, "inactive")
        if (!lease.claimed && scene.seq != lease.initial.seq) return Result(-1, "changed")
        for ((id, previous) in lease.confirmed) {
            val current = scene.windows.singleOrNull { it.windowId == id }
            if (current == null || !sameTask(previous, current)) return Result(-1, "changed")
        }
        if (scene.windows.any { sameSlot(it, entry) }) return Result(-1, "existing")
        if (!hasCapacity(scene)) return Result(-1, "budget")
        val flags = (if (!lease.claimed) BridgeProtocol.Replay.FIRST else 0) or
            (if (lease.allowNonEmpty) BridgeProtocol.Replay.ALLOW_NON_EMPTY else 0) or
            (if (entry.independentTask || entry.geometryInstanceSlot > 0) BridgeProtocol.Replay.INDEPENDENT else 0)
        val id = withContext(Dispatchers.IO) {
            write(lease, BridgeProtocol.Replay.CREATE) { out ->
                out.writeString(entry.pkg)
                out.writeString(entry.activityClass)
                out.writeString(entry.presentation)
                out.writeLong(scene.seq)
                out.writeInt(flags)
                out.writeInt(scene.canvasWidth)
                out.writeInt(scene.canvasHeight)
                out.writeInt(scene.canvasDpi)
                out.writeInt(entry.userId)
                out.writeInt(entry.geometryInstanceSlot)
                out.writeInt(frame.left)
                out.writeInt(frame.top)
                out.writeInt(frame.right)
                out.writeInt(frame.bottom)
            }
        }
        if (id == null || id <= 0) {
            val reason = when (id) {
                BridgeProtocol.Replay.CHANGED -> "changed"
                BridgeProtocol.Replay.EXISTS -> "existing"
                BridgeProtocol.Replay.BUDGET -> "budget"
                BridgeProtocol.Replay.INVALID -> "invalid"
                BridgeProtocol.Replay.CONFLICT -> "conflict"
                else -> "unavailable"
            }
            OpalLogStore.i("Replay", "reservation skipped: $reason")
            return Result(-1, reason)
        }
        lease.claimed = true
        lease.issued[id] = entry
        if (!lease.current() || !stillCurrent()) {
            cancel(lease)
            return Result(-1, "inactive")
        }
        read(lease)
        return Result(id, "reserved")
    }

    suspend fun awaitConfirmed(lease: Lease, windowId: Int, stillCurrent: () -> Boolean = { true }): Boolean {
        val entry = lease.issued[windowId] ?: return false
        val ready = withTimeoutOrNull(9_000L) {
            while (lease.current() && stillCurrent()) {
                val scene = read(lease) ?: return@withTimeoutOrNull null
                val window = scene.windows.firstOrNull { it.windowId == windowId } ?: return@withTimeoutOrNull null
                if (!sameSlot(window, entry) || window.isMinimized || window.isHibernated) return@withTimeoutOrNull null
                if (confirmed(scene, window, entry)) {
                    val rendered = withContext(Dispatchers.Main.immediate) {
                        LiveWindowPreviewRegistry.renderedGeneration(windowId)
                    }
                    if (rendered == lease.grant.generation) {
                        // A texture callback can race a task handoff. Recheck the live identity after that callback.
                        val after = read(lease) ?: return@withTimeoutOrNull null
                        if (sameConfirmedTask(after, window, entry, lease.grant.generation, rendered)) {
                            return@withTimeoutOrNull window
                        }
                        return@withTimeoutOrNull null
                    }
                }
                delay(150)
            }
            null
        }
        if (ready == null || !lease.current() || !stillCurrent()) {
            OpalLogStore.i("Replay", "window not confirmed wid=$windowId")
            return false
        }
        lease.confirmed[windowId] = ready
        return true
    }

    suspend fun discard(lease: Lease, windowId: Int) {
        if (windowId !in lease.issued || windowId in lease.confirmed) return
        if (withContext(Dispatchers.IO) { write(lease, BridgeProtocol.Replay.DISCARD) { it.writeInt(windowId) } } == 1) {
            lease.issued.remove(windowId)
            read(lease)
        }
    }

    suspend fun focus(lease: Lease, windowId: Int): Boolean {
        if (lease.initial.windows.isNotEmpty()) return false
        val candidate = lease.confirmed[windowId] ?: return false
        val entry = lease.issued[windowId] ?: return false
        val rendered = withContext(Dispatchers.Main.immediate) { LiveWindowPreviewRegistry.renderedGeneration(windowId) }
        val scene = read(lease) ?: return false
        if (!sameConfirmedTask(scene, candidate, entry, lease.grant.generation, rendered)) return false
        return withContext(Dispatchers.IO) {
            write(lease, BridgeProtocol.Replay.FOCUS) { it.writeLong(scene.seq); it.writeInt(windowId) } == 1
        }
    }

    fun cancel(lease: Lease) {
        if (lease.cancelled) return
        lease.cancelled = true
        BridgeClient.ioExec.execute { write(lease, BridgeProtocol.Replay.CANCEL) }
    }

    internal fun sameSlot(window: CompositorWindow, entry: SavedLayoutWindow): Boolean =
        window.pkg == entry.pkg && window.userId == entry.userId && window.geometryInstanceSlot == entry.geometryInstanceSlot

    internal fun confirmed(scene: CompositorScene, window: CompositorWindow, entry: SavedLayoutWindow): Boolean =
        sameSlot(window, entry) && window.independentTask == (entry.independentTask || entry.geometryInstanceSlot > 0) &&
            window.isLive && !window.isMinimized && window.taskVerified && window.taskId > 0 &&
            scene.windows.none { it.windowId != window.windowId &&
                (it.taskId == window.taskId || it.displayId == window.displayId || sameSlot(it, entry)) }

    private fun sameTask(previous: CompositorWindow, current: CompositorWindow): Boolean =
        previous.windowId == current.windowId && previous.userId == current.userId && previous.pkg == current.pkg &&
            previous.geometryInstanceSlot == current.geometryInstanceSlot && previous.independentTask == current.independentTask &&
            previous.taskId == current.taskId && previous.displayId == current.displayId &&
            previous.displayUniqueId == current.displayUniqueId && current.taskVerified && current.isLive && !current.isMinimized

    internal fun sameConfirmedTask(scene: CompositorScene, previous: CompositorWindow, entry: SavedLayoutWindow,
                                   generation: Long, renderedGeneration: Long): Boolean {
        if (generation <= 0 || generation != renderedGeneration) return false
        val window = scene.windows.singleOrNull { it.windowId == previous.windowId } ?: return false
        return sameTask(previous, window) && confirmed(scene, window, entry)
    }

    internal fun hasCapacity(scene: CompositorScene): Boolean {
        val reserved = scene.windows.count { !it.isMinimized && !it.isHibernated && it.displayId <= 0 }
        return scene.memoryPressure < 2 && scene.activeVdCount + reserved < minOf(scene.maxVdCount, scene.softVdBudget)
    }
}
