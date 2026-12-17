package io.github.lengsukq.opaldesk.window

import android.view.MotionEvent

/** Preserve the input recipient from DOWN to UP/CANCEL, including a second finger. */
internal class CastContentPointer {
    var forwarding = false
        private set

    fun forwards(action: Int, acceptDown: Boolean): Boolean = when (action) {
        MotionEvent.ACTION_DOWN -> acceptDown.also { forwarding = it }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> forwarding.also { forwarding = false }
        else -> forwarding
    }

    fun reset() { forwarding = false }
}
