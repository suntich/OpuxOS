package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * A local, app-private undo journal, completely separate from the user file.
 * Rename the fully synced journal before the first mutation. Its removal is the commit point.
 * If the process dies, the next start rolls back before any store or locale is hydrated.
 */
internal object BackupJournal {
    private const val MARKER = "opaldesk-settings-undo-v1"
    const val MAX_STORE_BYTES = 8 * 1024 * 1024
    private const val UNCHANGED = -2
    private const val ABSENT = -1
    private val storeNames = listOf(ProfileConfigStore.STORE_FILE_NAME, WorkspaceMemoryFile.NAME)
    private fun marker(ctx: Context) = File(ctx.noBackupFilesDir, MARKER)

    fun pending(ctx: Context) = marker(ctx).isFile

    @Synchronized fun transaction(
        ctx: Context,
        slots: Boolean,
        layouts: Boolean,
        keys: Set<String>,
        write: () -> Unit,
    ) {
        check(!pending(ctx))
        val undo = marker(ctx)
        atomic(undo) { stream ->
            val output = DataOutputStream(stream)
            val changed = listOf(slots, layouts)
            storeNames.forEachIndexed { index, name ->
                val file = File(ctx.filesDir, name)
                when {
                    !changed[index] -> output.writeInt(UNCHANGED)
                    !file.exists() -> output.writeInt(ABSENT)
                    else -> {
                        require(file.length() <= MAX_STORE_BYTES)
                        output.writeInt(file.length().toInt())
                        file.inputStream().use { check(it.copyTo(output) == file.length()) }
                    }
                }
            }
            output.writeInt(keys.size)
            keys.forEach { key ->
                output.writeUTF(key)
                val value = BackupPreferences.field(key).read(ctx)
                output.writeBoolean(value != null)
                when (value) {
                    is Boolean -> output.writeBoolean(value)
                    is Int -> output.writeInt(value)
                    is Float -> output.writeFloat(value)
                    is String -> output.writeUTF(value)
                    null -> Unit
                    else -> error("Unexpected preference")
                }
            }
            output.flush()
        }
        try {
            write()
            check(undo.delete())
        } catch (failure: Exception) {
            if (!recover(ctx)) throw BackupRecoveryRequired(failure)
            throw failure
        }
    }

    @Synchronized fun recover(ctx: Context): Boolean = try {
        val undo = marker(ctx)
        if (!undo.exists()) true else {
            DataInputStream(undo.inputStream().buffered()).use { input ->
                storeNames.forEach { name ->
                    val file = File(ctx.filesDir, name)
                    when (val size = input.readInt()) {
                        UNCHANGED -> Unit
                        ABSENT -> if (file.exists()) check(file.delete())
                        in 0..MAX_STORE_BYTES -> atomic(file) { output ->
                            val buffer = ByteArray(8192)
                            var remaining = size
                            while (remaining > 0) {
                                val n = minOf(buffer.size, remaining)
                                input.readFully(buffer, 0, n)
                                output.write(buffer, 0, n)
                                remaining -= n
                            }
                        }
                        else -> error("Invalid journal")
                    }
                }
                val count = input.readInt()
                require(count in 0..128)
                val preferences = buildMap {
                    repeat(count) {
                        val key = input.readUTF()
                        val field = BackupPreferences.field(key)
                        val value = if (!input.readBoolean()) null else when (field.default) {
                            is Int -> input.readInt()
                            is Boolean -> input.readBoolean()
                            is Float -> input.readFloat()
                            is String -> input.readUTF()
                            else -> error("Unexpected preference")
                        }
                        put(key, value)
                    }
                }
                require(input.read() == -1)
                BackupPreferences.write(ctx, preferences)
            }
            undo.delete()
        }
    } catch (_: Exception) {
        false
    }

    private fun atomic(file: File, write: (FileOutputStream) -> Unit) {
        val temp = File(file.parentFile, file.name + ".restoring")
        try {
            FileOutputStream(temp).use { stream -> write(stream); stream.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}

internal class BackupRecoveryRequired(cause: Exception? = null) : IllegalStateException(cause)
internal class BackupStoreInvalid : IllegalStateException()
