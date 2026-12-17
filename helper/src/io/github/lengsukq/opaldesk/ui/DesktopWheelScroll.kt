package io.github.lengsukq.opaldesk.ui

import android.view.ViewConfiguration
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs

internal object DesktopWheelScrollPolicy {
    fun pixels(x: Float, y: Float, horizontal: Boolean, factor: Float,
        mapWheelToRow: Boolean = false, rtl: Boolean = false): Float {
        if (!x.isFinite() || !y.isFinite() || !factor.isFinite() || factor <= 0f) return 0f
        // Opt in only on a standalone row: ordinary nested scrollers still yield the cross axis.
        val axis = when {
            horizontal && mapWheelToRow && abs(y) > abs(x) -> y
            horizontal && abs(x) >= abs(y) -> if (rtl) -x else x
            !horizontal && abs(y) >= abs(x) -> y
            else -> return 0f
        }
        return (axis * factor).takeIf { it.isFinite() } ?: 0f
    }
}

/**
 * Explicit desktop mouse-wheel path for shell-owned panels. The Android pointer adapter
 * reports wheel units, not layout pixels. Keep touch drags and Foundation semantics intact.
 * Only the scroll container that actually moves claims the event.
 */
@Composable
internal fun Modifier.desktopMouseWheel(
    state: ScrollableState,
    horizontal: Boolean = false,
    enabled: Boolean = true,
    pass: PointerEventPass = PointerEventPass.Main,
    mapWheelToRow: Boolean = false,
): Modifier {
    if (!enabled) return this
    val context = LocalContext.current
    val factor = remember(context, horizontal) {
        val configuration = ViewConfiguration.get(context)
        if (horizontal) configuration.scaledHorizontalScrollFactor else configuration.scaledVerticalScrollFactor
    }
    val rtl = mapWheelToRow && LocalLayoutDirection.current == LayoutDirection.Rtl
    return pointerInput(state, horizontal, factor, pass, mapWheelToRow, rtl) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass)
                if (event.type != PointerEventType.Scroll || state.isScrollInProgress) continue
                val change = event.changes.firstOrNull {
                    it.type == PointerType.Mouse && !it.isConsumed && !it.pressed && !it.previousPressed
                } ?: continue
                val delta = DesktopWheelScrollPolicy.pixels(change.scrollDelta.x, change.scrollDelta.y, horizontal, factor, mapWheelToRow, rtl)
                if (delta == 0f || (delta > 0f && !state.canScrollForward) ||
                    (delta < 0f && !state.canScrollBackward)) continue
                if (state.dispatchRawDelta(delta) != 0f) change.consume()
            }
        }
    }
}

// The wheel node is inside Foundation's viewport so the nearest scroll container
// gets the Main pass first and Foundation cannot process the same wheel event twice.
@Composable
internal fun Modifier.desktopVerticalScroll(state: ScrollState, enabled: Boolean = true): Modifier =
    verticalScroll(state, enabled = enabled).desktopMouseWheel(state, enabled = enabled)

@Composable
internal fun Modifier.desktopHorizontalScroll(
    state: ScrollState, enabled: Boolean = true, mapWheelToRow: Boolean = false,
): Modifier = horizontalScroll(state, enabled = enabled)
    .desktopMouseWheel(state, horizontal = true, enabled = enabled, mapWheelToRow = mapWheelToRow)

