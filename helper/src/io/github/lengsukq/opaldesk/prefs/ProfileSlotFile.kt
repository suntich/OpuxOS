package io.github.lengsukq.opaldesk.prefs

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun persistProfileFile(file: File, state: ProfileStoreState, confirm: (() -> Unit)? = null) {
    val temp = File(file.parentFile, file.name + ".tmp")
    try {
        val encoded = ProfileConfigStore.toJson(state)
        if (confirm == null) {
            temp.writeText(encoded, Charsets.UTF_8)
            if (!temp.renameTo(file)) file.writeText(encoded, Charsets.UTF_8)
            return
        }
        // Explicit exit must not report success or overwrite a different workspace after a rebind.
        FileOutputStream(temp).use { stream ->
            stream.write(encoded.toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        confirm()
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        temp.delete()
    }
}
