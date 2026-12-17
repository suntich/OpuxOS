package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import kotlin.math.abs

/** Preview a selection on the screen and with the windows to which it would apply. */
internal data class MultitaskPresetViewport(
    val width: Int,
    val height: Int,
    val density: Float,
    val topInsetDp: Float,
    val order: List<Int>,
    val focusedMain: Int?,
) {
    fun preview(
        key: String,
        preset: MultitaskPreset,
        grid: MultitaskGrid? = null,
        splitPermille: Int = 0,
        sample: Boolean = order.isEmpty(),
    ): MultitaskPresetPreview? {
        val windows = if (sample) (1..sampleCount(preset, grid)).toList() else order
        val plan = MultitaskLayoutPolicy.plan(width, height, density, topInsetDp, windows,
            requestedPage = 0, requestedPreset = preset, focusedMainId = if (sample) null else focusedMain,
            custom = grid, splitPermille = splitPermille) ?: return null
        return MultitaskPresetPreview(key, plan, sample, adapted = preset != MultitaskPreset.AUTO && plan.preset != preset)
    }

    private fun sampleCount(preset: MultitaskPreset, grid: MultitaskGrid?): Int = when {
        grid != null -> grid.mainRows * grid.mainColumns + grid.railRows * grid.railColumns
        preset.isGrid4 -> 5
        preset.isGrid6 -> 7
        preset.isTwin -> 12
        else -> 4
    }
}

internal data class MultitaskPresetPreview(
    val key: String,
    val plan: MultitaskLayout,
    val isExample: Boolean,
    val adapted: Boolean,
) {
    val visibleMains get() = plan.mainIds.size
    val visiblePreviews get() = plan.slots.size - visibleMains
    val hiddenWindows get() = plan.order.size - plan.slots.size

    fun geometry() = listOf(plan.toolbar, plan.emptyLower) + plan.slots.values

    fun smallestPreviewSide(): Int = plan.slots.entries.asSequence()
        .filterNot { plan.isMain(it.key) }.map { minOf(it.value.width, it.value.height) }.minOrNull() ?: 0

    fun mainArea(): Long = plan.slots.entries.asSequence()
        .filter { plan.isMain(it.key) }.sumOf { it.value.width.toLong() * it.value.height }
}

internal object MultitaskPresetRecommendations {
    private const val MAX_RECOMMENDED = 3
    private const val WIDE_MIN_DP = 600

    fun rank(
        viewport: MultitaskPresetViewport, candidates: List<MultitaskPresetPreview>, selectedKey: String,
    ): List<MultitaskPresetPreview> {
        if (viewport.order.size < 2) return emptyList()
        val preferredMains = if (viewport.order.size == 2 || viewport.width / viewport.density >= WIDE_MIN_DP) 2 else 1
        return candidates.asSequence().filterNot { it.isExample || it.adapted }
            .sortedWith(compareBy<MultitaskPresetPreview>(
                { it.plan.pages }, { it.hiddenWindows }, { abs(it.visibleMains - preferredMains) },
                { -it.smallestPreviewSide() }, { -it.mainArea() }, { if (it.key == selectedKey) 0 else 1 },
            ))
            .distinctBy { it.geometry() }.take(MAX_RECOMMENDED).toList()
    }
}

internal fun MultitaskLayout.presetViewport(density: Float, topInsetDp: Float): MultitaskPresetViewport =
    MultitaskPresetViewport(toolbar.width, canvasBottom, density, topInsetDp, order, primary)
