package io.github.lengsukq.opaldesk.compositor

import androidx.compose.ui.Alignment
import io.github.lengsukq.opaldesk.prefs.MultitaskGrid
import io.github.lengsukq.opaldesk.prefs.MultitaskRailEdge
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class MultitaskChromeTest {
    @Test fun tabletAndDesktopKeepEveryWindowActionWithoutChargingASecondRow() {
        for (d in listOf(.75f, 1f, 1.25f, 2f, 3.5f)) for (width in listOf(600, 720, 760, 900, 1280, 1920)) {
            val w = (width * d).roundToInt()
            val h = (850 * d).roundToInt()
            val empty = requireNotNull(MultitaskLayoutPolicy.plan(w, h, d, 28f, emptyList(), 0))
            assertEquals((48 * d).roundToInt(), empty.toolbar.height)
            for (count in listOf(1, 4, 13, 22)) {
                val plan = requireNotNull(MultitaskLayoutPolicy.plan(w, h, d, 28f, (1..count).toList(), 2))
                assertEquals(empty.toolbar, plan.toolbar)
                val bar = MultitaskToolbar.resolve(w / d, plan.toolbar.height / d, true, plan.pages > 1)
                assertFalse(bar.twoRows)
                assertTrue(bar.fullControls)
                assertFalse(bar.scrollAll)
                val fixed = 16 + 7 * MultitaskToolbar.TILE_DP +
                    (if (bar.showLayoutName) MultitaskToolbar.LAYOUT_DP else MultitaskToolbar.TILE_DP) +
                    (if (bar.showStatus) MultitaskToolbar.STATUS_DP else 0) +
                    (if (plan.pages > 1) MultitaskToolbar.PAGE_DP else 0)
                assertTrue(width - fixed >= 3 * MultitaskToolbar.TILE_DP + 6)
            }
        }
    }

    @Test fun portraitKeepsTwoLevelsAndShortLandscapeDoesNotSuddenlyGrowExtraPreviewColumns() {
        val order = (1..10).toList()
        val phone = requireNotNull(MultitaskLayoutPolicy.plan(1440, 3200, 3.5f, 28f, order, 0))
        assertEquals(308, phone.toolbar.height)
        val rotated = requireNotNull(MultitaskLayoutPolicy.plan(3200, 1440, 3.5f, 28f, order, 0))
        assertEquals(168, rotated.toolbar.height)
        assertEquals(3, rotated.railCapacity)
        assertEquals(3, rotated.pages)
        assertEquals(1, rotated.primary)
        assertEquals(rotated.toolbar.bottom, rotated.main.top)
        val narrow = MultitaskToolbar.resolve(240f, 88f, true, true)
        assertTrue(narrow.scrollControls)
        assertTrue(narrow.fullControls)
    }

    @Test fun previewMarksPreferUnusedMarginsAndDoNotCrowdDenseTiles() {
        for (d in listOf(1f, 1.5f, 2f, 3.5f)) {
            fun mark(w: Int, h: Int) =
                MultitaskPreviewMark.resolve((w * d).roundToInt(), (h * d).roundToInt(), 900, 900, d)
            assertNull(mark(40, 300))
            assertNull(mark(64, 64))
            assertEquals(Alignment.BottomCenter, mark(70, 150)?.alignment)
            assertEquals(Alignment.CenterStart, mark(150, 70)?.alignment)
            assertEquals(Alignment.BottomStart, mark(105, 105)?.alignment)
            assertEquals(23f, mark(320, 320)?.iconDp)
            for (side in 92..300) {
                val badge = requireNotNull(mark(side, side))
                assertTrue((badge.iconDp + 2 * MultitaskPreviewMark.RIM) / side <= .21f)
            }
        }
    }

    @Test fun diagramsUseRealPanesAndShowEveryCustomMainAndPreviewCellOnAllFourEdges() {
        for (preset in MultitaskPreset.entries) {
            val sample = multitaskDiagramSample(preset)
            assertTrue(sample.slots.keys.containsAll(sample.mainIds))
            assertEquals(if (preset.isTwin || preset.isStacked) 2 else 1, sample.mainIds.size)
            assertEquals(preset.isStacked, sample.split != null)
            assertTrue(sample.slots.size > sample.mainIds.size)
        }
        for (edge in MultitaskRailEdge.entries) {
            val grid = MultitaskGrid(5, 2, 2, 5, edge)
            val plan = multitaskDiagramSample(MultitaskPreset.AUTO, grid)
            assertEquals(edge, plan.railEdge)
            assertEquals(10, plan.mainIds.size)
            assertEquals(20, plan.slots.size)
            assertEquals(1, plan.pages)
        }
    }
}
