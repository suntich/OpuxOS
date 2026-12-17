package io.github.lengsukq.opaldesk.resourcepacks

import org.json.JSONObject
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.AlgorithmParameters
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import kotlin.io.encoding.Base64

internal val packIdPattern = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
private val entryFields = setOf("id", "type", "versionCode", "channel", "targets", "title", "description", "publisher")
private val signedEnvelopeFields = setOf("schemaVersion", "keyId", "payload", "signature")
private val supportedTargets = setOf("android-host", "android-cast", "mac", "windows", "web")
private const val SCHEMA = 1L
private const val PACK_DOMAIN = "OpalDeskResourcePack/1\n"
private const val CATALOG_DOMAIN = "OpalDeskResourceCatalog/1\n"
private const val MAX_CATALOG_ENTRIES = 128
private const val MAX_REVOCATIONS = 256
private const val SIG_BYTES = 64
private const val CURVE_COMPONENT_BYTES = 32
internal val versionRange = 1L..999_999_999L

data class ResourcePackMetadata(
    val id: String, val type: String, val versionCode: Long, val channel: String,
    val targets: Set<String>, val title: String, val description: String, val publisher: String,
)
class ResourcePack internal constructor(val metadata: ResourcePackMetadata, private val json: String) {
    val content get() = JSONObject(json)
}
data class ResourceCatalogEntry(val metadata: ResourcePackMetadata, val sha256: String, val size: Int, val path: String)
data class ResourcePackVersion(val id: String, val versionCode: Long)
data class ResourceCatalog(val sequence: Long, val entries: List<ResourceCatalogEntry>, val revoked: Set<ResourcePackVersion>)

/** Trust is explicitly supplied by the host; downloaded metadata cannot register verification keys. */
class ResourcePackVerifier(
    keys: Map<String, ECPublicKey>,
    pinnedSamples: Map<String, Set<String>> = emptyMap(),
) {
    private val sampleDigests = pinnedSamples.mapValues { it.value.toSet() }
    private val trustedKeys = keys.toMap()
    private val supportedCurve = AlgorithmParameters.getInstance("EC").apply {
        init(ECGenParameterSpec("secp256r1"))
    }.getParameterSpec(ECParameterSpec::class.java)

    init {
        require(trustedKeys.values.all { key ->
            val curve = key.params ?: return@all false
            curve.curve == supportedCurve.curve && curve.generator == supportedCurve.generator &&
                curve.order == supportedCurve.order && curve.cofactor == supportedCurve.cofactor
        }) { "Resource verification requires a P-256 public key" }
    }

    fun verifyPack(envelope: ByteArray): ResourcePack {
        val payload = verifiedPayload(envelope, PACK_DOMAIN)
        payload.fields(entryFields + setOf("schemaVersion", "content"))
        val metadata = metadata(payload)
        val content = payload.getJSONObject("content")
        ResourceContentPolicy.validate(metadata.type, content)
        return ResourcePack(metadata, content.toString())
    }

    fun verifyCatalog(envelope: ByteArray): ResourceCatalog {
        val payload = verifiedPayload(envelope, CATALOG_DOMAIN)
        payload.fields(setOf("schemaVersion", "sequence", "entries", "revoked"))
        val entries = payload.getJSONArray("entries").objects(MAX_CATALOG_ENTRIES).map(::catalogEntry)
        require(entries.distinctBy { it.metadata.id to it.metadata.channel }.size == entries.size)
        val revoked = payload.getJSONArray("revoked").objects(MAX_REVOCATIONS).map {
            it.fields(setOf("id", "versionCode"))
            ResourcePackVersion(packId(it), it.integer("versionCode", versionRange))
        }.toSet()
        return ResourceCatalog(payload.integer("sequence", versionRange), entries, revoked)
    }

    private fun catalogEntry(json: JSONObject): ResourceCatalogEntry {
        json.fields(entryFields + setOf("sha256", "size", "path"))
        val metadata = metadata(json)
        val digest = json.text("sha256", 64).also { require(it.matches(Regex("[0-9a-f]{64}"))) }
        val path = json.text("path", 150)
        require(path == "packs/${metadata.id}/${metadata.versionCode}.opalpack") { "Non-canonical package path" }
        return ResourceCatalogEntry(metadata, digest, json.integer("size", 1L..MAX_ENVELOPE_BYTES.toLong()).toInt(), path)
    }

    private fun metadata(json: JSONObject): ResourcePackMetadata {
        val targets = json.getJSONArray("targets")
        require(targets.length() in 1..supportedTargets.size)
        val values = (0 until targets.length()).map {
            (targets.get(it) as? String ?: error("Invalid target")).also { target -> require(target in supportedTargets) }
        }.toSet()
        require(values.size == targets.length())
        val type = json.text("type", 16).also { require(it in setOf("component", "theme", "language")) }
        val channel = json.text("channel", 8).also { require(it in setOf("stable", "beta")) }
        return ResourcePackMetadata(packId(json), type, json.integer("versionCode", versionRange), channel, values,
            json.text("title", 80), json.text("description", 320, empty = true), json.text("publisher", 80))
    }

    private fun verifiedPayload(envelope: ByteArray, domain: String): JSONObject {
        val frame = ResourceJson.parse(envelope, MAX_ENVELOPE_BYTES)
        frame.fields(signedEnvelopeFields)
        frame.integer("schemaVersion", SCHEMA..SCHEMA)
        val keyId = frame.text("keyId", 64)
        val trusted = trustedKeys[keyId] ?: error("Untrusted resource key")
        sampleDigests[keyId]?.let {
            require(sha256(envelope) in it) { "Not a bundled sample" }
        }
        val payload = decode(frame.text("payload", MAX_ENVELOPE_BYTES))
        val signature = decode(frame.text("signature", 88))
        require(signature.size == SIG_BYTES && payload.size in 1..MAX_PAYLOAD_BYTES)
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(trusted)
        verifier.update(domain.toByteArray(Charsets.US_ASCII))
        verifier.update(payload)
        require(verifier.verify(toDer(signature))) { "Invalid resource signature" }
        return ResourceJson.parse(payload).also { it.integer("schemaVersion", SCHEMA..SCHEMA) }
    }

    private fun decode(encoded: String): ByteArray = Base64.decode(encoded).also {
        require(Base64.encode(it) == encoded)
    }

    private fun toDer(raw: ByteArray): ByteArray {
        fun encodeInteger(offset: Int): ByteArray {
            val unsigned = raw.copyOfRange(offset, offset + CURVE_COMPONENT_BYTES)
            val firstNonzero = unsigned.indexOfFirst { it != 0.toByte() }.coerceAtLeast(0)
            val magnitude = unsigned.copyOfRange(firstNonzero, unsigned.size)
            val signed = if (magnitude[0] < 0) byteArrayOf(0) + magnitude else magnitude
            return byteArrayOf(2, signed.size.toByte()) + signed
        }
        val sequence = encodeInteger(0) + encodeInteger(CURVE_COMPONENT_BYTES)
        return byteArrayOf(48, sequence.size.toByte()) + sequence
    }
}

internal fun packId(json: JSONObject): String = json.text("id", 80).also { require(packIdPattern.matches(it)) }
internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
