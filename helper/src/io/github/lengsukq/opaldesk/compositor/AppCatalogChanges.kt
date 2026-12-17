package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.AppProfileKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One generation per package event, including an entire work-profile availability change. */
internal class AppCatalogChanges(
    private val clearApps: () -> Unit,
    private val snapshotIconKeys: () -> Set<String>,
    private val removeIcon: (String) -> Unit,
) {
    private val generation = MutableStateFlow(0L)
    val revision = generation.asStateFlow()

    @Synchronized
    fun invalidate(packageNames: Array<out String?>) {
        if (packageNames.isEmpty()) return
        val packages = packageNames.toHashSet()
        val clearAll = packages.any { it.isNullOrBlank() }
        clearApps()
        // Take one LRU snapshot per event, not one per package. Evict every profile of each app.
        for (key in snapshotIconKeys()) {
            if (clearAll || AppProfileKey.parse(key).first in packages) removeIcon(key)
        }
        generation.value += 1
    }

    /** Decoding and PM calls run outside the lock; stale work must not repopulate either cache. */
    @Synchronized
    fun publishIfCurrent(expected: Long, publish: () -> Unit) {
        if (generation.value == expected) publish()
    }
}
