package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.geometry.Offset
import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import io.github.lengsukq.opaldesk.prefs.MultitaskRailEdge
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.WindowRect
import kotlin.math.roundToInt

internal enum class MultitaskPreset {
    AUTO, LEFT, RIGHT, TOP, DUAL, GRID4, GRID6, TWIN, TWIN_LEFT, GRID4_RIGHT, GRID6_RIGHT, STACKED, STACKED_RIGHT;

    val isStacked: Boolean get() = this == STACKED || this == STACKED_RIGHT
    val isTwin: Boolean get() = this == TWIN || this == TWIN_LEFT
    val railOnRight: Boolean get() = this == STACKED_RIGHT || this == RIGHT || this == TWIN || this == GRID4_RIGHT || this == GRID6_RIGHT
    val isGrid4: Boolean get() = this == GRID4 || this == GRID4_RIGHT
    val isGrid6: Boolean get() = this == GRID6 || this == GRID6_RIGHT
    val isGrid: Boolean get() = isGrid4 || isGrid6
}

/** Positions in the root canvas, in pixels. Both composition and hit testing use this exact plan. */
internal data class MultitaskLayout(
    val toolbar: WindowRect,
    val main: WindowRect,
    val slots: Map<Int, WindowRect>,
    val order: List<Int>,
    val page: Int,
    val pages: Int,
    val horizontalRail: Boolean,
    val preset: MultitaskPreset = MultitaskPreset.LEFT,
    val newAppRail: WindowRect? = null,
    val focusedMainId: Int? = null,
    val mainCapacity: Int = if (preset.isTwin) 2 else 1,
    val railCapacity: Int = 0,
    val canvasBottom: Int = main.bottom,
    val custom: MultitaskGrid? = null,
    val railEdge: MultitaskRailEdge = when {
        horizontalRail -> MultitaskRailEdge.TOP
        preset.railOnRight -> MultitaskRailEdge.RIGHT
        else -> MultitaskRailEdge.LEFT
    },
    val split: MultitaskSplit? = null,
    val splitPermille: Int = 0,
) {
    val emptyLower get() = newAppRail?.takeIf { split != null && order.size == 1 }
    val workspaceTop get() = if (split == null) toolbar.top else main.top
    val mainIds: List<Int> = order.take(mainCapacity)
    val hasMultipleMains: Boolean get() = mainCapacity > 1
    val hasRail: Boolean get() = order.size > mainCapacity && railCapacity > 0

    fun reconcile(scene: CompositorScene, lastMain: Int?): List<Int> =
        MultitaskLayoutPolicy.reconcilePanes(order, scene, mainCapacity, lastMain, pinFirst = preset.isStacked)

    val primary: Int? get() = focusedMainId?.takeIf { it in mainIds } ?: mainIds.firstOrNull()
    fun isMain(id: Int): Boolean = id in mainIds

    /** A main pane can only move out if there is an actual preview to swap in. */
    fun previewTarget(source: Int?): Int? {
        if (railCapacity == 0 || mainIds.size < mainCapacity) return null
        if (source == null || source !in order) return NEW_RAIL_TARGET
        if (!isMain(source)) return null
        return slots.keys.firstOrNull { !isMain(it) }
    }

    fun isRailDestination(target: Int?): Boolean =
        target != null && target != 0 && !isMain(target) && mainIds.size == mainCapacity && railCapacity > 0

    /** Re-enter from the rail edge, never by flying across from a hidden DeX frame. */
    fun parkedOrigin(): WindowRect {
        val sample = slots.entries.firstOrNull { it.key !in mainIds }?.value ?: toolbar
        return if (railEdge == MultitaskRailEdge.BOTTOM) sample.copy(top = canvasBottom, bottom = canvasBottom + sample.height)
        else if (horizontalRail || slots.size <= 1) sample.copy(top = -sample.height, bottom = 0)
        else if (railEdge == MultitaskRailEdge.RIGHT) sample.copy(left = toolbar.right, right = toolbar.right + sample.width)
        else sample.copy(left = -sample.width, right = 0)
    }

    /** New shortcuts can also target the empty main area before any app is running. */
    fun launchTarget(point: Offset): Int? {
        if (!point.x.isFinite() || !point.y.isFinite()) return null
        if (newAppRail?.let { point.x >= it.left && point.x < it.right && point.y >= it.top && point.y < it.bottom } == true)
            return NEW_RAIL_TARGET
        if (point.x >= main.left && point.x < main.right && point.y >= main.top && point.y < main.bottom)
            return order.firstOrNull() ?: 0
        return slots.entries.firstOrNull { (_, r) ->
            point.x >= r.left && point.x < r.right && point.y >= r.top && point.y < r.bottom
        }?.key
    }

    companion object {
        const val NEW_RAIL_TARGET = -2
    }

    fun dropTarget(source: Int, point: Offset): Int? {
        if (source !in slots || !point.x.isFinite() || !point.y.isFinite()) return null
        return slots.entries.firstOrNull { (id, r) ->
            id != source && point.x >= r.left && point.x < r.right && point.y >= r.top && point.y < r.bottom
        }?.key
    }

    fun drop(source: Int, point: Offset): MultitaskDrop? {
        val target = dropTarget(source, point) ?: return null
        return placeExisting(source, target)
    }

    /** Commands and pointer drops share one placement rule, including off-page shortcuts. */
    fun placeExisting(source: Int, target: Int): MultitaskDrop? {
        if (source !in order || target !in slots || source == target) return null
        if (mainIds.size > 1) {
            val sourceMain = isMain(source)
            val targetMain = isMain(target)
            if (sourceMain && targetMain) return MultitaskDrop.Reorder(order.toMutableList().apply {
                val a = indexOf(source); val b = indexOf(target)
                this[a] = target; this[b] = source
            })
            if (sourceMain != targetMain) return MultitaskDrop.Activate(
                if (sourceMain) target else source, mainIds.indexOf(if (sourceMain) source else target))
        }
        // The daemon owns focus. Do not move either card until focus has actually changed.
        if (source == primary || target == primary) return MultitaskDrop.Activate(if (target == primary) source else target)
        val updated = order.toMutableList()
        val destination = updated.indexOf(target)
        updated.remove(source)
        updated.add(destination, source)
        return MultitaskDrop.Reorder(updated)
    }
}

