package io.github.lengsukq.opaldesk.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance

// Fast pickup for direct interactions; paired movements decelerate without bouncing past a tile.
private val respond = CubicBezierEasing(.20f, .64f, .22f, 1f)
private val travel = CubicBezierEasing(.28f, .08f, .16f, 1f)
private val depart = CubicBezierEasing(.34f, .04f, .65f, .84f)

/** Shared by Desktop, Stage and Multitask. Styles own timing, not layout or Surface lifetime. */
internal enum class DesktopMotionStyle(private val baseMs: Int, private val curve: Easing) {
    WINDOW_OPEN(240, respond),
    WINDOW_CLOSE(160, depart),
    WINDOW_MINIMIZE(260, travel),
    WINDOW_RESTORE(260, respond),
    MAXIMIZE(285, travel),
    FULLSCREEN(320, travel),
    SNAP(215, respond),
    SNAP_HINT(145, respond),
    STAGE_SWITCH(280, travel),
    RAIL_REVEAL(230, respond),
    HANDOFF(100, depart),
    PANEL_ENTER(200, respond),
    PANEL_EXIT(140, depart),
    DOCK_ENTER(210, respond),
    DOCK_EXIT(190, depart),
    DOCK_LIFT(100, respond),
    DOCK_SETTLE(180, travel),
    DOCK_DIM(420, travel),
    PRESS(85, respond),
    RELEASE(150, respond),
    FOCUS(120, respond);

    // Compose scales time once. Only the disconnect-safe close watchdog needs wall time.
    fun duration(appearance: DesktopChromeAppearance, systemScale: Float = 1f): Int = when {
        systemScale == 0f -> 0
        this == WINDOW_CLOSE -> appearance.closeDuration(baseMs, systemScale)
        else -> appearance.duration(baseMs)
    }

    fun <T> spec(appearance: DesktopChromeAppearance, systemScale: Float = 1f): FiniteAnimationSpec<T> {
        val ms = duration(appearance, systemScale)
        return if (ms == 0) snap() else tween(ms, easing = curve)
    }
}

/** Avoid even a transparent first frame or a thumbnail readback when Android animations are off. */
internal fun DesktopChromeAppearance.forSystemMotion(systemScale: Float): DesktopChromeAppearance =
    if (systemScale == 0f && speed != 0) copy(speed = 0) else this
