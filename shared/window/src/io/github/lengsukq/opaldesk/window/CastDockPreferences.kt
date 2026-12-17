package io.github.lengsukq.opaldesk.window

import android.content.Context
import android.content.SharedPreferences

/** Local receiver UI preference, deliberately separate from profiles synced to a cast host. */
internal class CastDockPreferences(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("cast_dock_v1", Context.MODE_PRIVATE)

    var snapEnabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }

    var toolbarVisible: Boolean
        get() = prefs.getBoolean("toolbar_visible", true)
        set(value) { prefs.edit().putBoolean("toolbar_visible", value).apply() }

    var handleStyle: CastHandleStyle
        get() {
            val defaults = CastHandleStyle()
            return CastHandleStyle(
                prefs.getInt("handle_diameter", defaults.diameterDp),
                prefs.getInt("handle_idle_fill", defaults.idleFillTransparency),
                prefs.getInt("handle_idle_rim", defaults.idleRimTransparency),
            ).bounded()
        }
        set(value) {
            val safe = value.bounded()
            prefs.edit().putInt("handle_diameter", safe.diameterDp)
                .putInt("handle_idle_fill", safe.idleFillTransparency)
                .putInt("handle_idle_rim", safe.idleRimTransparency).apply()
        }

    fun read(scope: String, wide: Boolean): CastDockAnchor? {
        val key = key(scope, wide)
        if (!prefs.contains("$key.x")) return null
        val edge = prefs.getString("$key.edge", null)?.let { name ->
            CastDockEdge.entries.firstOrNull { it.name == name }
        }
        return CastDockAnchor(prefs.getFloat("$key.x", .5f), prefs.getFloat("$key.y", 0f), edge)
    }

    fun write(scope: String, wide: Boolean, anchor: CastDockAnchor) {
        val key = key(scope, wide)
        prefs.edit().putFloat("$key.x", anchor.x).putFloat("$key.y", anchor.y)
            .putString("$key.edge", anchor.edge?.name).apply()
    }

    fun reset(scope: String, wide: Boolean) {
        val key = key(scope, wide)
        prefs.edit().remove("$key.x").remove("$key.y").remove("$key.edge").apply()
    }

    private fun key(scope: String, wide: Boolean) = if (wide) "$scope.wide" else "$scope.tall"
}