internal sealed interface MultitaskDrop {
    data class Activate(val id: Int, val mainIndex: Int? = null) : MultitaskDrop
    data class Reorder(val order: List<Int>) : MultitaskDrop
}

internal object MultitaskLayoutPolicy {
    const val WIDE_TOOLBAR_DP = 600f
    const val TOOLBAR_ROW_DP = 48f
    const val TOOLBAR_STACK_DP = 88f
    // Preserve the original phone/tablet cutoff for automatic rails: reclaim the
    // thinner toolbar for content, not extra rows of previews on a landscape phone.
    private const val AUTO_GRID_MIN_WORKSPACE_DP = 408f

    // Never change the native pane height when an app starts, a page appears or focus moves.
    fun toolbarHeightDp(widthDp: Float, heightDp: Float): Float =
        if (widthDp >= WIDE_TOOLBAR_DP || heightDp < 290f) TOOLBAR_ROW_DP else TOOLBAR_STACK_DP

    /** Whole source is visible at all times; preserve proportions, never take a center crop. */
    fun contentFit(sourceWidth: Int, sourceHeight: Int, slotWidth: Int, slotHeight: Int): Pair<Int, Int> {
        val w = slotWidth.coerceAtLeast(1)
        val h = slotHeight.coerceAtLeast(1)
        val sw = sourceWidth.coerceAtLeast(1)
        val sh = sourceHeight.coerceAtLeast(1)
        return if (sw.toLong() * h >= sh.toLong() * w)
            w to (w.toDouble() * sh / sw).roundToInt().coerceIn(1, h)
        else (h.toDouble() * sw / sh).roundToInt().coerceIn(1, w) to h
    }

