package io.github.lengsukq.opaldesk.resourcepacks

import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** The caller supplies a build-configured directory; no pack can supply a URL or redirect. */
class ResourcePackDownloads(
    private val origin: URI, private val store: ResourcePackStore, private val remoteVerifier: ResourcePackVerifier,
) {
    init { validateResourceOrigin(origin) }

    /** Call from IO. On transport failure, keep the last verified catalog in store.state. */
    @Synchronized fun refresh(): ResourceCatalog {
        val connection = connect("catalog.json")
        try {
            store.catalogEtag()?.let { connection.setRequestProperty("If-None-Match", it) }
            return when (connection.responseCode) {
                304 -> store.load().catalog ?: error("Missing verified cache")
                200 -> {
                    val bytes = response(connection, MAX_ENVELOPE_BYTES)
                    val etag = connection.getHeaderField("ETag")
                    val catalog = remoteVerifier.verifyCatalog(bytes)
                    validateRemoteCatalogScope(catalog)
                    store.acceptCatalog(bytes, etag)
                }
                else -> error("Resource catalog request failed (${connection.responseCode})")
            }
        } finally {
            connection.disconnect()
        }
    }

    @Synchronized fun install(entry: ResourceCatalogEntry, track: String): ResourcePack {
        require(!entry.metadata.id.startsWith(BUNDLED_RESOURCE_PREFIX))
        require(store.load().catalog?.entries?.contains(entry) == true)
        val connection = connect(entry.path)
        try {
            check(connection.responseCode == 200) { "Resource package request failed (${connection.responseCode})" }
            val bytes = response(connection, entry.size)
            remoteVerifier.verifyPack(bytes)
            return store.install(bytes, track, entry)
        } finally {
            connection.disconnect()
        }
    }

    private fun connect(relative: String): HttpsURLConnection {
        require(relative.matches(Regex("(catalog\\.json|packs/[a-z0-9.-]+/[0-9]+\\.opalpack)")))
        val uri = origin.resolve(relative)
        require(uri.host == origin.host && uri.port == origin.port && uri.rawPath == origin.rawPath + relative)
        return (uri.toURL().openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty("Accept-Encoding", "identity")
        }
    }

    private fun response(connection: HttpsURLConnection, limit: Int): ByteArray {
        val length = connection.getHeaderField("Content-Length")?.toIntOrNull()
        require(length == null || length in 1..limit)
        return connection.inputStream.use { readResourceBytes(it, limit) }.also {
            require(it.isNotEmpty() && (length == null || length == it.size))
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 15_000
    }
}


internal const val BUNDLED_RESOURCE_PREFIX = "opaldesk.sample."

internal fun validateRemoteCatalogScope(catalog: ResourceCatalog) {
    require(catalog.entries.none { it.metadata.id.startsWith(BUNDLED_RESOURCE_PREFIX) } &&
        catalog.revoked.none { it.id.startsWith(BUNDLED_RESOURCE_PREFIX) }) {
        "Remote catalogs cannot claim or revoke app-bundled resource IDs"
    }
}

internal fun validateResourceOrigin(origin: URI) {
    require(origin.scheme == "https" && origin.host != null && origin.port in setOf(-1, 443))
    require(origin.userInfo == null && origin.rawQuery == null && origin.rawFragment == null)
    require(origin.path == origin.rawPath && origin.path.startsWith('/') && origin.path.endsWith('/'))
    require(origin.normalize() == origin)
}
