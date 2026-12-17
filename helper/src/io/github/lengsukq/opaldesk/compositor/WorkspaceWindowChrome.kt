package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.WindowChromeStyle
import io.github.lengsukq.opaldesk.protocol.CompositorGeometry
import io.github.lengsukq.opaldesk.protocol.CompositorScene

internal const val COMPACT_WINDOW_HEADER_DP = 20f

internal val LocalWorkspaceWindowChrome = staticCompositionLocalOf { WorkspaceWindowChrome() }

internal data class WorkspaceWindowChrome(val minimal: Boolean = false, val compactHeightPx: Int = 0) {
    fun captionPx(density: Density): Int =
        compactHeightPx.takeIf { it > 0 } ?: with(density) { CompositorGeometry.HEADER_HEIGHT_DP.dp.roundToPx() }
}

internal fun supportsMinimalWindowChrome(mode: WorkspaceMode, hasStageArea: Boolean): Boolean =
    mode == WorkspaceMode.DESKTOP || (mode == WorkspaceMode.STAGE && hasStageArea)

internal fun windowChromeRequestPx(style: WindowChromeStyle?, allowed: Boolean, density: Density): Int =
    if (allowed && style == WindowChromeStyle.MINIMAL) with(density) { COMPACT_WINDOW_HEADER_DP.dp.roundToPx() } else 0

internal fun workspaceWindowChrome(
    allowed: Boolean, requestedMinimal: Boolean, scene: CompositorScene, rendererGeneration: Long?,
): WorkspaceWindowChrome {
    if (!allowed) return WorkspaceWindowChrome()
    // An older daemon can still render R6's full-height minimal bar. Use the slimmer hit geometry
    // only with the matching owner acknowledgement, carried alongside the new app buffer specs.
    val acceptedHeight = scene.compactHeaderPx.takeIf {
        rendererGeneration != null && rendererGeneration > 0 && rendererGeneration == scene.chromeRendererGeneration
    } ?: return WorkspaceWindowChrome(minimal = requestedMinimal)
    return WorkspaceWindowChrome(minimal = acceptedHeight > 0, compactHeightPx = acceptedHeight)
}
