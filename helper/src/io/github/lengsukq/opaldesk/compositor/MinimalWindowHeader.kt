package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.packStringResource

internal const val WINDOW_SETTINGS_HOLD_MS = 1_200L
internal const val HOLD_FEEDBACK_MS = 200L
internal const val WINDOW_DOUBLE_TAP_MS = 280L
private const val GRIP_WIDTH_DP = 48f
private const val GRIP_TOUCH_WIDTH_DP = 112f

// Minimum touch target expansion must not take the first rows of the live app.
internal fun minimalGripContains(point: Offset, size: IntSize): Boolean =
    point.x >= 0f && point.x < size.width && point.y >= 0f && point.y < size.height

/** Offscreen floaters can still be picked up where their frame remains visible. */
internal fun minimalGripOffset(frame: WindowRect, left: Int, right: Int, touchWidth: Int): Int {
    val visibleLeft = maxOf(frame.left, left)
    val visibleRight = minOf(frame.right, right)
    val center = if (visibleLeft < visibleRight) visibleLeft + (visibleRight - visibleLeft) / 2 - frame.left else frame.width / 2
    return (center - touchWidth / 2).coerceIn(0, (frame.width - touchWidth).coerceAtLeast(0))
}

internal class MinimalHeaderTapHistory {
    private var previous: Pair<Long, Offset>? = null
    fun add(time: Long, position: Offset, spatialSlop: Float): Boolean {
        val double = previous?.let {
            time - it.first in 1..WINDOW_DOUBLE_TAP_MS && (position - it.second).getDistance() <= spatialSlop
        } == true
        previous = if (double) null else time to position
        return double
    }
    fun clear() { previous = null }
}

internal sealed interface MinimalHeaderPress {
    data class Drag(val firstMove: PointerEvent) : MinimalHeaderPress
    data class Tap(val time: Long, val point: Offset) : MinimalHeaderPress
    data object Cancelled : MinimalHeaderPress
}

/**
 * The owning contact supplies the hold clock. No independent tap/drag recognizer can
 * win after the button has opened its menu.
 */
internal suspend fun AwaitPointerEventScope.awaitMinimalHeaderPress(
    down: PointerInputChange, start: Offset, slop: Float, secondary: Boolean,
    position: (Offset) -> Offset, held: () -> Boolean, completed: () -> Boolean, onMenu: (Offset) -> Unit,
): MinimalHeaderPress {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.singleOrNull()?.takeIf { it.id == down.id && !it.isConsumed }
            ?: return MinimalHeaderPress.Cancelled
        if (completed()) {
            change.consume()
            return MinimalHeaderPress.Cancelled
        }
        val point = position(change.position)
        if (!point.x.isFinite() || !point.y.isFinite() || event.type == PointerEventType.Scroll)
            return MinimalHeaderPress.Cancelled
        val moved = (point - start).getDistance() >= slop
        if (change.pressed && moved && !secondary) return MinimalHeaderPress.Drag(event)
        change.consume()
        if (!change.pressed) {
            if (event.type != PointerEventType.Release || moved) return MinimalHeaderPress.Cancelled
            if (secondary) {
                onMenu(point)
                return MinimalHeaderPress.Cancelled
            }
            // A long-but-incomplete hold is neither half a double-click nor a setting change.
            return if (held()) MinimalHeaderPress.Cancelled else MinimalHeaderPress.Tap(change.uptimeMillis, point)
        }
        if (secondary && (moved || !event.buttons.isSecondaryPressed)) return MinimalHeaderPress.Cancelled
    }
}

@Composable
internal fun MinimalWindowHeader(
    frame: WindowRect, height: Dp, visibleLeft: Int, visibleRight: Int, focused: Boolean, holdFeedback: Boolean,
    title: String, fillLabel: String, onSettings: () -> Unit, onFill: () -> Unit, dragModifier: Modifier,
) {
    val density = LocalDensity.current
    val width = with(density) { minOf(GRIP_TOUCH_WIDTH_DP.dp, frame.width.toDp()) }
    val offset = minimalGripOffset(frame, visibleLeft, visibleRight, with(density) { width.roundToPx() })
    val settingsLabel = packStringResource(R.string.window_minimal_settings)
    val gestures = packStringResource(R.string.window_minimal_gestures_v2)
    val description = packStringResource(R.string.window_minimal_grip_a11y, title, gestures)
    val appearance = LocalDesktopChromeAppearance.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(holdFeedback, appearance.speed) {
        progress.snapTo(0f)
        if (holdFeedback && appearance.speed > 0) progress.animateTo(
            1f, tween((WINDOW_SETTINGS_HOLD_MS - HOLD_FEEDBACK_MS).toInt(), easing = LinearEasing),
        )
    }
    val tint = OpalPalette.TextPrimary.copy(alpha = if (hovered || holdFeedback) .80f else if (focused) .62f else .36f)
    val accent = OpalPalette.AccentBlue
    val rim = OpalPalette.DividerColor
    Box(Modifier.fillMaxWidth().height(height).drawBehind {
        val y = size.height - .5f
        drawLine(rim, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
    }) {
        Box(
            Modifier.offset { IntOffset(offset, 0) }.width(width).height(height)
                .then(dragModifier).hoverable(hover).pointerHoverIcon(PointerIcon.Hand)
                .onPreviewKeyEvent {
                    val key = it.nativeKeyEvent
                    if (key.keyCode != KeyEvent.KEYCODE_ENTER && key.keyCode != KeyEvent.KEYCODE_DPAD_CENTER) false
                    else {
                        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) onSettings()
                        true
                    }
                }
                .focusable(interactionSource = hover)
                .semantics {
                    role = Role.Button
                    contentDescription = description
                    onClick(label = settingsLabel) { onSettings(); true }
                    customActions = listOf(CustomAccessibilityAction(fillLabel) { onFill(); true })
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.width(GRIP_WIDTH_DP.dp).height(8.dp)) {
                val thickness = 4.dp.toPx()
                val top = (size.height - thickness) / 2
                val radius = CornerRadius(thickness / 2)
                drawRoundRect(tint, Offset(0f, top), Size(size.width, thickness), radius)
                if (holdFeedback) {
                    val p = if (appearance.speed <= 0) 1f else progress.value
                    drawRoundRect(accent, Offset(0f, top), Size(size.width * p, thickness), radius)
                }
            }
        }
    }
}
