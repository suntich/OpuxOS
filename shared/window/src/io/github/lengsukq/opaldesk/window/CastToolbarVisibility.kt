package io.github.lengsukq.opaldesk.window

internal enum class CastToolbarVisibility { HIDDEN, COLLAPSED, EXPANDED }

internal const val CAST_TOOLBAR_RECOVERY_MS = 8_000L

internal fun castToolbarVisibility(savedVisible: Boolean, upperToolbarOpen: Boolean, recovery: Boolean) = when {
    !savedVisible && !recovery -> CastToolbarVisibility.HIDDEN
    upperToolbarOpen -> CastToolbarVisibility.EXPANDED
    else -> CastToolbarVisibility.COLLAPSED
}

internal data class CastFullscreenActions(val local: Boolean, val remoteApp: Boolean)

internal fun castFullscreenActions(
    mode: CastToolbarVisibility,
    connected: Boolean,
    localImmersive: Boolean,
    remoteAppFullscreen: Boolean,
): CastFullscreenActions {
    val show = connected && mode == CastToolbarVisibility.HIDDEN
    return CastFullscreenActions(local = show && localImmersive, remoteApp = show && remoteAppFullscreen)
}
