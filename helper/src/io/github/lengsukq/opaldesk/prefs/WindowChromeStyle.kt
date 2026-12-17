package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.lengsukq.opaldesk.bar.BarIconStyle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class WindowChromeStyle {
    STANDARD, MINIMAL;

    internal companion object {
        fun fromSaved(value: String?): WindowChromeStyle? = when (value) {
            "UNSET" -> null
            MINIMAL.name -> MINIMAL
            else -> STANDARD // Existing profiles must keep their standard window controls.
        }
    }
}

@Composable
fun currentWindowChromeStyle(): WindowChromeStyle {
    val store = ProfileConfigStore.stateFlow
    val styles = remember(store) {
        store.map { it.workingConfig.windowChromeStyle ?: WindowChromeStyle.STANDARD }.distinctUntilChanged()
    }
    val style by styles.collectAsState(store.value.workingConfig.windowChromeStyle ?: WindowChromeStyle.STANDARD)
    return style
}

enum class WorkspaceWallpaper { GLACIER, SOLID, ONLINE }

data class WorkspaceSlotAppearance(
    val windowChrome: WindowChromeStyle? = null,
    val barIcons: BarIconStyle? = null,
    val wallpaper: WorkspaceWallpaper? = null,
    val onlineWallpaperId: String? = null,
) {
    internal companion object {
        fun fromSaved(windowChrome: String?, icons: String?, wallpaper: String?, onlineId: String?): WorkspaceSlotAppearance {
            val kind = WorkspaceWallpaper.entries.firstOrNull { it.name == wallpaper }
            val validId = onlineId?.takeIf(OnlineWallpaperFile::validId)
            return WorkspaceSlotAppearance(
                WindowChromeStyle.fromSaved(windowChrome),
                BarIconStyle.entries.firstOrNull { it.name == icons },
                kind.takeUnless { it == WorkspaceWallpaper.ONLINE && validId == null },
                validId.takeIf { kind == WorkspaceWallpaper.ONLINE },
            )
        }
    }
}

@Composable
internal fun currentWorkspaceSlotAppearance(): WorkspaceSlotAppearance {
    val store = ProfileConfigStore.stateFlow
    val appearances = remember(store) { store.map { it.workingConfig.appearance }.distinctUntilChanged() }
    val current by appearances.collectAsState(store.value.workingConfig.appearance)
    return current
}

object WindowChromeStyleStore {
    fun setCurrentStyle(ctx: Context, style: WindowChromeStyle): Boolean =
        updateAppearance(ctx) { it.copy(windowChrome = style) }

    internal fun updateAppearance(ctx: Context, change: (WorkspaceSlotAppearance) -> WorkspaceSlotAppearance): Boolean {
        ProfileConfigStore.hydrate(ctx)
        val profile = ProfileConfigStore.stateFlow.value
        return ProfileConfigStore.updateSlotAppearance(ctx, profile.activeSlotId, profile.loadRevision, false, { true }, change)
    }
}
