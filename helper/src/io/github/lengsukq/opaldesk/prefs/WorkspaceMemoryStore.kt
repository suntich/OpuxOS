package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.atomic.AtomicLongArray
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One app-private file, one writer. A failed write cannot publish a successful save to the UI. */
internal class WorkspaceMemoryFile(private val directory: File) {
    companion object { const val NAME = "opaldesk_workspaces_v1.json" }
    private val file = File(directory, NAME)

    fun read(persistMigration: Boolean = false, legacy: () -> WorkspaceMemoryState): WorkspaceMemoryState {
        if (!file.exists()) {
            val migrated = legacy()
            // Freeze the old profile once, even when it had no layouts. A later manual slot
            // save must not silently turn into an automatic restore on the next cold start.
            if (persistMigration && !write(migrated)) return migrated.copy(records = migrated.records.mapValues { (_, row) ->
                row.copy(policy = WorkspaceMemoryPolicy.POSITION, templateId = null)
            })
            return migrated
        }
        // A corrupt file must never silently re-enable v4 auto-restore.
        return runCatching {
            require(file.length() in 1..WorkspaceMemoryCodec.MAX_BYTES.toLong())
            requireNotNull(WorkspaceMemoryCodec.decode(file.readText()))
        }.getOrDefault(WorkspaceMemoryState())
    }

    fun write(state: WorkspaceMemoryState): Boolean {
        val temp = File(directory, file.name + ".tmp")
        return runCatching {
            val bytes = WorkspaceMemoryCodec.encode(state).toByteArray(Charsets.UTF_8)
            require(bytes.size <= WorkspaceMemoryCodec.MAX_BYTES)
            FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        }.getOrElse { temp.delete(); false }
    }
}

/** Workspace history is independent of working profile edits and daemon geometry memory.
 * Call writes from IO. The synchronized block spans read/modify/fsync/rename/publication. */
internal object WorkspaceMemoryStore : WorkspaceMemoryRepository()

internal open class WorkspaceMemoryRepository(private var storage: WorkspaceMemoryFile? = null) {
    private val mutable = MutableStateFlow(storage?.read { WorkspaceMemoryState() } ?: WorkspaceMemoryState())
    val stateFlow = mutable.asStateFlow()

    private fun WorkspaceSnapshot.stamped(): WorkspaceSnapshot =
        if (savedAtMs > 0) this else copy(savedAtMs = System.currentTimeMillis())

    @Synchronized fun hydrate(ctx: Context?) {
        if (storage != null || ctx == null) return
        val dir = ctx.applicationContext.filesDir
        val disk = WorkspaceMemoryFile(dir)
        val initial = disk.read(persistMigration = true) {
            ProfileConfigStore.hydrate(ctx)
            val old = File(dir, "opaldesk_task_layouts_v1.json")
            val templates = if (old.isFile && old.length() <= WorkspaceMemoryCodec.MAX_BYTES)
                runCatching { TaskLayoutPresetCodec.fromJson(old.readText()) }.getOrDefault(emptyList()) else emptyList()
            WorkspaceMemoryState.legacy(ProfileConfigStore.stateFlow.value.slots, templates)
        }
        storage = disk
        mutable.value = initial
    }

    @Synchronized internal fun publishImport(next: WorkspaceMemoryState) {
        for ((key, value) in next.records) {
            if (mutable.value.records[key] != value) epochs.incrementAndGet(index(key.slotId, key.mode))
        }
        mutable.value = next
    }

    @Synchronized private fun update(ctx: Context?, transform: (WorkspaceMemoryState) -> WorkspaceMemoryState?): Boolean {
        hydrate(ctx)
        val disk = storage ?: return false
        val current = mutable.value
        val next = runCatching { transform(current) }.getOrNull() ?: return false
        if (current == next) return true
        if (!disk.write(next)) return false
        mutable.value = next
        return true
    }

    // A debounce started before a clear/exit cannot resurrect a discarded draft. Reads stay
    // lock-free on the UI thread even while a different slot is syncing to disk.
    private val epochs = AtomicLongArray(ProfileConfigStore.SLOT_COUNT * WorkspaceLaunchMode.entries.size)
    private fun index(slotId: Int, mode: WorkspaceLaunchMode) = slotId * WorkspaceLaunchMode.entries.size + mode.ordinal
    fun draftTicket(slotId: Int, mode: WorkspaceLaunchMode): Long =
        if (slotId in 0 until ProfileConfigStore.SLOT_COUNT) epochs.get(index(slotId, mode)) else -1L

    private fun change(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode, ticket: Long? = null,
        transform: (WorkspaceMemoryEntry) -> WorkspaceMemoryEntry): Boolean =
        update(ctx) { state ->
            if (ticket != null && draftTicket(slotId, mode) != ticket) return@update null
            val next = state.change(WorkspaceMemoryKey(slotId, mode), transform)
            if (ticket == null) epochs.incrementAndGet(index(slotId, mode))
            next
        }

