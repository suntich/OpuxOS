package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.BackupFormat.json
import io.github.lengsukq.opaldesk.prefs.BackupFormat.parse
import io.github.lengsukq.opaldesk.prefs.BackupFormat.validLabel
import java.util.UUID

/** Only durable, explicitly reusable logical layouts. Never export a live task, class name or another user. */
internal object BackupLayouts {
    private val kinds = mapOf(
        BackupType.DESKTOP_LAYOUT to WorkspaceLaunchMode.DESKTOP,
        BackupType.STAGE_GROUPS to WorkspaceLaunchMode.STAGE,
        BackupType.MULTITASK_LAYOUT to WorkspaceLaunchMode.MULTITASK,
    )
    private val templateId = Regex("[a-zA-Z0-9_-]{1,128}")

    fun handles(type: BackupType) = type in kinds || type == BackupType.TEMPLATES

    fun portable(snapshot: WorkspaceSnapshot): WorkspaceSnapshot? {
        val clean = snapshot.checked() ?: return null
        if (clean.members.any { it.userId != 0 || it.zOrder !in -100_000..100_000 }) return null
        if (clean.stage?.groups?.any { !validLabel(it.name, 60) } == true) return null
        fun strip(window: SavedLayoutWindow) = window.copy(activityClass = "")
        val groups = clean.stage?.groups?.map { it.copy(windows = it.windows.map(::strip)) }
        return clean.copy(
            windows = clean.windows.map(::strip),
            stage = clean.stage?.copy(groups = groups.orEmpty()),
        )
    }

    private fun template(item: SavedTaskLayoutPreset): SavedTaskLayoutPreset? {
        if (!templateId.matches(item.id) || !validLabel(item.name, TaskLayoutPresetCodec.MAX_NAME_LEN) ||
            item.createdAtMs < 0) return null
        val snapshot = portable(item.snapshot) ?: return null
        return item.copy(snapshot = snapshot, windows = snapshot.members)
    }

    private fun fields(state: WorkspaceMemoryState) = parse(WorkspaceMemoryCodec.encode(state))

    fun collect(state: WorkspaceMemoryState): Map<BackupKey, BackupFields> = buildMap {
        val templates = state.templates.mapNotNull(::template)
        if (templates.isNotEmpty()) {
            put(BackupKey(BackupType.TEMPLATES), fields(WorkspaceMemoryState(templates = templates)))
        }
        for ((key, row) in state.records) {
            val snapshot = row.snapshot?.let(::portable) ?: continue
            val type = kinds.entries.first { it.value == key.mode }.key
            val entry = WorkspaceMemoryEntry(snapshot = snapshot)
            put(BackupKey(type, key.slotId), fields(WorkspaceMemoryState(mapOf(key to entry))))
        }
    }

    fun decode(key: BackupKey, data: BackupFields): WorkspaceMemoryState {
        val incoming = requireNotNull(WorkspaceMemoryCodec.decode(json(data)))
        // Re-project using exactly the same export policy. This rejects extra keys, altered identities,
        // launch policies, drafts, mixed slots and content normalized away by the storage codec.
        val canonical = collect(incoming)
        require(canonical.size == 1 && canonical[key] == data)
        return incoming
    }

    fun apply(state: WorkspaceMemoryState, key: BackupKey, data: BackupFields): WorkspaceMemoryState {
        val incoming = decode(key, data)
        if (key.type == BackupType.TEMPLATES) return addTemplates(state, incoming.templates)
        val (target, imported) = incoming.records.entries.single()
        return state.change(target) { old ->
            if (old.draft != null) throw BackupBusy()
            if (old.snapshot?.let(::portable)?.let { fields(WorkspaceMemoryState(
                    mapOf(target to WorkspaceMemoryEntry(snapshot = it)))) } == data) return@change old
            // Never turn an inbound layout into an automatic application launch.
            if (old.policy == WorkspaceMemoryPolicy.TEMPLATE) old.copy(snapshot = imported.snapshot, cleared = false)
            else imported
        }
    }

    private fun addTemplates(
        state: WorkspaceMemoryState,
        templates: List<SavedTaskLayoutPreset>,
    ): WorkspaceMemoryState {
        val result = state.templates.toMutableList()
        for (item in templates) {
            if (result.any { old ->
                    val portable = template(old)?.copy(id = item.id) ?: return@any false
                    fields(WorkspaceMemoryState(templates = listOf(portable))) ==
                        fields(WorkspaceMemoryState(templates = listOf(item)))
                }) continue
            if (result.size >= TaskLayoutPresetCodec.MAX_PRESETS) throw BackupFull()
            // Existing template links (including per-slot launch policy) must keep their old target.
            val conflict = result.any { it.id == item.id }
            result += if (conflict) item.copy(id = "layout_" + UUID.randomUUID()) else item
        }
        return state.withTemplates(result)
    }
}

internal data class BackupState(
    val profiles: ProfileStoreState,
    val memory: WorkspaceMemoryState,
    val globals: Map<BackupType, BackupFields>,
) {
    fun export(): BackupDocument = BackupDocument(buildMap {
        globals.forEach { (type, entry) -> put(BackupKey(type), entry) }
        profiles.slots.forEach { putAll(BackupProfiles.collect(it, memory)) }
        putAll(BackupLayouts.collect(memory))
    })

    fun restore(document: BackupDocument): BackupState {
        require(document.entries.isNotEmpty())
        val slots = profiles.slots.toMutableList()
        var working = profiles.workingConfig
        val preferences = globals.toMutableMap()
        var layouts = memory
        for ((key, data) in document.entries) {
            when {
                BackupLayouts.handles(key.type) -> layouts = BackupLayouts.apply(layouts, key, data)
                key.type.perSlot -> {
                    val source = BackupProfiles.decode(key, data)
                    slots[key.slot] = BackupProfiles.apply(slots[key.slot], key, source)
                    // The daemon may have updated live bounds without marking the working profile dirty.
                    if (profiles.activeSlotId == key.slot) working = BackupProfiles.apply(working, key, source)
                    BackupProfiles.manualMode(key.type)?.let { mode ->
                        layouts = layouts.change(WorkspaceMemoryKey(key.slot, mode)) {
                            if (it.draft != null) throw BackupBusy()
                            it.copy(cleared = false)
                        }
                    }
                }
                else -> preferences[key.type] = BackupPreferences.checked(key.type, data)
            }
        }
        val selected = slots[profiles.activeSlotId]
        val next = when {
            slots == profiles.slots && working == profiles.workingConfig -> profiles
            profiles.activeSavedSlot == selected && working == profiles.workingConfig -> profiles.copy(slots = slots)
            profiles.hasUnsavedChanges || profiles.stageRestoreRequested || profiles.pendingStageTemplate != null ->
                throw BackupBusy()
            else -> profiles.copy(slots = slots, workingConfig = working, loadRevision = profiles.loadRevision + 1)
        }
        if (layouts != memory && WorkspaceMemoryCodec.encode(layouts).toByteArray().size > WorkspaceMemoryCodec.MAX_BYTES)
            throw BackupFull()
        return BackupState(next, layouts, preferences)
    }
}
