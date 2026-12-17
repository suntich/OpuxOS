package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect

/** Workbench-only animation/readback policy. Animation never owns the window transaction. */
internal object StageSwitchMotionPolicy {
    fun enabled(speed: Int, systemScale: Float): Boolean = speed > 0 && systemScale.isFinite() && systemScale > 0f

    // A slow optional GPU copy must not impose a visible pause before group switching.
    fun captureBudgetMs(enabled: Boolean, memoryPressure: Int): Long =
        if (enabled && memoryPressure < 2) 16L else 0L

    /** The cache contains the live texture only, never the title bar. */
    fun contentRect(frame: WindowRect, headerPx: Int): WindowRect =
        frame.copy(top = (frame.top + headerPx.coerceAtLeast(0)).coerceAtMost(frame.bottom))

    fun atTarget(window: CompositorWindow, target: WindowRect): Boolean =
        StageLaunchPolicy.fitted(window, target) && !window.isMinimized && !window.isHibernated

}
