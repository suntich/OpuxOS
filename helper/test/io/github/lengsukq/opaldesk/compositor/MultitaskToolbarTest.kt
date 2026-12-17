package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultitaskToolbarTest {
    @Test fun phoneSplitScrollsEachOverflowingRowInsteadOfHidingWindowActions() {
        val narrow = MultitaskToolbar.resolve(202f, 84f, hasWindow = true, paged = true)
        assertTrue(narrow.twoRows)
        assertFalse(narrow.presetOnTop)
        assertTrue(narrow.scrollControls)
        assertTrue(narrow.scrollAll)
        val boundary = MultitaskToolbar.resolve(248f, 84f, hasWindow = true, paged = true)
        assertFalse(boundary.scrollControls)
        assertFalse(boundary.scrollAll)
        assertFalse(MultitaskToolbar.resolve(202f, 84f, hasWindow = false, paged = false).scrollControls)
    }

    @Test fun shortLandscapeReservesAFullAppEvenWhenPageIndicatorAppears() {
        val short = MultitaskToolbar.resolve(280f, 52f, hasWindow = true, paged = false)
        assertFalse(short.twoRows)
        assertFalse(short.scrollAll)
        assertFalse(short.extraControls)
        assertTrue(MultitaskToolbar.resolve(280f, 52f, hasWindow = true, paged = true).scrollAll)
        val roomy = MultitaskToolbar.resolve(900f, 52f, hasWindow = true, paged = true)
        assertTrue(roomy.extraControls)
        assertFalse(roomy.scrollAll)
        assertFalse(roomy.presetOnTop)
    }

    @Test fun phoneTabletAndDesktopSizesKeepFixedControlsAndScrollOnlyApps() {
        for (width in listOf(300f, 360f, 411f, 600f, 1280f, 3840f)) {
            val layout = MultitaskToolbar.resolve(width, 88f, hasWindow = true, paged = true)
            assertTrue(layout.presetOnTop)
            assertFalse(layout.scrollControls)
            assertFalse(layout.scrollAll)
        }
        assertTrue(MultitaskToolbar.TILE_DP >= 44)
        assertEquals(2 * MultitaskToolbar.GLYPH_DP, MultitaskToolbar.CONTROL_DP)
        assertTrue(MultitaskToolbar.ICON_DP < MultitaskToolbar.TILE_DP)
    }
}
