package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import io.github.lengsukq.opaldesk.prefs.MultitaskRailEdge
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

/**
 * A tile is a presentation slot, not a request for another virtual display.
 * The grid never depends on which page or app has focus, so switching is GPU-only.
 */
internal object MultitaskGridPlanner {
    private const val PREVIEW_MIN_DP = 64f
    const val MAIN_MIN_PX = 260 // daemon's minimum independently resizable presentation
    private const val MAX_RAIL_SHARE = .42f
    private const val STACKED_PHONE_RAIL_SHARE = .28f

    private data class Shape(val rows: Int, val columns: Int) {
        val size get() = rows * columns
    }

    fun plan(
        bar: WindowRect, body: WindowRect, density: Float, order: List<Int>, requestedPage: Int,
        focused: Int?, preset: MultitaskPreset, custom: MultitaskGrid?,
    ): MultitaskLayout {
        val side = if (preset.railOnRight) MultitaskRailEdge.RIGHT else MultitaskRailEdge.LEFT
        val spec = custom ?: MultitaskGrid(
            mainColumns = if (preset.isTwin) 2 else 1,
            railRows = if (body.height / density >= 550f) 5 else 4,
            railColumns = if (body.width / density >= 700f) 2 else 1, edge = side,
        )
        val previewMin = (PREVIEW_MIN_DP * density).roundToInt().coerceAtLeast(1)
        val minW = maxOf(MAIN_MIN_PX, (136 * density).roundToInt())
        val minH = maxOf(MAIN_MIN_PX, (116 * density).roundToInt())
        val edge = when {
            spec.edge.side && body.width < minW + previewMin && body.height >= minH + previewMin -> MultitaskRailEdge.TOP
            !spec.edge.side && body.height < minH + previewMin && body.width >= minW + previewMin -> side
            else -> spec.edge
        }
        val sideRail = edge.side
        val main = Shape(
            minOf(spec.mainRows, ((body.height - if (sideRail) 0 else previewMin) / minH).coerceAtLeast(1)),
            minOf(spec.mainColumns, ((body.width - if (sideRail) previewMin else 0) / minW).coerceAtLeast(1)),
        )
        val extent = if (sideRail) body.width else body.height
        val minMain = if (sideRail) main.columns * minW else main.rows * minH
        val share = if (preset.isStacked && sideRail && body.width / density < 600f)
            STACKED_PHONE_RAIL_SHARE else MAX_RAIL_SHARE
        val limit = minOf((extent * share).roundToInt(), extent - minMain).coerceAtLeast(0)
        val rail = Shape(
            minOf(spec.railRows, (if (sideRail) body.height else limit) / previewMin),
            minOf(spec.railColumns, (if (sideRail) limit else body.width) / previewMin),
        )
        val count = (order.size - main.size).coerceAtLeast(0)
        // A tablet with four tasks in a ten-slot rail needs only one column, not two.
        // Size to the populated grid (or the next app's drop target on an empty rail).
        // Once paginated, use the full grid so flipping pages never resizes native panes.
        val occupied = count.coerceAtLeast(1).coerceAtMost(rail.size)
        val span = if (sideRail) rail.rows else rail.columns
        val bands = if (occupied == 0) 0 else 1 + (occupied - 1) / span
        val cells = if (bands == 0) 0 else 1 + (occupied - 1) / bands
        val num = bands * (if (sideRail) main.rows else main.columns)
        val den = num + cells * (if (sideRail) main.columns else main.rows)
        val minimum = bands * previewMin
        val breadth = if (occupied == 0) 0 else (extent.toDouble() * num / den).roundToInt().coerceIn(minimum, limit)
        val strip = when (edge) {
            MultitaskRailEdge.LEFT -> body.copy(right = body.left + breadth)
            MultitaskRailEdge.RIGHT -> body.copy(left = body.right - breadth)
            MultitaskRailEdge.TOP -> body.copy(bottom = body.top + breadth)
            MultitaskRailEdge.BOTTOM -> body.copy(top = body.bottom - breadth)
        }
        val visible = count > 0 && rail.size > 0
        val area = if (!visible) body else when (edge) {
            MultitaskRailEdge.LEFT -> body.copy(left = strip.right)
            MultitaskRailEdge.RIGHT -> body.copy(right = strip.left)
            MultitaskRailEdge.TOP -> body.copy(top = strip.bottom)
            MultitaskRailEdge.BOTTOM -> body.copy(bottom = strip.top)
        }
        val slots = linkedMapOf<Int, WindowRect>()
        val mains = order.take(main.size)
        fill(slots, mains, area, main, byColumn = false)
        val pages = if (visible) 1 + (count - 1) / rail.size else 1
        val page = requestedPage.coerceIn(0, pages - 1)
        if (visible) {
            val ids = order.drop(main.size + page * rail.size).take(rail.size)
            fill(slots, ids, strip, rail, byColumn = sideRail)
        }
        val target = when {
            visible || order.isEmpty() -> null
            mains.size < main.size -> {
                val future = mutableMapOf<Int, WindowRect>()
                fill(future, mains + Int.MAX_VALUE, body, main, byColumn = false)
                future[Int.MAX_VALUE]
            }
            rail.size > 0 -> strip
            else -> null
        }
        return MultitaskLayout(bar, slots.values.firstOrNull() ?: body, slots, order, page, pages,
            !sideRail, preset, target, focused, main.size, rail.size, body.bottom, custom, edge)
    }

    private val MultitaskRailEdge.side get() = this == MultitaskRailEdge.LEFT || this == MultitaskRailEdge.RIGHT

    /** Pack a partial page without empty placeholders. Remainder pixels belong to exactly one cell. */
    private fun fill(
        slots: MutableMap<Int, WindowRect>, ids: List<Int>, area: WindowRect, grid: Shape, byColumn: Boolean,
    ) {
        if (ids.isEmpty()) return
        val span = if (byColumn) grid.rows else grid.columns
        val bands = (ids.size + span - 1) / span
        // Balanced bands keep the last tile from growing into an oversized, almost-empty strip.
        var i = 0
        repeat(bands) { b ->
            val cells = ids.size / bands + if (b < ids.size % bands) 1 else 0
            repeat(cells) { c ->
                val col = if (byColumn) b else c
                val row = if (byColumn) c else b
                val w = if (byColumn) bands else cells
                val h = if (byColumn) cells else bands
                slots[ids[i++]] = WindowRect(
                    area.left + area.width * col / w, area.top + area.height * row / h,
                    area.left + area.width * (col + 1) / w, area.top + area.height * (row + 1) / h,
                )
            }
        }
    }
}
