package io.github.lengsukq.opaldesk.plugins

import android.content.Context
import android.net.Uri
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginPackage
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier
import io.github.lengsukq.opaldesk.update.AppUpdateLogic.UpdateChannel
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Read only bounded framing and reject wrong channels early. Trust always requires daemon verification. */
internal object OfficialPluginImport {
    class ChannelMismatch : IOException("wrong_channel")
    class UnsupportedApi : IOException("incompatible_api")

    internal fun header(input: InputStream, expectedId: String, track: UpdateChannel = UpdateChannel.STABLE): ByteArray {
        val source = DataInputStream(input)
        val out = ByteArrayOutputStream()
        fun take(n: Int): ByteArray = ByteArray(n).also { source.readFully(it); out.write(it) }
        fun field(max: Int): ByteArray {
            val n = take(1)[0].toInt() and 255
            if (n !in 1..max) throw IOException("invalid_package")
            return take(n)
        }
        val magic = java.nio.ByteBuffer.wrap(take(4)).int
        if (OfficialPluginPackage.betaMagic(magic) != (track == UpdateChannel.BETA)) throw ChannelMismatch()
        if (!field(48).contentEquals(expectedId.toByteArray(Charsets.US_ASCII))) throw IOException("wrong_plugin")
        take(8)
        val api = java.nio.ByteBuffer.wrap(take(4)).int
        if (!OfficialPluginVerifier.supportsApi(OfficialPluginVerifier.Id.fromValue(expectedId), api)) throw UnsupportedApi()
        field(32) // ABI
        take(8) // payload size
        if (field(64).size != 64) throw IOException("invalid_package")
        val length = take(2)
        val size = ((length[0].toInt() and 255) shl 8) or (length[1].toInt() and 255)
        if (size !in 1..1024) throw IOException("invalid_package")
        take(size)
        return out.toByteArray().also { if (it.size > 2048) throw IOException("invalid_package") }
    }

    suspend fun copy(ctx: Context, id: String, uri: Uri): File {
        val descriptor = OfficialPluginCatalog.find(id) ?: throw IOException("wrong_plugin")
        val file = File.createTempFile("import-$id-", ".oplugin", ctx.cacheDir)
        try {
            val source = ctx.contentResolver.openInputStream(uri) ?: throw IOException("invalid_package")
            source.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var count = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) throw IOException("invalid_package")
                        count += n
                        if (count > descriptor.maxDownloadBytes) throw IOException("invalid_package")
                        output.write(buffer, 0, n)
                    }
                    if (count == 0L) throw IOException("invalid_package")
                }
            }
            return file
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }
}
