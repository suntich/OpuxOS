package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.StageModeConfig
import io.github.lengsukq.opaldesk.prefs.StageRailDensity
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

/** One geometry for the renderer, drawer, live-window drag, thumbnails and switch ghosts. */
internal data class StageRailPlan(
    val edge: StageRailPosition,
    val safe: WindowRect,
    val widthDp: Float,
    val heightDp: Float,
    val overlay: Boolean,
    val workArea: WindowRect?,
    val densityStyle: StageRailDensity = StageRailDensity.STANDARD,
) {
    val bottom get() = edge == StageRailPosition.BOTTOM
    val right get() = edge == StageRailPosition.RIGHT
    val horizontal get() = bottom || edge == StageRailPosition.TOP
    val depthDp get() = if (horizontal) heightDp else widthDp

    fun drawerInset(edge: StageRailPosition): Float = if (edge == this.edge) depthDp + 6f else 0f

    fun nearEdge(x: Float, y: Float, density: Float): Boolean {
        if (x < safe.left || x > safe.right || y < safe.top || y > safe.bottom) return false
        val distance = when {
            bottom -> safe.bottom - y
            horizontal -> y - safe.top
            right -> safe.right - x
            else -> x - safe.left
        }
        return distance <= 24f * density
    }

    fun overlaps(frame: WindowRect, density: Float): Boolean {
        val margin = (depthDp + 6f) * density
        return when {
            bottom -> frame.bottom > safe.bottom - margin
            horizontal -> frame.top < safe.top + margin
            right -> frame.right > safe.right - margin
            else -> frame.left < safe.left + margin
        }
    }

    companion object {
        fun resolve(
            width: Int, height: Int, density: Float, compact: Boolean, prefs: StageModeConfig,
            left: Float, right: Float, top: Float, bottom: Float,
        ): StageRailPlan {
            val scale = density.takeIf { it.isFinite() && it > 0f } ?: 1f
            fun px(dp: Float) = (dp.coerceAtLeast(0f) * scale).roundToInt()
            val safe = WindowRect(px(left), px(top), width - px(right), height - px(bottom))
            val w = safe.width / scale
            val h = safe.height / scale
            val edge = when {
                prefs.railPosition != StageRailPosition.AUTO -> prefs.railPosition
                StageWorkspaceLayout.usesTopRail(safe.width, safe.height) ->
                    if (top > bottom + 48f) StageRailPosition.BOTTOM else StageRailPosition.TOP
                left > right -> StageRailPosition.RIGHT
                else -> StageRailPosition.LEFT
            }
            val horizontal = edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM
            val small = compact || minOf(w, h) < 480f
            val large = !small && maxOf(w, h) >= 1300f
            val standardWidth = when {
                horizontal -> if (small) 96f else 120f
                large -> 132f
                else -> StageWorkspaceLayout.railWidthDp(width, scale, small, left, right).coerceAtLeast(84f)
            }.coerceAtMost((w - 12f).coerceAtLeast(48f))
            val baseHeight = when {
                small -> StageWorkspaceLayout.TOP_RAIL_HEIGHT_DP - 12f
                large -> 108f
                else -> 96f
            }
            // Side rails can spend vertical room on tall captures without widening the rail
            // or reducing the work area. Keep short screens dense and reserve room for tools.
            val standardHeight = (if (horizontal) baseHeight else {
                val fourSlots = (h - 112f) / 4f
                maxOf(baseHeight, minOf(standardWidth * 1.7f, fourSlots))
            }).coerceAtMost((h - 12f).coerceAtLeast(48f))
            val (railWidth, railHeight) = when (prefs.railDensity) {
                StageRailDensity.STANDARD -> standardWidth to standardHeight
                StageRailDensity.COMPACT -> (standardWidth * .8f).coerceAtLeast(60f) to
                    (standardHeight * .78f).coerceAtLeast(60f)
                StageRailDensity.ICONS -> 60f to 60f
            }
            val reservation = if (horizontal) railHeight + 4f else railWidth
            fun area(reserved: Float) = StageWorkspaceLayout.workArea(width, height, scale, reserved,
                edge == StageRailPosition.RIGHT, left, right, top, bottom, horizontal, edge == StageRailPosition.BOTTOM)
            // A tiny split-screen pane must keep a tappable tab, never a compressed or invalid window.
            val cramped = if (horizontal) h - reservation < 220f else w - reservation < 260f
            val reserved = if (prefs.autoHideRail || cramped) null else area(reservation)
            return StageRailPlan(edge, safe, railWidth, railHeight, reserved == null, reserved ?: area(0f), prefs.railDensity)
        }
    }
}
