package io.github.lengsukq.opaldesk.daemon.stream;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.input.MouseRoutingPolicy;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;

import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastInputAdapter.clearMouseState;

final class HostTrackpadInjection {
    private HostTrackpadInjection() {}

    static boolean injectHostTrackpadEvent(OpalCastInputAdapter self,
            int action, float x, float y, float hScroll, float vScroll, int buttonState, int expectedDisplayId, long airToken) {
        int sid = self.desktopSessionIdSupplier.getAsInt();
        ActiveRemoteSession s = (sid > 0) ? self.sessions.get(sid) : null;
        if (s == null) return false;
        synchronized (s.inputStateLock) {
            if (airToken != 0L || expectedDisplayId > 0) {
                var geometry = s.readInputGeometry();
                if (airToken <= 0L || expectedDisplayId <= 0 || s.closed || s.isMirror()
                        || s.displayId != expectedDisplayId || geometry == null
                        || !s.isInputGeometryCurrent(geometry)
                        || geometry.displayId != expectedDisplayId
                        || self.desktopSessionIdSupplier.getAsInt() != sid) return false;
            }
            return self.injectHostTrackpadLocked(s, action, x, y, hScroll, vScroll, buttonState, airToken);
        }
    }

    static boolean injectHostTrackpadLocked(OpalCastInputAdapter self, ActiveRemoteSession s,
            int action, float x, float y, float hScroll, float vScroll, int buttonState, long airToken) {
        var geometry = s.readInputGeometry();
        if (geometry == null || !Float.isFinite(x) || !Float.isFinite(y)) return false;
        int masked = action & MotionEvent.ACTION_MASK;
        final int owner = airToken != 0L ? 3 : 2;
        boolean requestedSwipe = buttonState == InputContract.TRACKPAD_TOUCH_SWIPE;
        if (requestedSwipe && (owner != 3 || (masked != MotionEvent.ACTION_DOWN && masked != MotionEvent.ACTION_MOVE
                && masked != MotionEvent.ACTION_UP && masked != MotionEvent.ACTION_CANCEL))) return false;
        if (s.mouseOwner != 0 && s.mouseOwner != owner) return false;
        if (owner == 3 && s.mouseOwner == 3 && s.airMouseOwnerToken != airToken) return false;
        if (owner == 3 && s.mouseOwner == 3 && requestedSwipe != (s.mouseButtons == InputContract.TRACKPAD_TOUCH_SWIPE)) return false;
        if ((masked == MotionEvent.ACTION_MOVE || masked == MotionEvent.ACTION_UP
                || masked == MotionEvent.ACTION_CANCEL) && s.mouseOwner != owner) return false;
        if (s.mouseOwner == owner && (masked == MotionEvent.ACTION_CANCEL
                || !PointerState.matchesMouseTarget(s, geometry))) {
            if (s.mouseTargetDisplayId == geometry.displayId
                    && java.util.Objects.equals(s.mouseTargetUniqueId, geometry.uniqueId)) self.cancelProtocolMouseLocked(s);
            else clearMouseState(s);
            return masked == MotionEvent.ACTION_CANCEL;
        }
        float cx = geometry.mapX(x);
        float cy = geometry.mapY(y);
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) {
            if (s.mouseOwner != 0) return false;
            if (requestedSwipe && !s.activeTouchPointers.isEmpty()) return false;
            s.mouseOwner = owner;
            s.airMouseOwnerToken = airToken;
            s.mouseButtons = buttonState != 0 ? buttonState : MotionEvent.BUTTON_PRIMARY;
            s.mouseDownTimeMs = now;
            s.mouseTargetDisplayId = geometry.displayId;
            s.mouseTargetUniqueId = geometry.uniqueId;
            s.mouseTargetWidth = geometry.targetWidth;
            s.mouseTargetHeight = geometry.targetHeight;
        }
        if (s.mouseOwner == owner) {
            s.lastMouseX = cx;
            s.lastMouseY = cy;
        }
        boolean isScroll = (masked == MotionEvent.ACTION_SCROLL);
        boolean isHover = (masked == MotionEvent.ACTION_HOVER_MOVE || masked == MotionEvent.ACTION_HOVER_EXIT);
        boolean touchSwipe = owner == 3 && s.mouseButtons == InputContract.TRACKPAD_TOUCH_SWIPE;

        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()};
        props[0].id = 0;
        props[0].toolType = touchSwipe ? MotionEvent.TOOL_TYPE_FINGER : MotionEvent.TOOL_TYPE_MOUSE;

        if (isScroll && !self.inputRouter.isUsingUhid()) {
            MotionEvent.PointerCoords hoverCoord = new MotionEvent.PointerCoords();
            hoverCoord.x = cx;
            hoverCoord.y = cy;
            hoverCoord.pressure = 0f;
            hoverCoord.size = 0f;
            MotionEvent hoverPrime = MotionEvent.obtain(
                    now, now, MotionEvent.ACTION_HOVER_MOVE,
                    1, props, new MotionEvent.PointerCoords[]{hoverCoord},
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
            try {
                self.inputRouter.injectRawEventToDisplay(hoverPrime, geometry.displayId, geometry.uniqueId, geometry.targetWidth, geometry.targetHeight);
            } finally {
                hoverPrime.recycle();
            }
        }

        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords()};
        coords[0].x = cx;
        coords[0].y = cy;
        coords[0].pressure = (isHover || isScroll || masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) ? 0f : 1f;
        coords[0].size = 0f;
        if (isScroll) {
            coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll);
            coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
        }

        long downTime = (isHover || isScroll || s.mouseDownTimeMs <= 0L) ? now : s.mouseDownTimeMs;
        int effButtons = (touchSwipe || isHover || isScroll || masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) ? 0 : s.mouseButtons;
        MotionEvent ev = MotionEvent.obtain(
                downTime, now, action, 1, props, coords,
                0, effButtons, 1f, 1f, 0, 0, touchSwipe ? InputDevice.SOURCE_TOUCHSCREEN : InputDevice.SOURCE_MOUSE, 0);
        try {
            int nativeButton = touchSwipe ? 0 : MouseRoutingPolicy.nativeContactButton(s.mouseButtons);
            boolean nativeEdgeAccepted = false;
            if (nativeButton != 0 && !self.inputRouter.isUsingUhid()) {
                if (masked == MotionEvent.ACTION_DOWN) {
                    self.inputRouter.injectNativeMouseSupplement(ev, geometry.displayId, geometry.uniqueId, geometry.targetWidth,
                            geometry.targetHeight, MotionEvent.ACTION_HOVER_MOVE, 0, 0);
                } else if (masked == MotionEvent.ACTION_UP) {
                    nativeEdgeAccepted = self.inputRouter.injectNativeMouseSupplement(ev, geometry.displayId, geometry.uniqueId, geometry.targetWidth,
                            geometry.targetHeight, MotionEvent.ACTION_BUTTON_RELEASE, nativeButton, 0);
                }
            }
            boolean accepted = self.inputRouter.injectRawEventToDisplay(ev, geometry.displayId, geometry.uniqueId, geometry.targetWidth, geometry.targetHeight);
            if (accepted && nativeButton != 0 && !self.inputRouter.isUsingUhid()) {
                if (masked == MotionEvent.ACTION_DOWN) {
                    nativeEdgeAccepted = self.inputRouter.injectNativeMouseSupplement(ev, geometry.displayId, geometry.uniqueId, geometry.targetWidth,
                            geometry.targetHeight, MotionEvent.ACTION_BUTTON_PRESS, nativeButton, effButtons);
                } else if (masked == MotionEvent.ACTION_UP) {
                    self.inputRouter.injectNativeMouseSupplement(ev, geometry.displayId, geometry.uniqueId, geometry.targetWidth,
                            geometry.targetHeight, MotionEvent.ACTION_HOVER_MOVE, 0, 0);
                }
            }
            if (!touchSwipe && (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_UP)) {
                self.inputRouter.logRemoteMouseEdge(geometry.displayId, masked, downTime, accepted, nativeEdgeAccepted);
            }
            if (!accepted && masked == MotionEvent.ACTION_DOWN) clearMouseState(s);
            if (!accepted && masked == MotionEvent.ACTION_UP) self.cancelProtocolMouseLocked(s);
            return accepted;
        } finally {
            ev.recycle();
            if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) clearMouseState(s);
        }
    }

}
