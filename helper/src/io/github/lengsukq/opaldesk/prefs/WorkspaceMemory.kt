package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Portable logical layout only. No window/task/display IDs, bitmaps, titles, URIs or Intents. */
data class WorkspaceSnapshot(
    val mode: WorkspaceLaunchMode,
    val windows: List<SavedLayoutWindow> = emptyList(),
    val stage: SavedStageWorkspace? = null,
    val preset: String? = null,
    val order: List<String> = emptyList(),
    val focusKey: String? = null,
    val page: Int = 0,
    val pageAnchor: String? = null,
    val savedAtMs: Long = System.currentTimeMillis(),
    val splitPermille: Int = 0,
) {
    val members: List<SavedLayoutWindow> get() = stage?.groups?.flatMap { it.windows } ?: windows
    internal fun checked(): WorkspaceSnapshot? {
        val isStage = mode == WorkspaceLaunchMode.STAGE
        val multi = mode == WorkspaceLaunchMode.MULTITASK
        if (isStage != (stage != null) || isStage && windows.isNotEmpty()) return null
        val stageData = stage?.let { StageWorkspaceCodec.sanitize(it) }
        if (stageData?.windowCount != stage?.windowCount || stageData?.groups?.size != stage?.groups?.size) return null
        val entries = members
        if (entries.size !in 1..StageWorkspaceCodec.MAX_WINDOWS || entries.any { !it.validMemoryEntry() }) return null
        val keys = entries.mapTo(hashSetOf()) { it.geometryMemoryKey }
        if (!isStage && keys.size != entries.size) return null
        if (multi && (order.size > keys.size || order.distinct().size != order.size || order.any { it !in keys })) return null
        val groups = stageData?.groups?.map { group ->
            group.copy(focusAppKey = group.focusAppKey?.takeIf { focus ->
                group.windows.any { AppProfileKey.format(it.pkg, it.userId) == focus }
            })
        }
        return copy(
            windows = if (isStage) emptyList() else windows.toList(),
            stage = stageData?.copy(groups = groups.orEmpty()),
            focusKey = focusKey?.takeIf { it in keys },
            order = if (multi) order.toList() else emptyList(),
            preset = preset?.takeIf { multi && PRESET.matches(it) },
            splitPermille = if (multi) MultitaskLayoutBook.splitOrAuto(splitPermille) else 0,
            page = if (multi) page.coerceIn(0, StageWorkspaceCodec.MAX_WINDOWS - 1) else 0,
            pageAnchor = pageAnchor?.takeIf { multi && it in keys },
            savedAtMs = savedAtMs.coerceAtLeast(0L),
        )
    }

    private fun SavedLayoutWindow.validMemoryEntry() =
        pkg.length in 1..255 && PACKAGE.matches(pkg) && activityClass.length <= 512 &&
            (activityClass.isEmpty() || CLASS.matches(activityClass)) &&
            userId >= 0 && geometryInstanceSlot in 0..9999 &&
            leftRatio in -0.5f..1f && topRatio in 0f..1f &&
            rightRatio in 0.0001f..1.5f && bottomRatio in 0.0001f..1.2f &&
            rightRatio > leftRatio && bottomRatio > topRatio && presentation in PRESENTATIONS

    private companion object {
        val PACKAGE = Regex("[A-Za-z0-9_]+(?:[.][A-Za-z0-9_]+)*")
        val CLASS = Regex("[A-Za-z0-9_.$]+")
        val PRESET = Regex("[A-Z][A-Z_0-9]{0,39}")
        val PRESENTATIONS = with(BridgeProtocol.Presentation) {
            setOf(FLOATING, MAXIMIZED, SNAP_LEFT, SNAP_RIGHT, SNAP_TL, SNAP_TR, SNAP_BL, SNAP_BR)
        }
    }
}

internal fun WorkspaceProfileConfig.savedSnapshot(mode: WorkspaceLaunchMode): WorkspaceSnapshot? = when (mode) {
    WorkspaceLaunchMode.DESKTOP -> WorkspaceSnapshot(mode, windows = savedLayout, savedAtMs = 0).checked()
    WorkspaceLaunchMode.STAGE -> WorkspaceSnapshot(mode, stage = stageWorkspace, savedAtMs = 0).checked()
    WorkspaceLaunchMode.MULTITASK -> null
}

internal enum class WorkspaceMemoryPolicy { POSITION, CONTINUE, TEMPLATE }
internal data class WorkspaceMemoryKey(val slotId: Int, val mode: WorkspaceLaunchMode)

internal data class WorkspaceMemoryEntry(
    val policy: WorkspaceMemoryPolicy = WorkspaceMemoryPolicy.POSITION,
    val snapshot: WorkspaceSnapshot? = null,
    val cleared: Boolean = false,
    val draft: WorkspaceSnapshot? = null,
    val skipOnce: Boolean = false,
    val templateId: String? = null,
)

