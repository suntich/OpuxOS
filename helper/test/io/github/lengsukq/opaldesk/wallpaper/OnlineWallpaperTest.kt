package io.github.lengsukq.opaldesk.wallpaper

import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class OnlineWallpaperTest {
    @Test fun catalogContainsOnlyPinnedLandscapePairsAndCommonsCredits() {
        val photos = OnlineWallpaper.entries
        assertTrue(photos.size in 10..20)
        assertEquals(photos.size, photos.distinctBy { it.id }.size)
        assertEquals(photos.size, photos.distinctBy { it.original.sha256 }.size)
        for (photo in photos) {
            val original = photo.original
            val preview = photo.thumbnail
            assertTrue(photo.id.matches(Regex("[a-z0-9-]{1,48}")))
            assertTrue(original.width >= 1920 && original.height >= 1080 && original.width > original.height)
            assertTrue(original.width.toLong() * original.height <= 32_000_000)
            assertTrue(original.bytes in 1..OnlineWallpaperTransfer.ORIGINAL_LIMIT)
            assertTrue(preview.bytes in 1..OnlineWallpaperTransfer.THUMBNAIL_LIMIT)
            assertEquals(500, preview.width)
            assertTrue(preview.height in 1..preview.width)
            assertTrue(photo.credit.isNotBlank())
            assertTrue(photo.source.startsWith("https://commons.wikimedia.org/wiki/File:"))
            assertEquals("commons.wikimedia.org", URI(photo.source).host)
            for ((asset, subdir) in listOf(original to "originals", preview to "thumbnails")) {
                assertTrue(asset.sha256.matches(Regex("[0-9a-f]{64}")))
                assertEquals(asset.url, GitHubDownloadRoutes.wallpaperUrl(asset.url, GitHubDownloadRoutes.DIRECT))
                assertEquals("raw.githubusercontent.com", URI(asset.url).host)
                assertTrue(URI(asset.url).path.matches(Regex("/lengsukq/OpalDesk/[0-9a-f]{40}/$subdir/" + photo.id + "[.]jpg")))
            }
        }
    }

    @Test fun onlySuccessfulJpegsWithinTheExpectedLengthCanReachTheDecoder() {
        fun check(code: Int = 200, mime: String? = "image/jpeg", length: Long = 5, limit: Int = 5) =
            OnlineWallpaperTransfer.checkResponse(code, mime, length, limit)
        check()
        check(mime = "IMAGE/JPEG; charset=binary", length = -1)
        check(mime = "application/octet-stream", length = 12_400_109, limit = 12_400_109)
        assertThrows(IOException::class.java) { check(mime = "application/octet-stream") }
        for (code in listOf(206, 301, 302, 307, 308, 404, 429, 500)) {
            assertThrows(IOException::class.java) { check(code) }
        }
        for (mime in listOf("text/html", "image/svg+xml", "image/png", null)) {
            assertThrows(IOException::class.java) { check(mime = mime) }
        }
        assertThrows(IOException::class.java) { check(length = 6) }
        assertThrows(IOException::class.java) { check(length = 4) }
        assertThrows(IOException::class.java) { check(limit = Int.MAX_VALUE, length = -1) }
    }

    @Test fun chunkedDownloadsMustMatchTheExpectedSizeAndHash() {
        val jpeg = byteArrayOf(-1, -40, -1, 0, -1, -39)
        val hash = MessageDigest.getInstance("SHA-256").digest(jpeg).joinToString("") { "%02x".format(it) }
        fun copy(input: ByteArray, cancel: () -> Unit = {}): ByteArray {
            val output = ByteArrayOutputStream()
            OnlineWallpaperTransfer.copyJpeg(input.inputStream(), output, jpeg.size, hash, cancel)
            return output.toByteArray()
        }
        assertArrayEquals(jpeg, copy(jpeg))
        assertThrows(IOException::class.java) { copy(jpeg + byteArrayOf(0)) }
        assertThrows(IOException::class.java) { copy(jpeg.copyOf(5)) }
        assertThrows(IOException::class.java) { copy(jpeg.reversedArray()) }
        assertThrows(CancellationException::class.java) { copy(jpeg) { throw CancellationException() } }
    }
}
