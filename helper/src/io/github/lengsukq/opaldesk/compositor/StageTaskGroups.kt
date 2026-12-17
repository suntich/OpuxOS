package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.prefs.StagePreviewMode

/** Deferred members have no virtual display until their group is activated. */
internal data class StageTaskGroup(val id: Int, val name: String, val windows: Set<Int>,
    val deferred: List<SavedLayoutWindow> = emptyList(), val deferredFocusKey: String? = null,
    val previewMode: StagePreviewMode = StagePreviewMode.AUTO) {
    val hasMembers: Boolean get() = windows.isNotEmpty() || deferred.isNotEmpty()
}

internal data class StageTaskGroups(
    val groups: List<StageTaskGroup>,
    val activeId: Int,
    val hiddenByStage: Set<Int> = emptySet(),
    val nextId: Int = 2,
    // Windows from removed groups still belong to this session. They can be resumed
    // from Recents/Dock, but must not be mistaken for new launches during reconciliation.
    val detached: Set<Int> = emptySet(),
) {
    val active: StageTaskGroup get() = groups.first { it.id == activeId }

    fun reconcile(existing: Set<Int>, visible: Set<Int>): StageTaskGroups {
        // An app explicitly opened from Dock/Spotlight belongs to the current group.
        val assigned = groups.flatMap { it.windows }.toSet()
        val retained = (detached intersect existing) - visible
        val adopt = (existing - assigned - retained) + (visible - active.windows)
        return copy(
            detached = retained,
            groups = groups.map { group ->
                group.copy(windows = if (group.id == activeId) {
                    (group.windows intersect existing) + adopt
                } else {
                    (group.windows intersect existing) - adopt
                })
            },
            hiddenByStage = (hiddenByStage intersect existing) - visible,
        )
    }

    fun create(name: String): StageTaskGroups =
        copy(groups = groups + StageTaskGroup(nextId, name, emptySet()), nextId = nextId + 1)

    fun joinUnassigned(ids: Set<Int>, keys: Map<Int, String> = emptyMap()): StageTaskGroups {
        val fresh = ids - groups.flatMap { it.windows }.toSet()
        var target = active
        fresh.sorted().forEach { id ->
            if (keys[id]?.let { StageCatalogDropPolicy.duplicate(target, it, keys) } != true)
                target = target.copy(windows = target.windows + id)
        }
        return copy(groups = groups.map { if (it.id == activeId) target else it }, detached = detached - target.windows)
    }

    fun splitWindow(windowId: Int, name: String): StageTaskGroups {
        if (groups.size >= 16 || groups.none { windowId in it.windows }) return this
        return create(name).moveWindow(windowId, nextId)
    }

    fun reorderTo(id: Int, targetId: Int): StageTaskGroups {
        val from = groups.indexOfFirst { it.id == id }
        val to = groups.indexOfFirst { it.id == targetId }
        return if (from < 0 || to < 0) this else reorder(id, to - from)
    }

    /** Explicitly focusing an inactive group switches to it instead of stealing its windows. */
    fun reconcileDesktop(existing: Set<Int>, visible: Set<Int>, focused: Int?, keys: Map<Int, String> = emptyMap(), name: (Int) -> String): Pair<StageTaskGroups, Int> {
        var next = copy(groups = groups.map { it.copy(windows = it.windows intersect existing) },
            hiddenByStage = (hiddenByStage intersect existing) - visible,
            detached = (detached intersect existing) - visible)
        val fresh = existing - next.groups.flatMap { it.windows }.toSet() - next.detached
        for (id in fresh.sorted()) next = next.openSingle(id, keys, name)
        val target = next.groups.firstOrNull { focused != null && focused in it.windows }?.id
            ?: if (active.hasMembers && !next.active.hasMembers)
                next.groups.firstOrNull { it.id != next.activeId && (it.deferred.isNotEmpty() || it.windows.any { id -> id in next.hiddenByStage }) }?.id ?: next.activeId
            else next.activeId
        return next.copy(groups = next.groups.filter { it.hasMembers || it.id == target || it.id == next.activeId }) to target
    }

    /** Both a fresh launch and an explicit return from Recents own a new single-app group. */
    fun openSingle(id: Int, keys: Map<Int, String>, name: (Int) -> String): StageTaskGroups {
        if (groups.any { id in it.windows }) return this
        if (!active.hasMembers || groups.size >= 16) return admitExisting(id, keys)
        return copy(groups = groups + StageTaskGroup(nextId, name(nextId), setOf(id)),
            nextId = nextId + 1, detached = detached - id)
    }

    /** At capacity use a group without this identity; leave overflow unassigned
     * rather than closing a live app or violating per-group uniqueness. */
    fun admitExisting(id: Int, keys: Map<Int, String>): StageTaskGroups {
        if (groups.any { id in it.windows }) return this
        val target = (listOf(active) + groups.filter { it.id != activeId }).firstOrNull { group ->
            keys[id]?.let { !StageCatalogDropPolicy.duplicate(group, it, keys) } ?: true
        } ?: return this
        return copy(groups = groups.map { if (it.id == target.id) it.copy(windows = it.windows + id) else it },
            detached = detached - id)
    }

    fun rename(id: Int, name: String): StageTaskGroups =
        copy(groups = groups.map { if (it.id == id) it.copy(name = name.trim().take(60).ifBlank { it.name }) else it })

    fun moveWindow(windowId: Int, targetId: Int): StageTaskGroups {
        if (groups.none { it.id == targetId } || windowId !in detached && groups.none { windowId in it.windows }) return this
        return copy(groups = groups.map { it.copy(windows = if (it.id == targetId) it.windows + windowId else it.windows - windowId) },
            detached = detached - windowId)
    }

    fun reorder(id: Int, delta: Int): StageTaskGroups {
        val from = groups.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in groups.indices) return this
        return copy(groups = groups.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** Remove only the named grouping. A parked app stays parked until explicitly selected
     * or Stage exits, and a manually minimized app must never be awakened by this command. */
    fun removeGroup(id: Int): StageTaskGroups? {
        val source = groups.firstOrNull { it.id == id } ?: return null
        val remaining = groups.filterNot { it.id == id }
        if (remaining.none { it.hasMembers }) return null
        val fallback = if (id != activeId) active else {
            val ordered = groups.dropWhile { it.id != id }.drop(1) + groups.takeWhile { it.id != id }.asReversed()
            ordered.firstOrNull { sibling -> sibling.windows.any { it in hiddenByStage } }
                ?: ordered.first { it.hasMembers }
        }
        return copy(groups = remaining, activeId = fallback.id, detached = detached + source.windows)
    }

    /** A fallback group can contain only deferred or manually minimized apps.
     * Offer a manual return without treating removal as consent to launch or unminimize. */
    fun resumeCurrentRequest(visible: Set<Int>): StageGroupSwitchRequest? {
        if (active.windows.any { it in visible }) return null
        val member = active.windows.firstOrNull()
        if (member == null && active.deferred.none(WorkspaceSnapshotPolicy::launchable)) return null
        return StageGroupSwitchRequest(activeId, member)
    }

    /** Reject partial/stale captures without persisting background windows as a new group. */
    fun coversScene(existing: Set<Int>, visible: Set<Int>): Boolean {
        val assigned = groups.flatMap { it.windows }
        return assigned.size + detached.size == existing.size && assigned.toSet() + detached == existing &&
            detached.none { it in visible }
    }

    fun mergeIntoActive(id: Int): StageTaskGroups {
        if (id == activeId) return this
        val source = groups.firstOrNull { it.id == id } ?: return this
        return copy(groups = groups.filterNot { it.id == id }.map {
            if (it.id == activeId) it.copy(windows = it.windows + source.windows, deferred = it.deferred + source.deferred) else it
        })
    }

    /** Repeated key/gesture navigation advances from the newest unconsumed group, not the old view. */
    fun adjacentGroup(queuedGroup: Int?, delta: Int): Int? {
        if (groups.size < 2) return null
        val anchor = groups.indexOfFirst { it.id == queuedGroup }.takeIf { it >= 0 }
            ?: groups.indexOfFirst { it.id == activeId }.takeIf { it >= 0 } ?: return null
        return groups[Math.floorMod(anchor + delta, groups.size)].id
    }

    fun transition(targetId: Int, visible: Set<Int>): StageTransition? {
        val target = groups.firstOrNull { it.id == targetId } ?: return null
        return StageTransition(visible - target.windows, hiddenByStage intersect target.windows)
    }

    fun applied(targetId: Int, minimized: Set<Int>, restored: Set<Int>): StageTaskGroups =
        copy(activeId = targetId, hiddenByStage = (hiddenByStage + minimized) - restored)

    companion object {
        const val NEW_GROUP_TARGET = -1
        fun start(name: String, windows: Set<Int>) = StageTaskGroups(listOf(StageTaskGroup(1, name, windows)), 1)

        fun startDesktop(windows: List<Int>, focused: Int?, visible: Set<Int>, keys: Map<Int, String> = emptyMap(), name: (Int) -> String): StageTaskGroups {
            val activeWindow = focused?.takeIf { it in visible } ?: windows.firstOrNull { it in visible }
            val others = windows.distinct().filter { it != activeWindow }
            val groups = mutableListOf(StageTaskGroup(1, name(1), setOfNotNull(activeWindow)))
            others.take(15).forEachIndexed { index, id ->
                groups.add(StageTaskGroup(index + 2, name(index + 2), setOf(id)))
            }
            var result = StageTaskGroups(groups, 1, nextId = groups.size + 1)
            others.drop(15).forEach { result = result.admitExisting(it, keys) }
            return result
        }
    }
}

internal data class StageTransition(val minimize: Set<Int>, val restore: Set<Int>)

internal object StageSnapPolicy {
    /** Explicit central drop zone in opt-in Stage Manager only; ordinary freeform is unchanged. */
    fun isCenterTarget(x: Float, y: Float, width: Int, height: Int): Boolean =
        width > 0 && height > 0 && x / width in .43f.. .57f && y / height in .40f.. .60f
}
