package io.github.lengsukq.opaldesk.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.AirMouseDispatchScope
import io.github.lengsukq.opaldesk.input.PrimaryMouseTraceGate.Phase

/** Logs sampled edges before/after the view boundary, even if Android never sends a terminal edge. */
internal object WindowMouseLifecycleDiagnostics {
    private val gate = PrimaryMouseTraceGate()

    fun host(event: MotionEvent?, external: Boolean = false) =
        record(Phase.HOST, event, -1, -1, if (external) "external-entry" else "local-entry", canStart = true)

    fun window(event: MotionEvent?, windowId: Int, displayId: Int, detail: String) =
        record(Phase.WINDOW, event, windowId, displayId, detail, canStart = true)

    fun route(event: MotionEvent, windowId: Int, displayId: Int, detail: String) =
        record(Phase.ROUTE, event, windowId, displayId, detail, canStart = false)

    fun binder(event: MotionEvent, windowId: Int, displayId: Int, detail: String) =
        record(Phase.BINDER, event, windowId, displayId, detail, canStart = false)

    private fun record(
        phase: Phase, event: MotionEvent?, windowId: Int, displayId: Int, detail: String, canStart: Boolean,
    ) {
        val action = event?.actionMasked ?: return
        if (!PrimaryMouseTraceGate.isEdge(action) || event.deviceId <= 0 || AirMouseDispatchScope.active ||
            !isMouseSource(event) || event.device?.isVirtual == true) return
        val changed = if (action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE) {
            event.actionButton
        } else 0
        if (!gate.shouldLog(phase, canStart, action, event.downTime, event.deviceId, event.buttonState,
                changed, SystemClock.uptimeMillis())) return
        OpalLogStore.i("MouseLifecycle",
            "phase=$phase result=$detail wid=$windowId displayId=$displayId downTime=${event.downTime}" +
                " action=$action buttons=${event.buttonState} changedButton=$changed source=${event.source}")
    }

    private fun isMouseSource(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_MOUSE) || event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
            (event.pointerCount > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE)
}
