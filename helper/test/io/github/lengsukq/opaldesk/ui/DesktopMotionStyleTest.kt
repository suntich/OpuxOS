package io.github.lengsukq.opaldesk.ui

import androidx.compose.animation.core.SnapSpec
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopMotionStyleTest {
    private val chrome = DesktopChromeAppearance()

    @Test fun everyPresetHonorsDisabledMotionAndDesktopSpeed() {
        for (style in DesktopMotionStyle.entries) {
            assertTrue(style.name, style.spec<Float>(chrome.copy(speed = 0)) is SnapSpec<*>)
            assertTrue(style.name, style.spec<Float>(chrome, 0f) is SnapSpec<*>)
            assertTrue(style.name, style.duration(chrome.copy(speed = 50)) > style.duration(chrome))
            assertTrue(style.name, style.duration(chrome.copy(speed = 200)) < style.duration(chrome))
        }
    }

    @Test fun androidMotionPreferenceIsTransientAndDoesNotResetAppearance() {
        val configured = DesktopChromeAppearance(speed = 75, shrink = 6, glass = 125)
        assertEquals(configured.copy(speed = 0), configured.forSystemMotion(0f))
        assertSame(configured, configured.forSystemMotion(.5f))
        assertEquals(75, configured.speed)
    }

    @Test fun closeCompletesBeforeSurfaceWatchdogAtSlowSystemSpeeds() {
        for (scale in listOf(.5f, 1f, 2f, 5f, 10f)) {
            val slow = chrome.copy(speed = 25)
            assertTrue(DesktopMotionStyle.WINDOW_CLOSE.duration(slow, scale) * scale <= 300f)
            assertEquals(DesktopMotionStyle.WINDOW_OPEN.duration(slow), DesktopMotionStyle.WINDOW_OPEN.duration(slow, scale))
        }
    }

    @Test fun zoomAndRestoreShowTheSamePanelSizeAtAnyInterruptionPoint() {
        for (ratio in listOf(.42f, .88f, 1f)) {
            for (progress in listOf(0f, .35f, .72f, 1f)) {
                val expanded = panelZoomScale(true, progress, ratio)
                val restored = panelZoomScale(false, progress, ratio) * ratio
                assertEquals(expanded, restored, .00001f)
            }
            assertEquals(1f, panelZoomScale(true, 1f, ratio), 0f)
            assertEquals(1f, panelZoomScale(false, 0f, ratio), 0f)
        }
        assertEquals(1f, panelZoomScale(false, .7f, Float.NaN), 0f)
    }
}
