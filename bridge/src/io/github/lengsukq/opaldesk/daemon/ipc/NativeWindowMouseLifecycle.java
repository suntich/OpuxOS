package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.input.PrimaryMouseTraceGate;

/** Reports native-transport results after the existing caller and parcel checks. */
final class NativeWindowMouseLifecycle {
    private static final long REJECT_INTERVAL_MS = 5_000L;
    private final PrimaryMouseTraceGate gate = new PrimaryMouseTraceGate();
    private long lastEnvelopeRejection = -1L;

    void resolved(MotionEvent event, int windowId, int displayId, String result) {
        if (event == null || !PrimaryMouseTraceGate.isEdge(event.getActionMasked()) || !isMouseSource(event)) return;
        int action = event.getActionMasked();
        int changed = action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE
                ? event.getActionButton() : 0;
        if (!gate.shouldLog(PrimaryMouseTraceGate.Phase.BINDER, true, action, event.getDownTime(),
                event.getDeviceId(), event.getButtonState(), changed, SystemClock.uptimeMillis())) return;
        System.out.println("OPALDESK_MOUSE_LIFECYCLE phase=daemon result=" + result + " wid=" + windowId
                + " displayId=" + displayId + " downTime=" + event.getDownTime() + " action=" + action
                + " buttons=" + event.getButtonState() + " changedButton=" + changed + " source=" + event.getSource());
    }

    synchronized void rejectedEnvelope(int windowId, int displayId) {
        long now = SystemClock.uptimeMillis();
        if (lastEnvelopeRejection >= 0 && now - lastEnvelopeRejection < REJECT_INTERVAL_MS) return;
        lastEnvelopeRejection = now;
        // Do not deserialize the rejected parcel just to obtain event metadata.
        System.out.println("OPALDESK_MOUSE_LIFECYCLE phase=daemon result=native-envelope-rejected wid="
                + windowId + " displayId=" + displayId);
    }

    private static boolean isMouseSource(MotionEvent event) {
        return event.isFromSource(InputDevice.SOURCE_MOUSE) || event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)
                || (event.getPointerCount() > 0 && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE);
    }
}
