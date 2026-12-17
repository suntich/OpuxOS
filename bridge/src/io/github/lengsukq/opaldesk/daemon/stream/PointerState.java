package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;
import java.util.function.BooleanSupplier;

// Isolate bookkeeping from platform event construction so these transitions run on a plain JVM.
final class PointerState {
    static boolean matchesMouseTarget(ActiveRemoteSession s,
            io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot geometry) {
        return geometry != null && s.mouseTargetDisplayId == geometry.displayId
                && java.util.Objects.equals(s.mouseTargetUniqueId, geometry.uniqueId)
                && s.mouseTargetWidth == geometry.targetWidth && s.mouseTargetHeight == geometry.targetHeight;
    }
    static int routedMouseButtons(int action, int buttons, boolean uhid) {
        return uhid && action == MotionEvent.ACTION_MOVE && (buttons & MotionEvent.BUTTON_PRIMARY) != 0
                ? MotionEvent.BUTTON_PRIMARY : buttons;
    }

    // All topology checks run under the existing session lock. Compare IDs rather
    // than array order: clients can send the same fingers in a different order.
    static boolean matchesTouchContacts(ActiveRemoteSession s, OpalCastProtocol.TouchEventMsg msg) {
        int n = msg.pointers.length, active = s.activeTouchPointers.size();
        if (n < 1 || n > 10 || s.touchCancelPending) return false;
        int added = -1;
        switch (msg.action) {
            case OpalCastProtocol.TOUCH_DOWN: return n == 1 && active == 0;
            case OpalCastProtocol.TOUCH_UP: if (n != 1 || active != 1) return false; break;
            case OpalCastProtocol.TOUCH_MOVE: if (active != n) return false; break;
            case OpalCastProtocol.TOUCH_POINTER_DOWN:
                if (active == 0 || n != active + 1 || msg.actionIndex < 0 || msg.actionIndex >= n) return false;
                added = msg.actionIndex; break;
            case OpalCastProtocol.TOUCH_POINTER_UP:
                if (n < 2 || n != active || msg.actionIndex < 0 || msg.actionIndex >= n) return false;
                break;
            default: return false;
        }
        long seen = 0;
        for (int i = 0; i < n; i++) {
            int id = msg.pointers[i].pointerId;
            if ((i != added) != s.activeTouchPointers.containsKey(id)) return false;
            long bit = 1L << id;
            if ((seen & bit) != 0) {
                // Non-dense wire IDs may hash to the same bit; compare them exactly.
                for (int j = 0; j < i; j++) if (msg.pointers[j].pointerId == id) return false;
            }
            seen |= bit;
        }
        return true;
    }

    static boolean recoveryBoundary(int action) {
        return action == OpalCastProtocol.TOUCH_DOWN || action == OpalCastProtocol.TOUCH_UP
                || action == OpalCastProtocol.TOUCH_CANCEL;
    }

    static boolean resumeAfterCancellation(ActiveRemoteSession s, int action,
            io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot geometry, BooleanSupplier send) {
        if (!recoveryBoundary(action) || geometry.displayId != s.touchTargetDisplayId
                || !java.util.Objects.equals(geometry.uniqueId, s.touchTargetUniqueId)) return false;
        return cancelOwnedTouch(s, send, false) && action == OpalCastProtocol.TOUCH_DOWN;
    }

    static void recordPoint(ActiveRemoteSession s, OpalCastProtocol.TouchEventMsg msg,
            int i, float x, float y) {
        if (msg.action != OpalCastProtocol.TOUCH_POINTER_UP || i != msg.actionIndex) {
            s.activeTouchPointers.put(msg.pointers[i].pointerId, new float[]{x, y});
        }
    }

    static boolean cancelOwnedTouch(ActiveRemoteSession s, BooleanSupplier send, boolean teardown) {
        boolean accepted = s.activeTouchPointers.isEmpty();
        try {
            if (!accepted) accepted = send.getAsBoolean();
            return accepted;
        } catch (RuntimeException unavailable) {
            return false;
        } finally {
            if (accepted || teardown) {
                s.activeTouchPointers.clear();
                s.touchDownTimeMs = 0L;
                s.touchTargetDisplayId = -1;
                s.touchCancelPending = false;
            } else {
                s.touchCancelPending = true;
            }
        }
    }

    // Called under the existing per-session lock, only after the selected backend returns.
    // Preserve the complete last accepted snapshot on rejection, including coordinates
    // for any contact the peer already removed from its next packet.
    static boolean updateTouchOwnership(ActiveRemoteSession s, int action,
            io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot geometry, long now, boolean accepted) {
        if (!accepted) {
            if (action != OpalCastProtocol.TOUCH_MOVE && !s.activeTouchPointers.isEmpty()) s.touchCancelPending = true;
            return false;
        }
        s.activeTouchPointers.clear();
        if (action == OpalCastProtocol.TOUCH_UP || action == OpalCastProtocol.TOUCH_CANCEL) {
            s.touchTargetDisplayId = -1;
            s.touchDownTimeMs = 0L;
            return false;
        }
        if (action == OpalCastProtocol.TOUCH_DOWN) s.touchDownTimeMs = now;
        s.touchTargetDisplayId = geometry.displayId;
        s.touchTargetUniqueId = geometry.uniqueId;
        s.touchTargetWidth = geometry.targetWidth;
        s.touchTargetHeight = geometry.targetHeight;
        return true;
    }
}
