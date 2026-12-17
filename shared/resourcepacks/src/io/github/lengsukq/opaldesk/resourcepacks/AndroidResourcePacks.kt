package io.github.lengsukq.opaldesk.resourcepacks

import android.content.Context
import java.io.File
import java.net.URI
import java.net.URISyntaxException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import kotlin.io.encoding.Base64

private const val SAMPLE_DIRECTORY = "resourcepacks/samples"
private const val SAMPLE_PIN_FILE = "$SAMPLE_DIRECTORY/pin.json"
private const val SAMPLE_CATALOG_FILE = "$SAMPLE_DIRECTORY/catalog.json"

/** The sample key can authorize only exact hashes shipped in the app's own assets. */
object AndroidResourcePacks {
    private data class Bundled(
        val keyId: String, val key: ECPublicKey, val hashes: Set<String>, val entries: List<ResourceCatalogEntry>,
    )
    private data class Deployment(val origin: URI, val keyId: String, val key: ECPublicKey) {
        fun verifier() = ResourcePackVerifier(mapOf(keyId to key))
    }

    private var bundled: Bundled? = null
    private val stores = mutableMapOf<File, ResourcePackStore>()
    private val deployments = mutableMapOf<File, Deployment>()
    private val downloads = mutableMapOf<File, ResourcePackDownloads>()

    /** Supply only compile-time public configuration; blank defaults use bundled assets only. */
    @Synchronized fun configure(context: Context, target: String, origin: String, publicAnchor: String) {
        if (origin.isEmpty() && publicAnchor.isEmpty()) return
        require(origin.isNotBlank() && publicAnchor.isNotBlank())
        val keyId = publicAnchor.substringBefore('=')
        require(keyId.matches(Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,63}")))
        val approvedOrigin = try { URI(origin).also(::validateResourceOrigin) }
        catch (failure: URISyntaxException) { throw IllegalArgumentException("Invalid resource directory origin", failure) }
        val key = try { publicKey(publicAnchor.substringAfter('=', "")) }
        catch (failure: GeneralSecurityException) { throw IllegalArgumentException("Invalid resource verification key", failure) }
        val deployment = Deployment(approvedOrigin, keyId, key)
        deployment.verifier()
        val sample = bundled(context)
        require(keyId != sample.keyId && key.w != sample.key.w)
        val directory = directory(context, target)
        val existing = deployments[directory]
        require(existing == deployment || (existing == null && directory !in stores)) {
            "Configure resource trust before opening the store"
        }
        deployments[directory] = deployment
    }

    @Synchronized fun getDownloads(context: Context, target: String): ResourcePackDownloads? {
        val directory = directory(context, target)
        val config = deployments[directory] ?: return null
        return downloads.getOrPut(directory) { ResourcePackDownloads(config.origin, get(context, target), config.verifier()) }
    }

    @Synchronized fun get(context: Context, target: String): ResourcePackStore {
        val directory = directory(context, target)
        return stores.getOrPut(directory) {
            val sample = bundled(context)
            val keys = mutableMapOf(sample.keyId to sample.key)
            deployments[directory]?.let { keys[it.keyId] = it.key }
            ResourcePackStore(directory, ResourcePackVerifier(keys, mapOf(sample.keyId to sample.hashes)), target)
        }
    }

    @Synchronized fun samples(context: Context, target: String): List<ResourceCatalogEntry> =
        bundled(context).entries.filter { target in it.metadata.targets }

    @Synchronized fun previewSample(context: Context, target: String, id: String): ResourcePack {
        val (entry, bytes) = sampleBytes(context, target, id)
        val trusted = bundled(context)
        val pack = ResourcePackVerifier(mapOf(trusted.keyId to trusted.key), mapOf(trusted.keyId to trusted.hashes))
            .verifyPack(bytes)
        require(pack.metadata == entry.metadata)
        return pack
    }

    @Synchronized fun installSample(context: Context, target: String, id: String): ResourcePack {
        val (entry, bytes) = sampleBytes(context, target, id)
        return get(context, target).install(bytes, entry.metadata.channel)
    }

    private fun sampleBytes(context: Context, target: String, id: String): Pair<ResourceCatalogEntry, ByteArray> {
        val entry = samples(context, target).firstOrNull { it.metadata.id == id }
            ?: error("Bundled resource not available")
        val bytes = asset(context, "$SAMPLE_DIRECTORY/${entry.path}", entry.size)
        require(bytes.size == entry.size && sha256(bytes) == entry.sha256)
        return entry to bytes
    }

    private fun bundled(context: Context): Bundled {
        bundled?.let { return it }
        val pins = ResourceJson.parse(asset(context, SAMPLE_PIN_FILE, 4096))
        pins.fields(setOf("keyId", "publicKey", "sha256"))
        val key = pins.text("keyId", 64)
        val publicKey = publicKey(pins.text("publicKey", 256))
        val hashes = pins.getJSONArray("sha256")
        require(hashes.length() in 1..64)
        val allowed = (0 until hashes.length()).map {
            hashes.getString(it).also { digest -> require(digest.matches(Regex("[0-9a-f]{64}"))) }
        }.toSet()
        val verifier = ResourcePackVerifier(mapOf(key to publicKey), mapOf(key to allowed))
        val catalog = verifier.verifyCatalog(asset(context, SAMPLE_CATALOG_FILE, MAX_ENVELOPE_BYTES))
        return Bundled(key, publicKey, allowed, catalog.entries.filter {
            ResourcePackVersion(it.metadata.id, it.metadata.versionCode) !in catalog.revoked
        }).also { bundled = it }
    }

    private fun directory(context: Context, target: String): File {
        require(target == "android-host" || target == "android-cast")
        return File(context.filesDir, "opal-resource-packs/$target")
    }

    private fun publicKey(encoded: String): ECPublicKey {
        require(encoded.length in 1..256)
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(encoded))) as ECPublicKey
    }

    private fun asset(context: Context, path: String, limit: Int): ByteArray =
        context.assets.open(path).use { readResourceBytes(it, limit) }
}
