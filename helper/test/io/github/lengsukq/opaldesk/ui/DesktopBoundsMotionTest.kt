package io.github.lengsukq.opaldesk.ui

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopBoundsMotionTest {
    private val normal = Rect(300f, 140f, 1000f, 820f)
    private val large = Rect(0f, 40f, 1920f, 1010f)
    private val chrome = DesktopChromeAppearance()

    @Test fun maximizeRestoreAndFullscreenUseConsistentTimingsInBothDirections() {
        with(DesktopExtent.WINDOW) {
            assertEquals(DesktopMotionStyle.MAXIMIZE, transitionTo(DesktopExtent.MAXIMIZED))
            assertEquals(DesktopMotionStyle.MAXIMIZE, DesktopExtent.MAXIMIZED.transitionTo(this))
            assertEquals(DesktopMotionStyle.SNAP, transitionTo(this))
        }
        assertEquals(DesktopMotionStyle.FULLSCREEN, DesktopExtent.MAXIMIZED.transitionTo(DesktopExtent.FULLSCREEN))
        assertEquals(DesktopMotionStyle.FULLSCREEN, DesktopExtent.FULLSCREEN.transitionTo(DesktopExtent.WINDOW))
    }

    @Test fun maximizeMovesEveryEdgeInPhaseAndRestoresFromTheExactInterruptedFrame() {
        val clock = BroadcastFrameClock()
        val bounds = DesktopBoundsMotion(normal, DesktopExtent.WINDOW)
        runBlocking(clock) {
            val zoom = launch(start = CoroutineStart.UNDISPATCHED) {
                bounds.moveTo(large, DesktopExtent.MAXIMIZED, chrome)
            }
            clock.sendFrame(1_000_000L); yield()
            clock.sendFrame(101_000_000L); yield()
            val mid = bounds.visual
            val fraction = (mid.left - normal.left) / (large.left - normal.left)
            assertTrue(fraction > 0f && fraction < 1f)
            assertEquals(fraction, (mid.top - normal.top) / (large.top - normal.top), .00001f)
            assertEquals(fraction, (mid.right - normal.right) / (large.right - normal.right), .00001f)
            assertEquals(fraction, (mid.bottom - normal.bottom) / (large.bottom - normal.bottom), .00001f)
            zoom.cancelAndJoin()
            val restore = launch(start = CoroutineStart.UNDISPATCHED) {
                bounds.moveTo(normal, DesktopExtent.WINDOW, chrome)
            }
            assertEquals(mid, bounds.visual)
            clock.sendFrame(110_000_000L); yield()
            assertEquals(mid, bounds.visual)
            clock.sendFrame(210_000_000L); yield()
            assertTrue(bounds.visual.width in normal.width..mid.width)
            clock.sendFrame(420_000_000L); yield()
            assertTrue(restore.isCompleted)
            assertEquals(normal, bounds.visual)
        }
    }

    @Test fun snapAfterManualResizeStartsAtLastPointerBoundsWithoutAStaleFrame() {
        val clock = BroadcastFrameClock()
        val bounds = DesktopBoundsMotion(normal, DesktopExtent.WINDOW)
        val released = Rect(70f, 90f, 700f, 590f)
        val tile = Rect(0f, 40f, 960f, 1010f)
        runBlocking(clock) {
            bounds.follow(large, DesktopExtent.MAXIMIZED)
            bounds.follow(released, DesktopExtent.WINDOW)
            assertEquals(released, bounds.visual)
            val snap = launch(start = CoroutineStart.UNDISPATCHED) {
                bounds.moveTo(tile, DesktopExtent.WINDOW, chrome)
            }
            clock.sendFrame(1_000_000L); yield()
            assertEquals(released, bounds.visual)
            clock.sendFrame(225_000_000L); yield()
            assertTrue(snap.isCompleted)
            assertEquals(tile, bounds.visual)
        }
    }

    @Test fun disabledMotionNeedsNoFrameClockAndDoesNotRestoreAnOldDrag() {
        val bounds = DesktopBoundsMotion(normal, DesktopExtent.WINDOW)
        bounds.follow(normal, DesktopExtent.WINDOW)
        runBlocking { bounds.moveTo(large, DesktopExtent.MAXIMIZED, chrome.copy(speed = 0)) }
        assertEquals(large, bounds.visual)
    }

    @Test fun systemDurationIsAppliedExactlyOnce() {
        val clock = BroadcastFrameClock()
        val doubled = object : MotionDurationScale { override val scaleFactor = 2f }
        val bounds = DesktopBoundsMotion(normal, DesktopExtent.WINDOW)
        runBlocking(clock + doubled) {
            val zoom = launch(start = CoroutineStart.UNDISPATCHED) {
                bounds.moveTo(large, DesktopExtent.MAXIMIZED, chrome.copy(speed = 200))
            }
            clock.sendFrame(1_000_000L); yield()
            clock.sendFrame(161_000_000L); yield()
            assertTrue(bounds.visual.width > normal.width && bounds.visual.width < large.width)
            clock.sendFrame(300_000_000L); yield()
            assertTrue(zoom.isCompleted)
            assertEquals(large, bounds.visual)
        }
    }
}