    fun availablePresets(widthDp: Float, heightDp: Float, stacked: Boolean = heightDp >= 240f && widthDp >= 220f):
        List<MultitaskPreset> = buildList {
        add(MultitaskPreset.AUTO)
        if (stacked) {
            add(MultitaskPreset.STACKED)
            add(MultitaskPreset.STACKED_RIGHT)
        }
        add(MultitaskPreset.LEFT)
        if (widthDp >= 350f) add(MultitaskPreset.RIGHT)
        if (widthDp >= 600f) {
            if (heightDp >= 260f) {
                add(MultitaskPreset.TOP)
                add(MultitaskPreset.TWIN_LEFT)
                add(MultitaskPreset.TWIN)
            }
            if (widthDp >= 760f) add(MultitaskPreset.DUAL)
            if (heightDp >= 200f) {
                add(MultitaskPreset.GRID4)
                add(MultitaskPreset.GRID4_RIGHT)
            }
            if (heightDp >= 300f) {
                add(MultitaskPreset.GRID6)
                add(MultitaskPreset.GRID6_RIGHT)
            }
        }
    }

    /** Preserve explicit ordering even when z-order changes; swap only the incoming and outgoing tasks. */
    fun reconcile(previous: List<Int>, scene: CompositorScene, holdPrimary: Int? = null): List<Int> {
        val visible = scene.visibleWindows.asReversed().map { it.windowId }
        val focus = holdPrimary?.takeIf { it in visible } ?: scene.focusedWindow?.windowId ?: return emptyList()
        val kept = previous.distinct().filterTo(mutableListOf()) { it in visible }
        val at = kept.indexOf(focus)
        if (at < 0) kept.add(0, focus)
        else if (at > 0) {
            kept[at] = kept[0]
            kept[0] = focus
        }
        return kept + visible.filterNot { it in kept }
    }

    /** Keep stable main positions while the daemon owns focus. A new focus replaces exactly one pane. */
    fun reconcilePanes(
        previous: List<Int>, scene: CompositorScene, capacity: Int, lastMain: Int?,
        holdPrimary: Int? = null, requested: MultitaskDrop.Activate? = null, pinFirst: Boolean = false,
    ): List<Int> {
        if (capacity <= 1) return reconcile(previous, scene, holdPrimary)
        val visible = scene.visibleWindows.asReversed().map { it.windowId }
        val focus = holdPrimary?.takeIf { it in visible } ?: scene.focusedWindow?.windowId ?: return emptyList()
        val size = minOf(capacity, visible.size)
        val retained = previous.distinct().filter { it in visible }
        val candidates = (retained + visible).distinct()
        val panes = MutableList(size) { i -> previous.getOrNull(i)?.takeIf { it in visible } }
        val free = candidates.filterNot { it in panes }.toMutableList()
        val explicit = requested?.takeIf { it.id == focus }?.mainIndex?.takeIf { it in panes.indices }
        if (focus !in panes) {
            // If a window closes, fill its vacancy before moving any unaffected pane.
            val ix = explicit ?: panes.indexOf(null).takeIf { it >= 0 }
                ?: panes.indexOf(lastMain).takeIf { !pinFirst && it >= 0 } ?: panes.lastIndex
            val displaced = panes[ix]
            val source = free.indexOf(focus)
            panes[ix] = focus
            if (displaced == null) free.remove(focus)
            else if (focus in retained) free[source] = displaced
            else { free.remove(focus); free.add(0, displaced) }
        } else if (explicit != null && panes[explicit] != focus) {
            panes[panes.indexOf(focus)] = panes[explicit]
            panes[explicit] = focus
        }
        for (i in panes.indices) if (panes[i] == null) panes[i] = free.removeAt(0)
        return panes.filterNotNull() + free
    }

    fun reconcileTwin(previous: List<Int>, scene: CompositorScene, lastMain: Int?,
        holdPrimary: Int? = null, requested: MultitaskDrop.Activate? = null): List<Int> =
        reconcilePanes(previous, scene, 2, lastMain, holdPrimary, requested)

