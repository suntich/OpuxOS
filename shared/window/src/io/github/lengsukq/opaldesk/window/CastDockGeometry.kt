package io.github.lengsukq.opaldesk.window

import kotlin.math.roundToInt

internal enum class CastDockEdge { LEFT, TOP, RIGHT, BOTTOM }
internal data class CastDockPoint(val x: Int, val y: Int)
internal data class CastDockSize(val width: Int, val height: Int)

internal data class CastDockBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = (right - left).coerceAtLeast(1)
    val height get() = (bottom - top).coerceAtLeast(1)
    val wide get() = width > height

    fun fit(size: CastDockSize) = CastDockSize(size.width.coerceIn(1, width), size.height.coerceIn(1, height))

    fun clamp(point: CastDockPoint, size: CastDockSize): CastDockPoint {
        val f = fit(size)
        return CastDockPoint(
            point.x.coerceIn(left, left + width - f.width),
            point.y.coerceIn(top, top + height - f.height),
        )
    }

    fun inset(left: Int, top: Int, right: Int, bottom: Int): CastDockBounds {
        val x = (this.left + left.coerceAtLeast(0)).coerceAtMost(this.left + width - 1)
        val y = (this.top + top.coerceAtLeast(0)).coerceAtMost(this.top + height - 1)
        return CastDockBounds(
            x, y,
            (this.right - right.coerceAtLeast(0)).coerceAtLeast(x + 1),
            (this.bottom - bottom.coerceAtLeast(0)).coerceAtLeast(y + 1),
        )
    }
}

/** Relative free position or along-edge anchor. No saved screen pixels, video sizes, or network identity. */
internal data class CastDockAnchor(val x: Float = .5f, val y: Float = 0f, val edge: CastDockEdge? = null) {
    fun place(bounds: CastDockBounds, size: CastDockSize): CastDockPoint {
        val f = bounds.fit(size)
        val dx = bounds.width - f.width
        val dy = bounds.height - f.height
        return CastDockPoint(
            bounds.left + when (edge) {
                CastDockEdge.LEFT -> 0
                CastDockEdge.RIGHT -> dx
                else -> (fraction(x) * dx).roundToInt()
            },
            bounds.top + when (edge) {
                CastDockEdge.TOP -> 0
                CastDockEdge.BOTTOM -> dy
                else -> (fraction(y) * dy).roundToInt()
            },
        )
    }

    companion object {
        fun at(bounds: CastDockBounds, size: CastDockSize, point: CastDockPoint, edge: CastDockEdge? = null): CastDockAnchor {
            val f = bounds.fit(size)
            val position = bounds.clamp(point, f)
            return CastDockAnchor(
                (position.x - bounds.left).toFloat() / (bounds.width - f.width).coerceAtLeast(1),
                (position.y - bounds.top).toFloat() / (bounds.height - f.height).coerceAtLeast(1),
                edge,
            )
        }

        private fun fraction(value: Float) = if (value.isFinite()) value.coerceIn(0f, 1f) else .5f
    }
}

internal object CastDockGeometry {
    const val SNAP_DP = 24
    const val DETACH_DP = 36
    const val TARGET_DP = 48
    const val SETTLE_MS = 180L

    /** Use the start-to-current displacement, not instantaneous velocity: a slow drag can dock. */
    fun candidate(
        bounds: CastDockBounds,
        size: CastDockSize,
        point: CastDockPoint,
        delta: CastDockPoint,
        previous: CastDockEdge?,
        density: Float,
    ): CastDockEdge? {
        val f = bounds.fit(size)
        val p = bounds.clamp(point, f)
        fun gap(edge: CastDockEdge) = when (edge) {
            CastDockEdge.LEFT -> p.x - bounds.left
            CastDockEdge.TOP -> p.y - bounds.top
            CastDockEdge.RIGHT -> bounds.left + bounds.width - f.width - p.x
            CastDockEdge.BOTTOM -> bounds.top + bounds.height - f.height - p.y
        }
        if (previous != null && gap(previous) < DETACH_DP * density) return previous
        val approach = 8 * density
        fun approaching(edge: CastDockEdge) = when (edge) {
            CastDockEdge.LEFT -> delta.x <= -approach
            CastDockEdge.TOP -> delta.y <= -approach
            CastDockEdge.RIGHT -> delta.x >= approach
            CastDockEdge.BOTTOM -> delta.y >= approach
        }
        // In a corner, prefer the nearest edge, then the greater drag along its normal.
        return CastDockEdge.entries
            .filter { approaching(it) && gap(it) <= SNAP_DP * density }
            .minWithOrNull(compareBy<CastDockEdge> { gap(it) }.thenByDescending {
                if (it == CastDockEdge.LEFT || it == CastDockEdge.RIGHT) kotlin.math.abs(delta.x)
                else kotlin.math.abs(delta.y)
            })
    }

    /** Keep the centre aligned when the same live surface changes footprint. */
    fun recenter(point: CastDockPoint, from: CastDockSize, to: CastDockSize) = CastDockPoint(
        point.x + (from.width - to.width) / 2,
        point.y + (from.height - to.height) / 2,
    )

    /** The card gets a usable hit area even for unusual stream aspect ratios. */
    fun previewSize(bounds: CastDockBounds, video: CastDockSize, density: Float): CastDockSize {
        val maxSide = (132 * density).roundToInt().coerceAtLeast(1)
        val minSide = (TARGET_DP * density).roundToInt().coerceIn(1, maxSide)
        val ratio = video.width.coerceAtLeast(1).toFloat() / video.height.coerceAtLeast(1)
        return bounds.fit(if (ratio >= 1f) CastDockSize(maxSide, (maxSide / ratio).roundToInt().coerceAtLeast(minSide))
        else CastDockSize((maxSide * ratio).roundToInt().coerceAtLeast(minSide), maxSide))
    }
}
