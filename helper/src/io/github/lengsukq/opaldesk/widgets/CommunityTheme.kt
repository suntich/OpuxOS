package io.github.lengsukq.opaldesk.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.lengsukq.opaldesk.bar.BarIconStyle
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.prefs.DesktopAccent
import io.github.lengsukq.opaldesk.prefs.DockGlassStyle
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePack
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

internal data class CommunityAppearance(
    val accent: DesktopAccent,
    val glass: DockGlassStyle,
    val icons: BarIconStyle,
)

internal val LocalCommunityAppearance = compositionLocalOf<CommunityAppearance?> { null }

/** The theme overlays three style tokens and never writes the user's original preferences. */
internal object CommunityTheme {
    private const val PREFERENCES = "resource_theme_v1"
    private const val SELECTION = "selection"
    private val chosen = MutableStateFlow<String?>(null)
    private var hydrated = false

    @Synchronized fun select(context: Context, packId: String?) {
        ensureLoaded(context)
        prefs(context).edit().putString(SELECTION, packId).apply()
        chosen.value = packId
    }

    @Composable
    fun active(): CommunityAppearance? {
        val ctx = LocalContext.current
        val language = AndroidPackLocale.current() ?: return null
        val choice by remember(ctx) { ensureLoaded(ctx); chosen }.collectAsState()
        val packs by language.packs.collectAsState()
        return remember(choice, packs) {
            val pack = packs.installed.firstOrNull { it.enabled && it.pack.metadata.id == choice }?.pack
            pack?.let(::appearance)
        }
    }

    fun appearance(pack: ResourcePack): CommunityAppearance? {
        if (pack.metadata.type != "theme") return null
        val content = pack.content
        val accent = DesktopAccent.valueOf(content.getString("accent").uppercase(Locale.ROOT))
        val glass = when (content.getString("glass")) {
            "minimal" -> DockGlassStyle.CLEAR
            "frosted" -> DockGlassStyle.FROSTED
            else -> DockGlassStyle.BALANCED
        }
        val icons = BarIconStyle.valueOf(content.getString("icons").uppercase(Locale.ROOT))
        return CommunityAppearance(accent, glass, icons)
    }

    @Synchronized
    private fun ensureLoaded(context: Context) {
        if (hydrated) return
        chosen.value = prefs(context).getString(SELECTION, null)
        hydrated = true
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
