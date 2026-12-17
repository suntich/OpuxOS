package io.github.lengsukq.opaldesk.compositor

import kotlin.math.round
import io.github.lengsukq.opaldesk.prefs.StageRailDensity

/** Stack the two rail actions across the short axis so adding group management
 * never steals a preview slot on a compact phone. */
internal data class StageRailActionLayout(val touchDp: Float, val stacked: Boolean) {
    companion object {
        const val GAP_DP = 2f
        fun resolve(rail: StageRailPlan): StageRailActionLayout {
            val half = (rail.depthDp - GAP_DP) / 2f
            val stacked = half >= 40f
            return StageRailActionLayout(if (stacked) kotlin.math.floor(half).coerceAtMost(48f) else 48f, stacked)
        }
    }
}

/** Use the screenshot aspect, not title length or the unscaled app frame, to size a rail item. */
internal data class StageRailTileLayout(
    val widthDp: Float, val heightDp: Float, val captionDp: Float,
    val previewWidthDp: Float, val previewHeightDp: Float,
    val primaryWeight: Float, val stackWeight: Float, val stackHeights: List<Float>,
) {
    /** Only a solitary, legible screenshot turns towards the canvas. Never distort a group mosaic. */
    fun tiltDegrees(rail: StageRailPlan): Float {
        val shortEdge = minOf(previewWidthDp, previewHeightDp)
        if (stackHeights.isNotEmpty() || shortEdge < 22f) return 0f
        val amount = ((shortEdge - 18f) / 14f).coerceIn(0f, 1f)
        return amount * when {
            rail.bottom -> 15f
            rail.horizontal -> -15f
            rail.right -> -22f
            else -> 22f
        }
    }

    companion object {
        const val GAP_DP = 2f
        private const val TOUCH_DP = 48f
        private const val CAPTION_DP = 26f

        fun resolve(rail: StageRailPlan, aspects: List<Float>): StageRailTileLayout {
            if (rail.densityStyle == StageRailDensity.ICONS)
                return StageRailTileLayout(48f, 48f, 0f, 34f, 34f, 1f, 0f, emptyList())
            val maxWidth = (rail.widthDp - 12f).coerceAtLeast(TOUCH_DP)
            val height = (rail.heightDp - 12f).coerceAtLeast(TOUCH_DP)
            val caption = minOf(CAPTION_DP, height / 2f)
            val available = if (aspects.isEmpty() && !rail.horizontal) minOf(36f, height - caption) else height - caption
            // Extremely tall/narrow captures still fit inside the handle via ContentScale.Fit.
            val ratios = aspects.take(3).map { ratio ->
                ratio.takeIf { it > 0f && it.isFinite() }?.coerceIn(.25f, 4f) ?: 1f
            }
            val primary = ratios.firstOrNull() ?: 1f
            // One full-height preview plus at most two stacked companions of equal width.
            val stack = ratios.drop(1).map { 1f / it }
            val stackRatio = if (stack.isEmpty()) 0f else 1f / stack.sum()
            val gap = if (stack.isEmpty()) 0f else GAP_DP
            val stackGap = if (stack.size > 1) GAP_DP else 0f
            val previewHeight = minOf(available, (maxWidth - gap + stackGap * stackRatio) / (primary + stackRatio))
            val left = primary * previewHeight
            val right = (previewHeight - stackGap) * stackRatio
            val previewWidth = (left + gap + right).coerceAtMost(maxWidth)
            // Keep the column rail aligned. A horizontal rail can mix narrow and wide groups.
            val width = if (rail.horizontal) round(previewWidth).coerceIn(TOUCH_DP, maxWidth) else maxWidth
            // Side rails should not reserve a tall phone slot for a wide app or a group mosaic.
            val tileHeight = if (rail.horizontal) height else (previewHeight + caption).coerceIn(TOUCH_DP, height)
            return StageRailTileLayout(width, tileHeight, caption, minOf(width, previewWidth),
                previewHeight, left, right, stack)
        }
    }
}
