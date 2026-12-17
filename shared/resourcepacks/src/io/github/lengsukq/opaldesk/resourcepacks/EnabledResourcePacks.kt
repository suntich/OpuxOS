package io.github.lengsukq.opaldesk.resourcepacks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext

/**
 * One projection per app and pack type. Keep verified instances while only the catalog or an
 * unrelated pack changes. Publish on the caller's serial dispatcher; decode off that dispatcher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T : Any> Flow<ResourcePackState>.observeEnabledResourcePacks(
    type: String,
    decode: (ResourcePack) -> T?,
    publish: (List<T>) -> Unit,
) {
    var decoded = emptyMap<ResourcePack, T?>()
    map { state ->
        state.installed.mapNotNull { row -> row.pack.takeIf { row.enabled && it.metadata.type == type } }
    }.distinctUntilChanged().onEach { packs ->
        val retained = decoded.filterKeys(packs::contains)
        if (retained.size != decoded.size) {
            decoded = retained
            // Remove revoked, disabled and replaced content before waiting for any new decode.
            publish(packs.mapNotNull(decoded::get))
        }
    }.collectLatest { packs ->
        val missing = packs.filterNot(decoded::containsKey)
        if (missing.isNotEmpty()) {
            val additions = withContext(Dispatchers.Default) {
                missing.associateWith { pack -> ensureActive(); decode(pack) }
            }
            decoded = decoded + additions
        }
        publish(packs.mapNotNull(decoded::get))
    }
}
