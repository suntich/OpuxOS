package io.github.lengsukq.opaldesk.resourcepacks

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import kotlin.io.encoding.Base64

class ResourcePackCoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val verifier = ResourcePackVerifier(mapOf("test" to key.public as ECPublicKey))
    private val id = "community.demo"
    private val target = "android-host"

    private fun pack(version: Int, track: String = "stable", content: JSONObject = theme()) =
        JSONObject().put("schemaVersion", 1).put("id", id).put("type", "theme")
            .put("versionCode", version).put("channel", track).put("targets", JSONArray(listOf(target)))
            .put("title", "Test theme").put("description", "").put("publisher", "Test").put("content", content)

    private fun theme() = JSONObject().put("accent", "teal").put("glass", "frosted").put("icons", "round")

    private fun envelope(type: String, payload: JSONObject): ByteArray {
        val raw = payload.toString().toByteArray()
        val signer = Signature.getInstance("SHA256withECDSAinP1363Format")
        signer.initSign(key.private)
        signer.update("OpalDeskResource$type/1\n".toByteArray())
        signer.update(raw)
        return JSONObject().put("schemaVersion", 1).put("keyId", "test")
            .put("payload", Base64.encode(raw)).put("signature", Base64.encode(signer.sign()))
            .toString().toByteArray()
    }

    private fun catalog(sequence: Int, metadata: JSONObject, packBytes: ByteArray, revokedVersion: Int? = null): ByteArray {
        metadata.remove("content")
        metadata.remove("schemaVersion")
        val version = metadata.getInt("versionCode")
        metadata.put("size", packBytes.size).put("sha256", sha256(packBytes))
            .put("path", "packs/$id/$version.opalpack")
        val revoked = JSONArray()
        revokedVersion?.let { revoked.put(JSONObject().put("id", id).put("versionCode", it)) }
        return envelope("Catalog", JSONObject().put("schemaVersion", 1).put("sequence", sequence)
            .put("entries", JSONArray(listOf(metadata))).put("revoked", revoked))
    }

    @Test fun installUpdateRecoverAndRollbackWithoutLoweringTrustFloor() {
        val dir = temp.newFolder()
        val store = ResourcePackStore(dir, verifier, target)
        val first = envelope("Pack", pack(1))
        val second = envelope("Pack", pack(2))
        assertEquals(1L, store.install(first, "stable").metadata.versionCode)
        store.setEnabled(id, false)
        store.install(second, "stable")
        assertFalse(store.state.value.installed.single().enabled)
        assertTrue(store.state.value.installed.single().canRollback)
        val cold = ResourcePackStore(dir, verifier, target)
        assertEquals(2L, cold.load().installed.single().pack.metadata.versionCode)
        cold.rollback(id)
        assertEquals(1L, cold.state.value.installed.single().pack.metadata.versionCode)
        assertFails { cold.install(first, "stable") }
        cold.uninstall(id)
        assertTrue(cold.state.value.installed.isEmpty())
        assertFails { cold.install(first, "stable") }
        assertEquals(2L, cold.install(second, "stable").metadata.versionCode)
    }

    @Test fun unusableHttpEtagsCannotBreakColdVerifiedState() {
        val dir = temp.newFolder()
        val store = ResourcePackStore(dir, verifier, target)
        val bytes = envelope("Pack", pack(1))
        val index = catalog(1, pack(1), bytes)
        val entry = store.acceptCatalog(index, "  ").entries.single()
        store.install(bytes, "stable", entry)
        fun cold() = ResourcePackStore(dir, verifier, target)
        assertTrue(cold().load().installed.single().enabled)
        assertNull(cold().catalogEtag())
        // Simulate previously persisted malformed transport metadata. A broken cache hint
        // cannot be sent as a header and must never disable a correctly signed catalog.
        val file = dir.listFiles()!!.single()
        file.writeText(JSONObject(file.readText()).put("etag", "bad\netag").toString())
        assertEquals(1L, cold().load().catalog?.sequence)
        assertNull(cold().catalogEtag())
        cold().acceptCatalog(index, "W/\"verified\"")
        assertEquals("W/\"verified\"", cold().catalogEtag())
    }

    @Test fun verifiedCatalogOwnsInstallAndRevocationsPersistAcrossRestarts() {
        val dir = temp.newFolder()
        val store = ResourcePackStore(dir, verifier, target)
        val bytes = envelope("Pack", pack(1))
        val index = catalog(1, pack(1), bytes)
        val entry = store.acceptCatalog(index, "\"verified\"").entries.single()
        assertFails { store.install(bytes, "stable", entry.copy(size = entry.size - 1)) }
        store.install(bytes, "stable", entry)
        store.acceptCatalog(catalog(2, pack(1), bytes, revokedVersion = 1))
        val cold = ResourcePackStore(dir, verifier, target)
        assertFalse(cold.load().installed.single().enabled)
        assertFails { cold.setEnabled(id, true) }
        assertFails { cold.install(bytes, "stable") }
        assertFails { cold.acceptCatalog(index) }
        assertFails { cold.acceptCatalog(catalog(3, pack(1), bytes)) }
    }

    @Test fun sampleOnlyKeyCannotAuthorizeAnotherOtherwiseValidEnvelope() {
        val first = envelope("Pack", pack(1))
        val second = envelope("Pack", pack(2))
        val pinned = ResourcePackVerifier(mapOf("test" to key.public as ECPublicKey), mapOf("test" to setOf(sha256(first))))
        assertEquals(1L, pinned.verifyPack(first).metadata.versionCode)
        assertFails { pinned.verifyPack(second) }
        assertFails { verifier.verifyCatalog(first) }
        val otherKey = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        assertFails { ResourcePackVerifier(mapOf("test" to otherKey.public as ECPublicKey)).verifyPack(first) }
    }

    @Test fun exactTypesBoundsAndForwardUnknownFieldsFailClosed() {
        val store = ResourcePackStore(temp.newFolder(), verifier, target)
        assertFails { store.install(envelope("Pack", pack(1, "beta")), "stable") }
        assertFails { verifier.verifyPack(envelope("Pack", pack(1, content = theme().put("future", "invalid")))) }
        assertFails { verifier.verifyPack(envelope("Pack", pack(1).put("versionCode", "1"))) }
        assertFails { verifier.verifyPack(ByteArray(MAX_ENVELOPE_BYTES + 1)) }
        val invalidPath = JSONObject(String(Base64.decode(JSONObject(String(catalog(1, pack(1), envelope("Pack", pack(1))))).getString("payload"))))
        invalidPath.getJSONArray("entries").getJSONObject(0).put("path", "packs/other-folder/not-a-pack")
        assertFails { verifier.verifyCatalog(envelope("Catalog", invalidPath)) }
        for (json in listOf("{\"a\":1,\"a\":2}", "{\"a\":- 1}", "{\"a\":1} cleanup", "{\"a\":01}")) {
            assertFails { ResourceJson.parse(json.toByteArray()) }
        }
        val bounded = "{\"a\":" + "[".repeat(16) + "0" + "]".repeat(16) + "}"
        assertFails { ResourceJson.parse(bounded.toByteArray()) }
    }

    @Test fun bundledExamplesVerifyAndInstallForCorrectTargets() {
        val relative = "shared/resourcepacks/assets/resourcepacks/samples"
        val assets = generateSequence(File(".").canonicalFile, File::getParentFile)
            .map { File(it, relative) }.first(File::isDirectory)
        val pins = JSONObject(File(assets, "pin.json").readText())
        val key = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.decode(pins.getString("publicKey")))) as ECPublicKey
        val keyName = pins.getString("keyId")
        val digests = pins.getJSONArray("sha256")
        val allowlist = (0 until digests.length()).map(digests::getString).toSet()
        val samples = ResourcePackVerifier(mapOf(keyName to key), mapOf(keyName to allowlist))
        val catalogBytes = File(assets, "catalog.json").readBytes()
        val catalog = samples.verifyCatalog(catalogBytes)
        assertEquals(setOf("language", "theme", "component"), catalog.entries.map { it.metadata.type }.toSet())
        assertFails { verifier.verifyCatalog(catalogBytes) }
        val hostStore = ResourcePackStore(temp.newFolder(), samples, target)
        val receiverStore = ResourcePackStore(temp.newFolder(), samples, "android-cast")
        catalog.entries.forEach { entry ->
            val bytes = File(assets, entry.path).readBytes()
            assertEquals(entry.sha256, sha256(bytes))
            hostStore.install(bytes, "stable")
            if ("android-cast" in entry.metadata.targets) receiverStore.install(bytes, "stable")
            else assertFails { receiverStore.install(bytes, "stable") }
        }
        assertEquals(4, hostStore.state.value.installed.size)
        assertTrue(receiverStore.state.value.installed.size == 2 && receiverStore.state.value.installed.all { it.pack.metadata.type == "language" })
    }

    @Test fun remoteCatalogRejectsUnapprovedOriginShapesWithoutConnecting() {
        val store = ResourcePackStore(temp.newFolder(), verifier, target)
        ResourcePackDownloads(URI("https://example.invalid/community/"), store, verifier)
        listOf("http://example.invalid/community/", "https://example.invalid:123/community/",
            "https://example.invalid/community/?query", "https://example.invalid/community/%2f/",
            "https://example.invalid/community/../", "https://example.invalid/community").forEach {
            assertFails { ResourcePackDownloads(URI(it), store, verifier) }
        }
    }

    @Test fun remoteTrustRejectsUnsupportedCurveAndProtectsSampleNamespace() {
        val mismatched = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp384r1"))
        }.generateKeyPair()
        assertFails { ResourcePackVerifier(mapOf("remote" to mismatched.public as ECPublicKey)) }

        val bytes = envelope("Pack", pack(1))
        val catalog = verifier.verifyCatalog(catalog(1, pack(1), bytes))
        validateRemoteCatalogScope(catalog)
        val entry = catalog.entries.single()
        val sampleId = "opaldesk.sample.example"
        assertFails { validateRemoteCatalogScope(catalog.copy(entries = listOf(
            entry.copy(metadata = entry.metadata.copy(id = sampleId))))) }
        assertFails { validateRemoteCatalogScope(catalog.copy(revoked = setOf(ResourcePackVersion(sampleId, 1)))) }
    }

    private fun assertFails(action: () -> Unit) {
        val failure = runCatching(action).exceptionOrNull()
        assertNotNull(failure)
    }
}
