package io.github.lengsukq.opaldesk.compositor

import android.view.KeyEvent
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.StageRailPosition
import io.github.lengsukq.opaldesk.ui.ShortcutPressDecision
import io.github.lengsukq.opaldesk.ui.ShortcutPressPolicy
import kotlin.math.abs

/** Reject the transparent corners of a turned image, but keep the whole tile tappable.
 * Invert the actual Compose transform at DOWN only. Clipping still belongs to the scroll viewport. */
internal fun LayoutCoordinates.stagePreviewAt(point: Offset): Rect? {
    if (!isAttached) return null
    val local = localPositionOf(findRootCoordinates(), point)
    if (!(local.x >= 0f && local.x < size.width && local.y >= 0f && local.y < size.height)) return null
    return boundsInRoot()
}

/** Only the visible preview at DOWN owns a drag. Never promote a swipe crossing into it later. */
internal class StageTilePress(
    private val down: Offset, preview: Rect?, touchSlop: Float, private val mouse: Boolean, mouseSlop: Float,
    private val edge: StageRailPosition? = null,
) {
    val ownsPreview = preview?.contains(down) == true
    private val slop = if (mouse) minOf(touchSlop, mouseSlop) else touchSlop

    fun classify(point: Offset, pressed: Boolean, consumed: Boolean, multiple: Boolean,
        held: Boolean = false): ShortcutPressDecision {
        val delta = point - down
        val distance = delta.getDistance()
        // Long press unlocks along-rail reordering, but cannot turn the caption into a drag handle.
        val reorder = held && ownsPreview
        if (edge != null && !mouse && pressed && distance >= slop && distance > 0 && !reorder && !canClaimTouch(delta, edge)) {
            // Yield to rail scrolling before Foundation's Main pass; never promote this gesture later.
            return ShortcutPressDecision.CANCEL
        }
        val result = ShortcutPressPolicy.classify(pressed, consumed, distance, slop, ownsPreview, multiple)
        // Foundation claims an axis-aligned swipe on the exact slop boundary. Do not lose
        // the preview's first drag event to its scroll parent when a MOVE lands on that pixel.
        return if (result == ShortcutPressDecision.WAIT && ownsPreview && distance >= slop && distance > 0f)
            ShortcutPressDecision.DRAG else result
    }
    private fun canClaimTouch(delta: Offset, edge: StageRailPosition): Boolean {
        val inward = when (edge) {
            StageRailPosition.TOP -> delta.y
            StageRailPosition.BOTTOM -> -delta.y
            StageRailPosition.LEFT -> delta.x
            StageRailPosition.RIGHT -> -delta.x
            StageRailPosition.AUTO -> return false
        }
        val along = if (edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM) delta.x else delta.y
        return ownsPreview && inward > abs(along)
    }
}

internal sealed interface StageRailDrop {
    data object Merge : StageRailDrop
    data class Reorder(val targetId: Int) : StageRailDrop
}

/** Positions and hit areas are all in root pixels, even on a padded external display. */
internal fun stageRailDrop(
    sourceId: Int, point: Offset, canvas: Rect, rail: StageRailPlan, bounds: Rect, margin: Float,
    targets: Map<Int, Rect>, groups: StageTaskGroups,
): StageRailDrop? {
    fun eligible(id: Int) = id != groups.activeId && groups.groups.any { it.id == id && it.hasMembers }
    if (!canvas.contains(point) || bounds.isEmpty || !eligible(sourceId)) return null
    val inward = when {
        rail.bottom -> point.y < bounds.top - margin
        rail.horizontal -> point.y > bounds.bottom + margin
        rail.right -> point.x < bounds.left - margin
        else -> point.x > bounds.right + margin
    }
    if (inward) return StageRailDrop.Merge
    if (!bounds.contains(point)) return null
    val target = targets.entries.firstOrNull { (id, area) ->
        id != sourceId && id != StageTaskGroups.NEW_GROUP_TARGET && area.contains(point) && eligible(id)
    } ?: return null
    return StageRailDrop.Reorder(target.key)
}

/**
 * One recognizer per tile. Before a preview drag is claimed, the scrollable parent gets
 * every MOVE; in particular even a cross-axis flick on the caption cannot reorder an app.
 */
