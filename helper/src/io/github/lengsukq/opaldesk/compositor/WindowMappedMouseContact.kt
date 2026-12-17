package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent
import io.github.lengsukq.opaldesk.input.InputBindingRule
import io.github.lengsukq.opaldesk.input.findMatchingMouseBinding

/** Owns one mapped contact in this window, not all input from the mouse. */
internal class WindowMappedMouseContact {
    private class Capture(val deviceId: Int, val downTime: Long, val rule: InputBindingRule) {
        var ended = false
        var dispatched = false
    }

    private var capture: Capture? = null

    fun consumeTouch(
        action: Int,
        deviceId: Int,
        downTime: Long,
        bindingAtDown: InputBindingRule? = null,
    ): Boolean {
        if (action == MotionEvent.ACTION_DOWN) {
            capture = bindingAtDown?.let { Capture(deviceId, downTime, it) }
            return bindingAtDown != null
        }
        val current = matching(deviceId, downTime) ?: return false
        if (current.ended) return false
        return when (action) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current.ended = true
                true
            }
            else -> false
        }
    }

    fun consumeButtonEdge(
        action: Int,
        deviceId: Int,
        downTime: Long,
        button: Int,
        dispatch: (InputBindingRule) -> Unit,
    ): Boolean {
        val current = matching(deviceId, downTime) ?: return false
        if (action == MotionEvent.ACTION_BUTTON_RELEASE) return true
        if (action != MotionEvent.ACTION_BUTTON_PRESS) return false
        // The rule may change between DOWN and the generic edge. Never start a
        // native contact midway, and never issue a second binding for this DOWN.
        if (!current.ended && !current.dispatched && button == current.rule.code) {
            current.dispatched = true
            dispatch(current.rule)
        }
        return true
    }

    private fun matching(deviceId: Int, downTime: Long): Capture? =
        capture?.takeIf { it.deviceId == deviceId && it.downTime == downTime }
}

internal fun findWindowMouseContactBinding(
    rules: List<InputBindingRule>,
    buttons: Int,
    metaState: Int,
): InputBindingRule? {
    // A mapped side button must not steal a contact that begins with Left held.
    if (buttons and MotionEvent.BUTTON_PRIMARY != 0) return null
    return findMatchingMouseBinding(rules, buttons, metaState)
}
