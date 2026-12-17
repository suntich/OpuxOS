package io.github.lengsukq.opaldesk.resourcepacks

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.io.encoding.Base64

private const val STATE_FILE = "installed-v1.json"
private const val MAX_STATE_BYTES = 12 * 1024 * 1024
private const val MAX_INSTALLED = 12
private const val MAX_FLOORS = 128

// HTTP metadata is not part of the signed catalog. Keep only a single header-safe
// validator; malformed/missing hints must never prevent cold loading verified data.
private val httpEntityTag = Regex("(?:W/)?\"[!#-~]*\"")
private fun cacheValidator(value: String?) = value?.takeIf { it.length <= 256 && httpEntityTag.matches(it) }

data class InstalledResourcePack(val pack: ResourcePack, val enabled: Boolean, val canRollback: Boolean)
data class ResourcePackState(val installed: List<InstalledResourcePack>, val catalog: ResourceCatalog?)
internal data class VerifiedPack(val resource: ResourcePack, val envelope: ByteArray) {
    val metadata get() = resource.metadata
    val identity get() = ResourcePackVersion(metadata.id, metadata.versionCode)
}
private data class Installation(
    val current: VerifiedPack, val previous: VerifiedPack? = null, val enabled: Boolean = true,
)
private data class Floor(val version: Long, val hash: String)
private data class CatalogRecord(val catalog: ResourceCatalog, val envelope: ByteArray, val etag: String?)
private data class StoredResources(
    val installs: Map<String, Installation> = emptyMap(),
    val floors: Map<String, Floor> = emptyMap(),
    val catalog: CatalogRecord? = null,
)