@Composable
internal fun Modifier.stageTileGesture(
    id: Int, enabled: Boolean, editable: Boolean, edge: StageRailPosition, activeId: Int, slotRevision: Long?,
    canvas: Rect, scroll: ScrollState,
    origin: () -> Offset, previewAt: (Offset) -> Rect?, onTap: () -> Unit, onMenu: (Offset) -> Unit,
    onDrag: (Offset?) -> Unit, onDrop: (Offset) -> Unit, onMove: (Int) -> Unit,
    onBrowse: (Boolean) -> Unit,
): Modifier {
    if (!enabled) return this
    val canEdit by rememberUpdatedState(editable)
    val tap by rememberUpdatedState(onTap)
    val menu by rememberUpdatedState(onMenu)
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val move by rememberUpdatedState(onMove)
    val browse by rememberUpdatedState(onBrowse)
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        val editor = key.keyCode == KeyEvent.KEYCODE_MENU || key.keyCode == KeyEvent.KEYCODE_F10 && key.isShiftPressed
        val activate = key.keyCode == KeyEvent.KEYCODE_ENTER || key.keyCode == KeyEvent.KEYCODE_SPACE ||
            key.keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        val horizontal = edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM
        val direction = if (!key.isAltPressed) 0 else when (key.keyCode) {
            if (horizontal) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_UP -> -1
            if (horizontal) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN -> 1
            else -> 0
        }
        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
            if (editor && canEdit) menu(origin()) else if (activate) tap() else if (direction != 0 && canEdit) move(direction)
        }
        activate || canEdit && (editor || direction != 0)
    }.pointerInput(id, edge, activeId, slotRevision, canvas, scroll) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (scroll.isScrollInProgress || currentEvent.changes.size != 1) return@awaitEachGesture
            val buttons = currentEvent.buttons
            val start = origin() + down.position
            if (buttons.isSecondaryPressed && !canEdit) return@awaitEachGesture
            if (buttons.isSecondaryPressed) {
                down.consume()
                menu(start)
                return@awaitEachGesture
            }
            if (buttons.isTertiaryPressed || buttons.isBackPressed || buttons.isForwardPressed) return@awaitEachGesture
            val press = StageTilePress(start, if (canEdit) previewAt(start) else null, viewConfiguration.touchSlop, down.type == PointerType.Mouse, 4.dp.toPx(), edge)
            val initialScroll = scroll.value
            var moving = false
            var browsing = false
            val touch = down.type != PointerType.Mouse
            val horizontal = edge == StageRailPosition.TOP || edge == StageRailPosition.BOTTOM
            fun along(delta: Offset) = if (horizontal) delta.x else delta.y
            fun across(delta: Offset) = if (horizontal) delta.y else delta.x
            val longPressMs = viewConfiguration.longPressTimeoutMillis
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed || event.type == PointerEventType.Scroll ||
                        !browsing && (scroll.isScrollInProgress || scroll.value != initialScroll)) break
                    val point = origin() + change.position
                    if (browsing) {
                        change.consume()
                        if (!change.pressed) break
                        scroll.dispatchRawDelta(-along(change.position - change.previousPosition))
                        continue
                    }
                    if (moving) {
                        if (!canEdit) break
                        change.consume()
                        if (change.pressed) drag(point)
                        else {
                            if (event.type == PointerEventType.Release) drop(point)
                            break
                        }
                        continue
                    }

                    val held = canEdit && touch && change.uptimeMillis - down.uptimeMillis >= longPressMs

                    // Turn a preview-origin along-axis touch into scroll, never a group edit.
                    // Caption/background scrolling and hardware wheel events retain native handling.
                    val delta = point - start
                    if (!held && touch && press.ownsPreview && change.pressed && scroll.maxValue > 0 &&
                        abs(along(delta)) >= viewConfiguration.touchSlop && abs(along(delta)) >= abs(across(delta))) {
                        browsing = true
                        browse(true)
                        change.consume()
                        val consumedSlop = viewConfiguration.touchSlop * kotlin.math.sign(along(delta))
                        scroll.dispatchRawDelta(consumedSlop - along(delta))
                        continue
                    }
                    when (press.classify(point, change.pressed, false, false, held)) {
                        ShortcutPressDecision.DRAG -> {
                            if (!canEdit) break
                            change.consume()
                            moving = true
                            drag(point)
                        }
                        ShortcutPressDecision.TAP -> {
                            change.consume()
                            if (event.type == PointerEventType.Release) {
                                if (held) menu(point) else tap()
                            }
                            break
                        }
                        ShortcutPressDecision.CANCEL -> break
                        ShortcutPressDecision.WAIT -> {
                            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                        }
                    }
                }
            } finally {
                if (browsing) browse(false)
                if (moving) drag(null)
            }
        }
    }
}