    fun insertLaunchedApp(order: List<Int>, id: Int, target: Int, mainCount: Int = 1): List<Int> {
        val next = order.filterNot { it == id }.toMutableList()
        val at = next.indexOf(target)
        next.add(if (target == MultitaskLayout.NEW_RAIL_TARGET && next.isNotEmpty()) mainCount.coerceAtMost(next.size) else if (at > 0) at else 0, id)
        return next
    }

    fun plan(
        canvasW: Int, canvasH: Int, density: Float, topInsetDp: Float,
        order: List<Int>, requestedPage: Int, requestedPreset: MultitaskPreset = MultitaskPreset.AUTO,
        focusedMainId: Int? = null, custom: MultitaskGrid? = null, splitPermille: Int = 0,
    ): MultitaskLayout? {
        if (canvasW < 4 || canvasH < 8 || !density.isFinite() || density <= 0f || !topInsetDp.isFinite()) return null
        fun px(dp: Float) = (dp * density).roundToInt().coerceAtLeast(1)
        val top = (topInsetDp * density).roundToInt().coerceAtLeast(0)
        val availableHeight = canvasH - top
        if (availableHeight < 3) return null
        // One contiguous docked workspace: the toolbar and panes share exact pixel boundaries.
        val barHeight = minOf(px(toolbarHeightDp(canvasW / density, availableHeight / density)), availableHeight / 2)
        val bar = WindowRect(0, top, canvasW, top + barHeight)
        val body = WindowRect(0, bar.bottom, canvasW, canvasH)
        if (requestedPreset.isStacked && custom == null) {
            val split = MultitaskSplit.resolve(canvasW, availableHeight, density, splitPermille)
            if (split == null) {
                // Only fall back on displays too short for two native panes. Keep the chosen
                // preset and fraction in the slot, including when the screen rotates back.
                val fallback = if (requestedPreset.railOnRight) MultitaskPreset.TWIN else MultitaskPreset.TWIN_LEFT
                return plan(canvasW, canvasH, density, topInsetDp, order, requestedPage, fallback, focusedMainId)
                    ?.copy(splitPermille = splitPermille)
            }
            if (order.isNotEmpty()) return stackedLayout(split, canvasW, top, canvasH, density, order,
                requestedPage, focusedMainId, requestedPreset, splitPermille)
            return MultitaskLayout(bar, body, emptyMap(), order, 0, 1, false, requestedPreset,
                mainCapacity = 2, splitPermille = splitPermille)
        }
        val narrow = body.width < px(350f)
        val eligible = availablePresets(body.width / density, body.height / density)
        val preset = when {
            narrow -> if (body.height >= px(300f)) MultitaskPreset.TOP else MultitaskPreset.LEFT
            body.width < px(600f) -> if (requestedPreset.railOnRight) MultitaskPreset.RIGHT else MultitaskPreset.LEFT
            requestedPreset == MultitaskPreset.DUAL && order.size < 3 -> MultitaskPreset.LEFT
            requestedPreset.isGrid6 && requestedPreset !in eligible && MultitaskPreset.GRID4 in eligible ->
                if (requestedPreset.railOnRight) MultitaskPreset.GRID4_RIGHT else MultitaskPreset.GRID4
            requestedPreset != MultitaskPreset.AUTO && requestedPreset in eligible -> requestedPreset
            else -> MultitaskPreset.LEFT
        }
        val grid = custom?.takeIf { it.isValid() }
        if (grid != null || preset.isTwin ||
            (requestedPreset in setOf(MultitaskPreset.AUTO, MultitaskPreset.LEFT, MultitaskPreset.RIGHT) &&
                body.width >= px(600f) && availableHeight >= px(AUTO_GRID_MIN_WORKSPACE_DP))) {
            return MultitaskGridPlanner.plan(bar, body, density, order, requestedPage, focusedMainId, preset, grid)
        }
        val horizontal = preset == MultitaskPreset.TOP
        val length = if (horizontal) body.width else body.height
        val capacity = when {
            preset.isGrid4 -> 4
            preset.isGrid6 -> 6
            horizontal -> (length / px(80f)).coerceAtMost(3)
            body.width < px(350f) || body.height < px(92f) -> 0
            else -> (length / px(94f)).coerceAtMost(3)
        }
        val breadth = if (horizontal) minOf(px(116f), body.height / 4)
            else (body.width * if (preset.isGrid) .38f else if (canvasW > canvasH) .213f else .25f).roundToInt().coerceIn(1, body.width - 1)
        if (capacity == 0 || order.size <= 1) {
            // With just one app, dragging a fresh shortcut can reveal the future side rail.
            // Use exactly the same width and side the next real two-app layout will use.
            val newRail = if (capacity == 0 || order.size != 1 || breadth <= 0) null else when (preset) {
                MultitaskPreset.TOP -> body.copy(bottom = body.top + breadth)
                MultitaskPreset.RIGHT, MultitaskPreset.GRID4_RIGHT, MultitaskPreset.GRID6_RIGHT -> body.copy(left = body.right - breadth)
                else -> body.copy(right = body.left + breadth)
            }
            return MultitaskLayout(bar, body, order.firstOrNull()?.let { mapOf(it to body) }.orEmpty(),
                order, 0, 1, horizontal, preset, newRail, railCapacity = capacity)
        }
        val pages = (order.size - 2) / capacity + 1
        val page = requestedPage.coerceIn(0, pages - 1)
        val railIds = order.drop(1 + page * capacity).take(capacity)
        val actualPreset = if (preset == MultitaskPreset.DUAL && railIds.size < 2) MultitaskPreset.LEFT else preset
        val main = when (actualPreset) {
            MultitaskPreset.TOP -> body.copy(top = body.top + breadth)
            MultitaskPreset.RIGHT, MultitaskPreset.GRID4_RIGHT, MultitaskPreset.GRID6_RIGHT -> body.copy(right = body.right - breadth)
            MultitaskPreset.DUAL -> body.copy(left = body.left + breadth, right = body.right - breadth)
            else -> body.copy(left = body.left + breadth)
        }
        val slots = linkedMapOf(order.first() to main)
        // Distribute remainder pixels exactly; no center gaps, shadows or exposed wallpaper.
        fun fillRail(ids: List<Int>, rail: WindowRect, alongWidth: Boolean) {
            val extent = if (alongWidth) rail.width else rail.height
            ids.forEachIndexed { i, id ->
                val start = extent * i / ids.size
                val end = extent * (i + 1) / ids.size
                slots[id] = if (alongWidth) rail.copy(left = rail.left + start, right = rail.left + end)
                    else rail.copy(top = rail.top + start, bottom = rail.top + end)
            }
        }
        when (actualPreset) {
            MultitaskPreset.TOP -> fillRail(railIds, body.copy(bottom = main.top), true)
            MultitaskPreset.RIGHT -> fillRail(railIds, body.copy(left = main.right), false)
            MultitaskPreset.DUAL -> {
                val leftCount = (railIds.size + 1) / 2
                fillRail(railIds.take(leftCount), body.copy(right = main.left), false)
                fillRail(railIds.drop(leftCount), body.copy(left = main.right), false)
            }
            MultitaskPreset.GRID4, MultitaskPreset.GRID6, MultitaskPreset.GRID4_RIGHT, MultitaskPreset.GRID6_RIGHT -> {
                val rail = if (actualPreset.railOnRight) body.copy(left = main.right) else body.copy(right = main.left)
                val rows = (railIds.size + 1) / 2
                // Keep the pane filled even when there are fewer apps than the selected capacity.
                repeat(rows) { row ->
                    val rowArea = rail.copy(top = rail.top + rail.height * row / rows,
                        bottom = rail.top + rail.height * (row + 1) / rows)
                    fillRail(railIds.drop(row * 2).take(2), rowArea, true)
                }
            }
            else -> fillRail(railIds, body.copy(right = main.left), false)
        }
        return MultitaskLayout(bar, main, slots, order, page, pages, horizontal, actualPreset,
            railCapacity = capacity)
    }
}
