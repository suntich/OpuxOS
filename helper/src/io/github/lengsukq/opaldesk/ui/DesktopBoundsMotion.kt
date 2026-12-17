package io.github.lengsukq.opaldesk.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance

internal enum class DesktopExtent {
    WINDOW, MAXIMIZED, FULLSCREEN;

    fun transitionTo(next: DesktopExtent): DesktopMotionStyle = when {
        this == next -> DesktopMotionStyle.SNAP
        this == FULLSCREEN || next == FULLSCREEN -> DesktopMotionStyle.FULLSCREEN
        else -> DesktopMotionStyle.MAXIMIZE
    }
}

/**
 * One clock for all four edges. A reversal resumes from the displayed rectangle, not
 * the last committed layout. Pointer movement does not enqueue a coroutine per MOVE.
 */
internal class DesktopBoundsMotion(initial: Rect, private var extent: DesktopExtent) {
    private val animated = Animatable(initial, Rect.VectorConverter)
    private var lastDirect by mutableStateOf<Rect?>(null)
    val visual: Rect get() = lastDirect ?: animated.value

    fun follow(bounds: Rect, next: DesktopExtent) {
        lastDirect = bounds
        extent = next
    }

    suspend fun moveTo(bounds: Rect, next: DesktopExtent, appearance: DesktopChromeAppearance) {
        val style = extent.transitionTo(next)
        extent = next
        lastDirect?.let {
            animated.snapTo(it)
            lastDirect = null
        }
        if (animated.value == bounds) return
        if (appearance.speed == 0) animated.snapTo(bounds)
        else animated.animateTo(bounds, style.spec(appearance))
    }
}

/** Read visual only during drawing; the caller measures its real content once at the target. */
@Composable
internal fun rememberDesktopBoundsMotion(
    bounds: Rect, extent: DesktopExtent, immediate: Boolean, appearance: DesktopChromeAppearance,
): DesktopBoundsMotion {
    val motion = remember { DesktopBoundsMotion(bounds, extent) }
    if (immediate || appearance.speed == 0) {
        SideEffect { motion.follow(bounds, extent) }
    } else {
        LaunchedEffect(bounds, extent) { motion.moveTo(bounds, extent, appearance) }
    }
    return motion
}
