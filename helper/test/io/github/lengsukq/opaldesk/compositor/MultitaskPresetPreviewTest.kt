package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import org.junit.Assert.*
import org.junit.Test

class MultitaskPresetPreviewTest {
    @Test fun previewUsesTheActualCanvasInsetsAndFirstPageIncludingTheStoredSplit() {
        val order = listOf(6, 1, 7, 12, 14, 2)
        val viewport = MultitaskPresetViewport(1440, 3184, 3.5f, 29f, order, 6)
        val preset = MultitaskPreset.STACKED_RIGHT
        val preview = viewport.preview(preset.name, preset, splitPermille = 440)!!
        assertEquals(MultitaskLayoutPolicy.plan(1440, 3184, 3.5f, 29f, order,
            0, preset, focusedMainId = 6, splitPermille = 440), preview.plan)
        assertEquals(2, preview.visibleMains)
        assertEquals(6, preview.plan.order.size)
        assertNotNull(preview.plan.split)
        assertFalse(preview.isExample)
    }

    @Test fun realPreviewFitsDifferentCapacitiesForTheSamePreset() {
        val grid = MultitaskGrid(mainColumns = 2, railRows = 5, railColumns = 2)
        val order = (1..12).toList()
        val wide = MultitaskPresetViewport(2560, 1600, 2f, 28f, order, 1)
        val compact = wide.copy(width = 970, height = 1800, density = 3.5f)
        val full = wide.preview("mine", MultitaskPreset.AUTO, grid)!!
        val fitted = compact.preview("mine", MultitaskPreset.AUTO, grid)!!
        assertEquals(10, full.visiblePreviews)
        assertEquals(1, full.plan.pages)
        assertTrue(fitted.visiblePreviews in 0..9)
        assertTrue(fitted.hiddenWindows > 0)
        assertTrue(fitted.plan.slots.values.all { it.left >= 0 && it.right <= compact.width })
    }

    @Test fun emptyScreenShowsLabeledExampleButNeverRecommendsAnArbitraryPreset() {
        val viewport = MultitaskPresetViewport(2560, 1600, 2f, 28f, emptyList(), null)
        val preview = viewport.preview("sample", MultitaskPreset.GRID6)!!
        assertTrue(preview.isExample)
        assertEquals(6, preview.visiblePreviews)
        assertTrue(MultitaskPresetRecommendations.rank(viewport, listOf(preview), preview.key).isEmpty())
    }

    @Test fun recommendationsPreferCoverageAndAvoidDuplicateShapesOrFallbacks() {
        val viewport = MultitaskPresetViewport(2560, 1600, 2f, 28f, (1..12).toList(), 1)
        val plans = MultitaskPreset.entries.mapNotNull { viewport.preview(it.name, it) }
        val recommendations = MultitaskPresetRecommendations.rank(viewport, plans, "TWIN")
        assertFalse(recommendations.isEmpty())
        assertTrue(recommendations.size <= 3)
        assertEquals(1, recommendations.first().plan.pages)
        assertEquals(0, recommendations.first().hiddenWindows)
        assertEquals(recommendations.size, recommendations.map { it.geometry() }.distinct().size)
        assertFalse(recommendations.any { it.adapted })
        val portrait = viewport.copy(width = 1080, height = 2280, density = 3.5f, order = (1..3).toList())
        val unavailable = portrait.preview("desktop-grid", MultitaskPreset.GRID6)!!
        assertTrue(unavailable.adapted)
        assertTrue(MultitaskPresetRecommendations.rank(portrait, listOf(unavailable), "").isEmpty())
    }
}