internal data class WorkspaceMemoryState(
    val records: Map<WorkspaceMemoryKey, WorkspaceMemoryEntry> = emptyMap(),
    val templates: List<SavedTaskLayoutPreset> = emptyList(),
) {
    fun entry(slotId: Int, mode: WorkspaceLaunchMode): WorkspaceMemoryEntry =
        records[WorkspaceMemoryKey(slotId, mode)] ?: WorkspaceMemoryEntry()

    /** An uncommitted draft is never a startup command, even if the previous exit was clean. */
    fun automatic(slotId: Int, mode: WorkspaceLaunchMode): WorkspaceSnapshot? {
        val entry = entry(slotId, mode)
        if (entry.skipOnce || entry.draft != null) return null
        return when (entry.policy) {
            WorkspaceMemoryPolicy.POSITION -> null
            WorkspaceMemoryPolicy.CONTINUE -> if (entry.cleared) null else entry.snapshot
            WorkspaceMemoryPolicy.TEMPLATE -> templates.firstOrNull { it.id == entry.templateId && it.snapshot.mode == mode }?.snapshot
        }
    }

    fun change(key: WorkspaceMemoryKey, transform: (WorkspaceMemoryEntry) -> WorkspaceMemoryEntry): WorkspaceMemoryState {
        require(key.slotId in 0 until ProfileConfigStore.SLOT_COUNT)
        val old = entry(key.slotId, key.mode)
        val next = transform(old)
        require(!next.cleared || next.snapshot == null)
        require(listOfNotNull(next.snapshot, next.draft).all { it.mode == key.mode })
        require(next.policy != WorkspaceMemoryPolicy.TEMPLATE ||
            templates.any { it.id == next.templateId && it.snapshot.mode == key.mode })
        if (old == next) return this
        return copy(records = records + (key to next))
    }

    /** Losing a template can never silently opt a slot into another layout. */
    fun withTemplates(updated: List<SavedTaskLayoutPreset>) = copy(
        templates = updated,
        records = records.mapValues { (key, row) ->
            if (row.policy == WorkspaceMemoryPolicy.TEMPLATE &&
                updated.none { it.id == row.templateId && it.snapshot.mode == key.mode })
                row.copy(policy = WorkspaceMemoryPolicy.POSITION, templateId = null) else row
        },
    )

    companion object {
        /** One-time migration only. No fallthrough to stale v4 layouts after a clear. */
        fun legacy(slots: List<WorkspaceProfileConfig>, templates: List<SavedTaskLayoutPreset>): WorkspaceMemoryState {
            val records = buildMap {
                for (slot in slots) {
                    if (slot.id !in 0 until ProfileConfigStore.SLOT_COUNT) continue
                    for (mode in listOf(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.STAGE)) {
                        val snapshot = slot.savedSnapshot(mode) ?: continue
                        put(WorkspaceMemoryKey(slot.id, mode), WorkspaceMemoryEntry(
                            policy = if (slot.autoRestoreLayout) WorkspaceMemoryPolicy.CONTINUE else WorkspaceMemoryPolicy.POSITION,
                            snapshot = snapshot,
                        ))
                    }
                }
            }
            val valid = templates.filter {
                it.id.length in 1..128 && it.name.isNotBlank() && it.name.length <= TaskLayoutPresetCodec.MAX_NAME_LEN &&
                    it.snapshot.mode == WorkspaceLaunchMode.DESKTOP && it.snapshot.checked() != null
            }.distinctBy { it.id }.take(TaskLayoutPresetCodec.MAX_PRESETS)
            return WorkspaceMemoryState(records, valid)
        }
    }
}

/** Only the active renderer accepts a manual request. Never persist or replay one after reattachment. */
internal data class LiveWorkspace(val slotId: Int, val generation: Long, val snapshot: WorkspaceSnapshot,
    val protectedDraft: Boolean = false)
internal data class WorkspaceRestoreRequest(val id: Long, val slotId: Int, val snapshot: WorkspaceSnapshot,
    val generation: Long, val expectedMode: WorkspaceLaunchMode?, val expectedRevision: Long?,
    val completion: ((Boolean) -> Unit)?)

internal object WorkspaceMemoryActions {
    private var sequence = 0L
    private val _live = MutableStateFlow<LiveWorkspace?>(null)
    private val _active = MutableStateFlow<Pair<Int, Long>?>(null)
    private val _requests = MutableStateFlow<WorkspaceRestoreRequest?>(null)
    val live = _live.asStateFlow()
    val active = _active.asStateFlow()
    val requests = _requests.asStateFlow()

    @Synchronized fun publish(slotId: Int, generation: Long, snapshot: WorkspaceSnapshot?, protectedDraft: Boolean = false) {
        val owner = slotId to generation
        if (_active.value != owner) _requests.value = null
        _active.value = owner
        val previous = _live.value
        if (snapshot != null && previous?.slotId == slotId && previous.generation == generation &&
            previous.protectedDraft == protectedDraft && snapshot.copy(savedAtMs = previous.snapshot.savedAtMs) == previous.snapshot) return
        _live.value = snapshot?.checked()?.let { LiveWorkspace(slotId, generation, it, protectedDraft) }
    }

    @Synchronized fun release(generation: Long) {
        if (_active.value?.second != generation) return
        _active.value = null
        _requests.value = null
        _live.value = null
    }

    @Synchronized fun request(slotId: Int, snapshot: WorkspaceSnapshot, expectedGeneration: Long? = null,
        expectedMode: WorkspaceLaunchMode? = null, expectedRevision: Long? = null,
        completion: ((Boolean) -> Unit)? = null): Boolean {
        val owner = _active.value ?: return false
        if (slotId != owner.first || _requests.value != null ||
            expectedGeneration != null && expectedGeneration != owner.second) return false
        _requests.value = WorkspaceRestoreRequest(++sequence, slotId, snapshot.checked() ?: return false, owner.second,
            expectedMode, expectedRevision, completion)
        return true
    }

    @Synchronized fun consume(id: Long): Boolean {
        val req = _requests.value?.takeIf { it.id == id } ?: return false
        _requests.value = null
        return _active.value == (req.slotId to req.generation)
    }
}
