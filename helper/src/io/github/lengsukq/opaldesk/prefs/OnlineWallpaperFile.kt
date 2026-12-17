package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import java.io.File

/** Persist stable catalog IDs, never arbitrary local paths from imported slot settings. */
internal object OnlineWallpaperFile {
    private val idPattern = Regex("[a-z0-9-]{1,48}")

    fun validId(id: String) = idPattern.matches(id)

    fun path(ctx: Context, id: String?): String? = id?.takeIf(::validId)?.let {
        File(ctx.filesDir, "online-wallpapers/$it.jpg").absolutePath
    }

    fun idFromPath(ctx: Context, local: String): String? {
        val id = File(local).name.removeSuffix(".jpg")
        return id.takeIf { path(ctx, it) == local && File(local).isFile }
    }
}
