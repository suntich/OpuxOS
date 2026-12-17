package io.github.lengsukq.opaldesk.extensions.iccoa

import org.json.JSONObject

/** Track the active contacts on one UIBC connection. Only an explicit UP can finish a tap. */
internal class CarlinkTouchSequence {
    private var last: CarTouch? = null

    fun reset() { last = null }

    fun next(event: JSONObject, video: IccoaVideoConfig): CarTouch? {
        val prior = last
        last = null
        val action = event.optInt("action", -1)
        if (action !in 0..0xffff) return null
        val count = if (event.has("count")) event.optInt("count", -1) else 1
        if (count !in 0..2) return null
        if (action == 1 && count in 0..1 && prior != null && prior.x2 < 0) {
            // Some senders report remaining contacts, or clear the released contact slot.
            val missing = !event.has("x0") && !event.has("y0")
            val x = event.optDouble("x0", Double.NaN)
            val y = event.optDouble("y0", Double.NaN)
            if (count == 0 || missing || (x == 0.0 && y == 0.0) || (x == -1.0 && y == -1.0))
                return prior.copy(action = 1, index = 0)
        }
        val t = IccoaInputEvent.touch(event, video) ?: return null
        val two = t.x2 >= 0
        if (t.action != 5 && t.action != 6 && t.index != 0) return null
        last = when (t.action) {
            0 -> if (!two) t else return null
            1 -> if (prior != null && prior.x2 < 0 && !two) null else return null
            2 -> if (prior != null && (prior.x2 >= 0) == two) t else return null
            3 -> return null // Caller cancels using the actual set of active pointers.
            5 -> if (prior != null && prior.x2 < 0 && two) t else return null
            6 -> {
                if (prior == null || prior.x2 < 0 || !two) return null
                if (t.index == 0) CarTouch(2, t.x2, t.y2, -1, -1, 0)
                else CarTouch(2, t.x, t.y, -1, -1, 0)
            }
            else -> return null
        }
        return t
    }
}

internal fun CarTouch.pressureFor(pointer: Int): Float =
    if (action == 1 || action == 3 || (action == 6 && index == pointer)) 0f else 1f
