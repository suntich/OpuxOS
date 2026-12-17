package io.github.lengsukq.opaldesk.prefs

internal data class HomeWorkspaceChoice(
    val slot: Int,
    val mode: WorkspaceLaunchMode,
    val templateId: String? = null,
    val expected: WorkspaceSnapshot? = null,
) {
    fun resolve(activeSlot: Int, state: WorkspaceMemoryState): WorkspaceSnapshot? {
        if (slot != activeSlot) return null
        if (templateId != null) return state.templates.singleOrNull {
            it.id == templateId && it.sourceSlot == slot && it.snapshot.mode == mode
        }?.snapshot?.checked()
        return last(state, slot, mode)?.takeIf { it == expected }?.checked()
    }

    companion object {
        fun last(state: WorkspaceMemoryState, slot: Int, mode: WorkspaceLaunchMode): WorkspaceSnapshot? {
            val entry = state.entry(slot, mode)
            if (entry.cleared || entry.skipOnce) return null
            return entry.draft ?: entry.snapshot
        }
    }
}