/** One app-private state transaction: manifests are re-verified before becoming observable. */
class ResourcePackStore(
    private val directory: File, private val verifier: ResourcePackVerifier, private val target: String,
) {
    private var stored: StoredResources? = null
    private val updates = MutableStateFlow(ResourcePackState(emptyList(), null))
    val state = updates.asStateFlow()

    @Synchronized fun load(): ResourcePackState {
        if (stored == null) publish(read())
        return updates.value
    }

    @Synchronized fun catalogEtag(): String? = current().catalog?.etag

    @Synchronized fun install(envelope: ByteArray, track: String, entry: ResourceCatalogEntry? = null): ResourcePack {
        val state = current()
        val raw = envelope.copyOf()
        val pack = verified(raw)
        val id = pack.metadata.id
        val active = state.installs[id]
        val version = pack.metadata.versionCode
        require(track == pack.metadata.channel && !revoked(pack, state))
        require(active == null || active.current.metadata.type == pack.metadata.type)
        if (entry != null) checkEntry(entry, pack, state)
        val hash = sha256(raw)
        val floor = state.floors[id]
        require(floor == null || version > floor.version || (version == floor.version && hash == floor.hash))
        if (active != null && raw.contentEquals(active.current.envelope)) return active.current.resource
        require(active != null || state.installs.size < MAX_INSTALLED)
        require(floor != null || state.floors.size < MAX_FLOORS)
        val previous = active?.current?.takeIf { it.metadata.versionCode < version && !revoked(it, state) }
        val next = Installation(pack, previous, active?.enabled ?: true)
        commit(state.copy(installs = state.installs + (id to next), floors = state.floors + (id to Floor(version, hash))))
        return pack.resource
    }

    @Synchronized fun setEnabled(id: String, enabled: Boolean) {
        val state = current()
        val row = state.installs[id] ?: error("Resource pack not installed")
        require(!enabled || !revoked(row.current, state))
        commit(state.copy(installs = state.installs + (id to row.copy(enabled = enabled))))
    }

    @Synchronized fun uninstall(id: String) {
        val state = current()
        if (id in state.installs) commit(state.copy(installs = state.installs - id))
    }

    @Synchronized fun rollback(id: String) {
        val state = current()
        val row = state.installs[id] ?: error("Resource pack not installed")
        val previous = row.previous ?: error("No previous verified resource")
        require(!revoked(previous, state))
        commit(state.copy(installs = state.installs + (id to Installation(previous, enabled = row.enabled))))
    }

    @Synchronized fun acceptCatalog(envelope: ByteArray, etag: String? = null): ResourceCatalog {
        val state = current()
        val raw = envelope.copyOf()
        val next = verifier.verifyCatalog(raw)
        val prior = state.catalog
        require(prior == null || next.sequence > prior.catalog.sequence ||
            (next.sequence == prior.catalog.sequence && raw.contentEquals(prior.envelope)))
        require(prior == null || next.revoked.containsAll(prior.catalog.revoked)) { "Revocations cannot be removed" }
        val record = CatalogRecord(next, raw, cacheValidator(etag))
        val installs = state.installs.mapValues { (_, row) ->
            if (row.current.identity !in next.revoked) row
            else row.previous?.takeIf { it.identity !in next.revoked }?.let { Installation(it, enabled = row.enabled) }
                ?: row.copy(previous = null, enabled = false)
        }
        commit(state.copy(catalog = record, installs = installs))
        return next
    }

    private fun verified(raw: ByteArray): VerifiedPack =
        VerifiedPack(verifier.verifyPack(raw), raw).also { require(target in it.metadata.targets) }

    private fun checkEntry(entry: ResourceCatalogEntry, pack: VerifiedPack, state: StoredResources) {
        require(state.catalog?.catalog?.entries?.contains(entry) == true) { "Catalog changed" }
        require(entry.metadata == pack.metadata && entry.size == pack.envelope.size && entry.sha256 == sha256(pack.envelope))
    }

    private fun current(): StoredResources {
        load()
        return checkNotNull(stored)
    }

    private fun revoked(pack: VerifiedPack, state: StoredResources): Boolean =
        state.catalog?.catalog?.revoked?.contains(pack.identity) == true

    private fun publish(state: StoredResources) {
        stored = state
        updates.value = ResourcePackState(state.installs.values.map {
            InstalledResourcePack(it.current.resource, it.enabled && !revoked(it.current, state),
                it.previous?.let { prior -> !revoked(prior, state) } == true)
        }, state.catalog?.catalog)
    }

    private fun commit(state: StoredResources) {
        require(directory.isDirectory || directory.mkdirs())
        val pending = File.createTempFile("resource-", ".pending", directory)
        try {
            val bytes = encode(state).toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_STATE_BYTES)
            FileOutputStream(pending).use { output -> output.write(bytes); output.fd.sync() }
            check(pending.renameTo(File(directory, STATE_FILE))) { "Resource state transaction failed" }
            publish(state)
        } finally {
            if (pending.exists()) pending.delete()
        }
    }

    private fun read(): StoredResources {
        val file = File(directory, STATE_FILE)
        if (!file.exists()) return StoredResources()
        val json = file.inputStream().use { ResourceJson.parse(readResourceBytes(it, MAX_STATE_BYTES), MAX_STATE_BYTES) }
        json.fields(setOf("installs", "floors"), setOf("catalog", "etag"))
        val rows = json.getJSONArray("installs").objects(MAX_INSTALLED)
        val floors = json.getJSONArray("floors").objects(MAX_FLOORS).associate {
            it.fields(setOf("id", "versionCode", "hash"))
            packId(it) to Floor(it.integer("versionCode", versionRange), it.text("hash", 64))
        }
        val installs = rows.map(::decodeInstallation).associateBy { it.current.metadata.id }
        require(installs.size == rows.size)
        require(installs.all { (id, row) ->
            val floor = floors[id] ?: return@all false
            val version = row.current.metadata.versionCode
            version < floor.version || (version == floor.version && sha256(row.current.envelope) == floor.hash)
        })
        val catalog = if (json.has("catalog")) {
            val raw = decodeSaved(json, "catalog")
            CatalogRecord(verifier.verifyCatalog(raw), raw, cacheValidator(json.opt("etag") as? String))
        } else null
        return StoredResources(installs, floors, catalog)
    }

    private fun decodeInstallation(json: JSONObject): Installation {
        json.fields(setOf("current", "enabled"), setOf("previous"))
        val current = verified(decodeSaved(json, "current"))
        val previous = if (json.has("previous")) verified(decodeSaved(json, "previous")) else null
        require(previous == null || (previous.metadata.id == current.metadata.id &&
            previous.metadata.type == current.metadata.type && previous.metadata.versionCode < current.metadata.versionCode))
        val enabled = json.get("enabled") as? Boolean ?: error("Invalid resource enabled state")
        return Installation(current, previous, enabled)
    }

    private fun decodeSaved(json: JSONObject, key: String): ByteArray =
        Base64.decode(json.text(key, MAX_ENVELOPE_BYTES * 2)).also { require(it.size <= MAX_ENVELOPE_BYTES) }

    private fun encode(state: StoredResources): JSONObject {
        fun base64(bytes: ByteArray) = Base64.encode(bytes)
        val rows = state.installs.values.map { row ->
            JSONObject().put("current", base64(row.current.envelope)).put("enabled", row.enabled).apply {
                row.previous?.let { put("previous", base64(it.envelope)) }
            }
        }
        val floors = state.floors.map { (id, floor) ->
            JSONObject().put("id", id).put("versionCode", floor.version).put("hash", floor.hash)
        }
        return JSONObject().put("installs", JSONArray(rows)).put("floors", JSONArray(floors)).apply {
            state.catalog?.let { put("catalog", base64(it.envelope)); it.etag?.let { tag -> put("etag", tag) } }
        }
    }
}

internal fun readResourceBytes(stream: InputStream, limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (true) {
        val count = stream.read(buffer)
        if (count < 0) return output.toByteArray()
        require(count > 0 && output.size() <= limit - count) { "Resource exceeds byte limit" }
        output.write(buffer, 0, count)
    }
}
