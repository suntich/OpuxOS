package io.github.lengsukq.opaldesk.compositor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.github.lengsukq.opaldesk.prefs.MultitaskLayoutBook
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A full-width pinned pane, a control strip and the ordinary one-main workspace below.
 * Persist a fraction of the usable height, never coordinates from a particular display.
 */
internal data class MultitaskSplit(
    val extent: Int,
    val minimum: Int,
    val defaultHeight: Int,
    val height: Int,
    val snapDistance: Int,
) {
    val maximum get() = extent - minimum
    val percent get() = (height * 100.0 / extent).roundToInt()

    fun clamp(px: Int) = px.coerceIn(minimum, maximum)

    fun snap(px: Int): Int {
        val value = clamp(px)
        val half = extent / 2
        val anchor = if (abs(value - half) < abs(value - defaultHeight)) half else defaultHeight
        return if (abs(value - anchor) <= snapDistance) anchor else value
    }

    fun ratio(px: Int) = (clamp(px) * 1000.0 / extent).roundToInt()

    companion object {
        const val STRIP_DP = 48
        private const val MIN_PANE_DP = 120
        private const val MIN_WIDTH_DP = 220

        fun resolve(width: Int, availableHeight: Int, density: Float, permille: Int = 0): MultitaskSplit? {
            val extent = availableHeight - (STRIP_DP * density).roundToInt()
            val minimum = maxOf(MultitaskGridPlanner.MAIN_MIN_PX, (MIN_PANE_DP * density).roundToInt(),
                (extent * .20f).roundToInt())
            if (width < maxOf(MultitaskGridPlanner.MAIN_MIN_PX, (MIN_WIDTH_DP * density).roundToInt()) ||
                extent <= minimum * 2) return null
            // Default to a 16:9 video on a phone. Do not consume the entire bottom workspace on tablets.
            val natural = (width * 9.0 / 16).roundToInt().coerceIn(minimum, extent / 2)
            val ratio = MultitaskLayoutBook.splitOrAuto(permille)
            val target = if (ratio == 0) natural else (extent * (ratio / 1000.0)).roundToInt()
            return MultitaskSplit(extent, minimum, natural, target.coerceIn(minimum, extent - minimum),
                (6 * density).roundToInt())
        }
    }
}

/** MOVE invalidates the draw-only guide. No live window, Surface, input frame or slot changes until UP. */
internal class MultitaskSplitDrag(val layout: MultitaskLayout) {
    private val split = requireNotNull(layout.split)
    private var delta = 0f
    var height by mutableIntStateOf(split.height)
        private set

    fun move(dy: Float) {
        if (!dy.isFinite()) return
        delta += dy
        height = split.snap((split.height + delta).roundToInt())
    }

    fun result(): Int? = if (height == split.height) null else split.ratio(height)
}

internal fun stackedLayout(
    split: MultitaskSplit, width: Int, top: Int, bottom: Int, density: Float, order: List<Int>,
    requestedPage: Int, focused: Int?, preset: MultitaskPreset, splitPermille: Int,
): MultitaskLayout {
    val upper = WindowRect(0, top, width, top + split.height)
    val bar = WindowRect(0, upper.bottom, width, bottom - (split.extent - split.height))
    val lower = WindowRect(0, bar.bottom, width, bottom)
    val base = MultitaskGridPlanner.plan(bar, lower, density, order.drop(1), requestedPage, focused, preset, null)
    val slots = linkedMapOf(order.first() to upper).apply { putAll(base.slots) }
    return base.copy(main = upper, slots = slots, order = order, mainCapacity = 2,
        // One real window: leave it pinned; the lower invitation is UI, not a fake app
        // or an extra virtual display. It accepts the same explicit drop as the next launch.
        newAppRail = if (order.size == 1) lower else base.newAppRail,
        split = split, splitPermille = splitPermille)
}
