package io.github.lengsukq.opaldesk.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val DIRECTORY = "online-wallpapers"
private const val THUMB_EDGE = 500
private const val FETCH_TIMEOUT_MS = 50_000L

/** Persistent originals are shared by ID, never evicted on a slot or wallpaper switch. */
internal class OnlineWallpaperStore(context: Context) {
    private val previews = File(context.cacheDir, DIRECTORY)
    private val originals = File(context.filesDir, DIRECTORY)

    suspend fun downloaded(): Set<OnlineWallpaper> = withContext(Dispatchers.IO) {
        OnlineWallpaper.entries.filterTo(mutableSetOf()) { original(it).length() == it.original.bytes.toLong() }
    }

    suspend fun preview(photo: OnlineWallpaper, routeId: String): Bitmap? = load(photo) {
        val thumb = File(previews, photo.id + ".jpg")
        val full = original(photo)
        // After the OS clears cacheDir, already selected photos remain usable offline.
        cached(thumb, photo.thumbnail) ?: cached(full, photo.original)
            ?: download(photo.thumbnail, routeId, thumb)
    }

    /** Called only by the explicit confirmation action, never by scrolling or the detail view. */
    suspend fun select(photo: OnlineWallpaper, routeId: String): String? = load(photo) {
        val full = original(photo)
        val checked = cached(full, photo.original) ?: download(photo.original, routeId, full)
        checked.recycle()
        full.absolutePath
    }

    private fun original(photo: OnlineWallpaper) = File(originals, photo.id + ".jpg")

    private suspend fun <T> load(photo: OnlineWallpaper, action: suspend () -> T): T? =
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                try {
                    locks.getValue(photo).withLock { action() }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IllegalStateException) {
                    // The shared public route guard refuses an installed session cookie handler.
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }

    private fun cached(file: File, asset: WallpaperAsset): Bitmap? {
        if (file.length() != asset.bytes.toLong()) return null
        return try {
            decode(file, asset, THUMB_EDGE)
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun download(asset: WallpaperAsset, routeId: String, target: File): Bitmap {
        val dir = requireNotNull(target.parentFile)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Wallpaper directory unavailable")
        val partial = File.createTempFile("download-", ".part", dir)
        try {
            OnlineWallpaperTransfer.fetch(asset, routeId, partial)
            currentCoroutineContext().ensureActive()
            val validated = decode(partial, asset, THUMB_EDGE, verified = true)
            currentCoroutineContext().ensureActive()
            if (!partial.renameTo(target)) throw IOException("Could not save wallpaper")
            return validated
        } finally {
            partial.delete()
        }
    }

    companion object {
        private val locks = OnlineWallpaper.entries.associateWith { Mutex() }

        /** Keep the original on disk but follow the desktop renderer's memory budget. */
        fun decodeDesktop(file: File, maxEdge: Int): Bitmap? {
            if (file.parentFile?.name != DIRECTORY) return null
            val photo = OnlineWallpaper.entries.firstOrNull { file.name == it.id + ".jpg" }
                ?: throw IOException("Unknown wallpaper ID")
            return decode(file, photo.original, maxEdge)
        }

        private fun decode(file: File, asset: WallpaperAsset, maxEdge: Int, verified: Boolean = false): Bitmap {
            if (file.length() != asset.bytes.toLong()) throw IOException("Unexpected wallpaper length")
            // Map the immutable JPEG only for this decode. Do not copy the original onto the heap.
            val data = file.inputStream().use {
                it.channel.map(FileChannel.MapMode.READ_ONLY, 0, asset.bytes.toLong())
            }
            if (!verified) {
                val digest = MessageDigest.getInstance("SHA-256")
                digest.update(data.duplicate())
                OnlineWallpaperTransfer.checkDigest(digest, asset.sha256)
            }
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(data)) { decoder, info, _ ->
                if (info.mimeType != "image/jpeg" || info.size.width != asset.width || info.size.height != asset.height) {
                    throw IOException("Unexpected wallpaper dimensions or type")
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                if (asset.width > maxEdge) decoder.setTargetSize(maxEdge, maxEdge * asset.height / asset.width)
            }
        }
    }
}