    fun setPolicy(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode,
        policy: WorkspaceMemoryPolicy, templateId: String? = null): Boolean =
        change(ctx, slotId, mode) {
            it.copy(policy = policy, templateId = templateId.takeIf { policy == WorkspaceMemoryPolicy.TEMPLATE },
                skipOnce = false, draft = if (policy == WorkspaceMemoryPolicy.CONTINUE) it.draft else null)
        }

    fun saveDraft(ctx: Context?, slotId: Int, snapshot: WorkspaceSnapshot,
        ticket: Long = draftTicket(slotId, snapshot.mode)): Boolean =
        change(ctx, slotId, snapshot.mode, ticket) {
            require(it.policy == WorkspaceMemoryPolicy.CONTINUE)
            val checked = requireNotNull(snapshot.checked()).stamped()
            // A timestamp alone must not cause disk I/O on each recomposition.
            if (it.draft?.copy(savedAtMs = checked.savedAtMs) == checked) it else it.copy(draft = checked)
        }

    fun saveLast(ctx: Context?, slotId: Int, snapshot: WorkspaceSnapshot): Boolean =
        change(ctx, slotId, snapshot.mode) {
            require(it.policy == WorkspaceMemoryPolicy.CONTINUE)
            it.copy(snapshot = requireNotNull(snapshot.checked()).stamped(), draft = null, cleared = false, skipOnce = false)
        }

    /** Saving a layout explicitly never opts the slot into auto-restore or changes its chosen
     * template. Do not overwrite an interrupted session owned by a different renderer. */
    @Synchronized fun saveExplicit(ctx: Context?, slotId: Int, snapshot: WorkspaceSnapshot,
        expectedDraft: WorkspaceSnapshot?): Boolean =
        change(ctx, slotId, snapshot.mode) { current ->
            require(current.draft == null || current.draft == expectedDraft)
            current.copy(snapshot = requireNotNull(snapshot.checked()).stamped(),
                draft = null, cleared = false, skipOnce = false)
        }

    /** A confirmed user clear is a tombstone. It never deletes a named template or geometry. */
    fun clear(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode): Boolean =
        change(ctx, slotId, mode) { it.copy(snapshot = null, draft = null, cleared = true, skipOnce = false) }

    fun discardDraft(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode): Boolean =
        change(ctx, slotId, mode) { it.copy(draft = null) }

    /** Settle only this session's exact draft. A later save, policy change or clear wins. */
    @Synchronized fun settleDraft(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode,
        expected: WorkspaceSnapshot, promote: Boolean): Boolean {
        hydrate(ctx)
        val entry = mutable.value.entry(slotId, mode)
        if (expected.mode != mode || entry.policy != WorkspaceMemoryPolicy.CONTINUE || entry.draft != expected)
            return false
        return if (promote) saveLast(ctx, slotId, expected) else discardDraft(ctx, slotId, mode)
    }

    fun skipOnce(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode): Boolean =
        change(ctx, slotId, mode) { it.copy(draft = null, skipOnce = true) }

    /** Choosing not to save this session must not discard someone else's interrupted layout. */
    fun skipOnce(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode, expectedDraft: WorkspaceSnapshot?): Boolean =
        change(ctx, slotId, mode) { current ->
            current.copy(draft = current.draft?.takeUnless { it == expectedDraft }, skipOnce = true)
        }

    @Synchronized fun consumeSkip(ctx: Context?, slotId: Int, mode: WorkspaceLaunchMode): Boolean {
        hydrate(ctx)
        if (!mutable.value.entry(slotId, mode).skipOnce) return false
        change(ctx, slotId, mode) { it.copy(skipOnce = false) }
        return true // Fail closed if the disk is full: skip rather than launch against the user's intent.
    }

    fun saveTemplate(ctx: Context?, slotId: Int, snapshot: WorkspaceSnapshot, name: String): SavedTaskLayoutPreset? {
        val clean = name.trim().take(TaskLayoutPresetCodec.MAX_NAME_LEN)
        val checked = snapshot.checked()?.stamped() ?: return null
        if (clean.isEmpty() || slotId !in 0 until ProfileConfigStore.SLOT_COUNT) return null
        val item = SavedTaskLayoutPreset("layout_" + UUID.randomUUID(), clean, System.currentTimeMillis(),
            checked.members, slotId, checked)
        val ok = update(ctx) { state ->
            // Never evict an existing template (another slot may have explicitly selected it).
            if (state.templates.size >= TaskLayoutPresetCodec.MAX_PRESETS) null
            else state.withTemplates(listOf(item) + state.templates)
        }
        return item.takeIf { ok }
    }

    fun renameTemplate(ctx: Context?, id: String, name: String): Boolean = update(ctx) { state ->
        val clean = name.trim().take(TaskLayoutPresetCodec.MAX_NAME_LEN)
        if (clean.isEmpty() || state.templates.none { it.id == id }) null
        else state.withTemplates(state.templates.map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun deleteTemplate(ctx: Context?, id: String): Boolean = update(ctx) { state ->
        if (state.templates.none { it.id == id }) null
        else state.withTemplates(state.templates.filterNot { it.id == id })
    }
}
