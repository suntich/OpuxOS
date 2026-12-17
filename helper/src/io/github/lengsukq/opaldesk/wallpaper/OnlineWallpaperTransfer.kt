package io.github.lengsukq.opaldesk.wallpaper

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Only the fixed catalog can create requests. A redirect must never turn into a new origin. */
internal object OnlineWallpaperTransfer {
    private const val USER_AGENT = "OpalDesk-Wallpapers/1.0 (https://github.com/lengsukq/OpalDesk)"
    private const val REQUEST_SPACING_MS = 200L
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 8_000
    private const val BUFFER_BYTES = 32 * 1024
    const val THUMBNAIL_LIMIT = 512 * 1024
    const val ORIGINAL_LIMIT = 16 * 1024 * 1024
    private val transfers = Semaphore(2)

    suspend fun fetch(asset: WallpaperAsset, routeId: String, output: File) = transfers.withPermit {
        delay(REQUEST_SPACING_MS)
        val job = currentCoroutineContext()
        runInterruptible {
            val url = GitHubDownloadRoutes.wallpaperUrl(asset.url, routeId)
            val connection = GitHubDownloadRoutes.openPublic(url)
            try {
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "image/jpeg")
                connection.setRequestProperty("Accept-Encoding", "identity")
                val limit = asset.bytes
                if (asset.width == 500 && limit > THUMBNAIL_LIMIT) throw IOException("Invalid thumbnail size")
                val length = connection.contentLengthLong
                checkResponse(connection.responseCode, connection.contentType, length, limit)
                connection.inputStream.use { stream ->
                    output.outputStream().buffered().use { sink ->
                        copyJpeg(stream, sink, limit, asset.sha256) {
                            job.ensureActive()
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    internal fun checkResponse(status: Int, mime: String?, length: Long, limit: Int) {
        val type = mime?.substringBefore(';')?.trim()
        // GitHub raw serves the two >10 MiB JPEGs as binary. Never accept arbitrary binary:
        // byte length, pinned SHA-256 and the decoder's actual MIME and dimensions must all match.
        val largeBinary = limit > 10 * 1024 * 1024 && type.equals("application/octet-stream", true)
        if (status != HttpURLConnection.HTTP_OK ||
            (!largeBinary && !type.equals("image/jpeg", ignoreCase = true)) ||
            limit !in 1..ORIGINAL_LIMIT || (length != -1L && length != limit.toLong())
        ) throw IOException("Invalid wallpaper response")
    }

    /** Also cap chunked responses. Do not decode an original whose author/content has changed. */
    internal fun copyJpeg(
        input: InputStream, output: OutputStream, limit: Int,
        expectedHash: String, checkActive: () -> Unit,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > limit) throw IOException("Wallpaper too large")
            digest.update(buffer, 0, count)
            output.write(buffer, 0, count)
        }
        if (total == 0 || total != limit) throw IOException("Incomplete wallpaper")
        checkDigest(digest, expectedHash)
    }

    internal fun checkDigest(digest: MessageDigest, expectedHash: String) {
        if (digest.digest().joinToString("") { "%02x".format(it) } != expectedHash) {
            throw IOException("Unexpected wallpaper content")
        }
    }
}
