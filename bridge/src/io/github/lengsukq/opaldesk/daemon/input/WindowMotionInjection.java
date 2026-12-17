package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.AutomationTapTarget;
import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.TAP_SLOP_PX;
import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.TapUpListener;

final class WindowMotionInjection {
    private WindowMotionInjection() {}

    static boolean injectWindowMotion(PerDisplayInputRouter self, WindowSession ws, int action, long downTime, long eventTime,
            int source, int buttonState, int actionButton, float hScroll, float vScroll,
            int[] pointerIds, int[] toolTypes, float[] xs, float[] ys, float[] pressures,
            int motionFlags, float[] touchMajors, float[] touchMinors, AutomationTapTarget automation, float[] penAxes,
            long[] penTimes, float[] penHistory) {
        if (ws == null || !ws.isLive() || ws.displayId <= 0 || pointerIds == null || pointerIds.length == 0) {
            return false;
        }
        int masked = action & MotionEvent.ACTION_MASK;
        if (automation != null) {
            if (!automation.matches(ws)) return false;
            synchronized (self.motionLock) {
                if (masked == MotionEvent.ACTION_DOWN && !self.activeMotions.isEmpty()) return false;
            }
        } else if (masked == MotionEvent.ACTION_DOWN) self.cancelLocalMotions(ws.displayId);
        if (masked == MotionEvent.ACTION_BUTTON_PRESS || masked == MotionEvent.ACTION_BUTTON_RELEASE) {
            if (masked == MotionEvent.ACTION_BUTTON_PRESS && actionButton == MotionEvent.BUTTON_BACK) {
                return self.sendBackToWindow(ws);
            }
            return true;
        }
        boolean isPassiveHover = MouseRoutingPolicy.isPassiveHoverAction(masked);
        if (isPassiveHover && self.dispatcher.isUsingUhid()) {
            return true;
        }

        boolean firstPen = toolTypes.length > 0 && (toolTypes[0] == MotionEvent.TOOL_TYPE_STYLUS
                || toolTypes[0] == MotionEvent.TOOL_TYPE_ERASER);
        boolean isMouse = !firstPen && ((source & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                || (toolTypes.length > 0 && toolTypes[0] == MotionEvent.TOOL_TYPE_MOUSE));
        if (MouseRoutingPolicy.shouldSuppressSideNavigationMouseTouch(
                masked, isMouse, buttonState, self.activeSideNavMouseSuppression)) {
            if (masked == MotionEvent.ACTION_DOWN) {
                self.activeSideNavMouseSuppression = true;
                self.lastDownWinId = -1;
            } else if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
                self.activeSideNavMouseSuppression = false;
            }
            return true;
        }
        if (masked == MotionEvent.ACTION_DOWN
                || masked == MotionEvent.ACTION_UP
                || masked == MotionEvent.ACTION_CANCEL) {
            self.activeSideNavMouseSuppression = false;
        }

        int count = pointerIds.length;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.id = pointerIds[i];
            p.toolType = toolTypes[i];
            props[i] = p;

            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.x = xs[i];
            c.y = ys[i];
            c.pressure = pressures[i];
            c.size = MouseRoutingPolicy.resolveInjectedPointerSize(masked, p.toolType);
            float rawMajor = (touchMajors != null && i < touchMajors.length) ? touchMajors[i] : 0.0f;
            float rawMinor = (touchMinors != null && i < touchMinors.length) ? touchMinors[i] : 0.0f;
            float safeMajor = MotionEventSanitizer.sanitizeTouchAxis(masked, p.toolType, rawMajor);
            float safeMinor = MotionEventSanitizer.sanitizeTouchAxis(masked, p.toolType, rawMinor);
            if (safeMinor > safeMajor) {
                float swap = safeMajor;
                safeMajor = safeMinor;
                safeMinor = swap;
            }
            c.touchMajor = safeMajor;
            c.touchMinor = safeMinor;
            c.toolMajor = safeMajor;
            c.toolMinor = safeMinor;
            if (penAxes != null && penAxes.length == count * 3
                    && (p.toolType == MotionEvent.TOOL_TYPE_STYLUS || p.toolType == MotionEvent.TOOL_TYPE_ERASER)) {
                c.orientation = PenAxes.sanitize(penAxes[i * 3], -(float)Math.PI, (float)Math.PI);
                c.setAxisValue(MotionEvent.AXIS_TILT, PenAxes.sanitize(penAxes[i * 3 + 1], 0f, (float)Math.PI / 2));
                c.setAxisValue(MotionEvent.AXIS_DISTANCE, PenAxes.sanitize(penAxes[i * 3 + 2], 0f, Float.MAX_VALUE));
            }
            if (i == 0 && masked == MotionEvent.ACTION_SCROLL) {
                c.setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll);
                c.setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll);
            }
            coords[i] = c;
        }

        boolean triggerTapUpCheck = false;
        long tapDownTs = 0L;
        boolean tapWasTouch = false;
        if (masked == MotionEvent.ACTION_DOWN) {
            ws.lastActiveAtMs = System.currentTimeMillis();
            self.lastDownWinId = ws.windowId;
            self.lastDownX = xs[0];
            self.lastDownY = ys[0];
            self.lastDownUptimeMs = SystemClock.uptimeMillis();
            self.lastDownIsTouch = !isMouse;
            self.tapMovedTooFar = false;
            self.notifyDexInteraction(ws.displayId, !isMouse);
            if (!self.localImeActive) {
                // Establish top display focus BEFORE ACTION_DOWN reaches the app window so
                // WindowManagerService.hasInputMethodClientFocus() is 100% true when EditText
                // invokes IMM.showSoftInput() on ACTION_UP, and unassociated physical keyboards
                // deliver keystrokes directly into the focused OpalWin-* display.
                if (isMouse) self.services.focusDisplayIfNeeded(ws.displayId);
                else self.services.focusDisplay(ws.displayId);
            }
        } else if (masked == MotionEvent.ACTION_MOVE && ws.windowId == self.lastDownWinId && !self.tapMovedTooFar) {
            float dx = xs[0] - self.lastDownX;
            float dy = ys[0] - self.lastDownY;
            if ((dx * dx + dy * dy) > (TAP_SLOP_PX * TAP_SLOP_PX)) {
                self.tapMovedTooFar = true;
            }
        } else if (masked == MotionEvent.ACTION_UP) {
            ws.lastActiveAtMs = System.currentTimeMillis();
            boolean isTap = (ws.windowId == self.lastDownWinId && !self.tapMovedTooFar);
            if (isTap) {
                triggerTapUpCheck = !self.localImeActive;
                tapDownTs = self.lastDownUptimeMs;
                tapWasTouch = self.lastDownIsTouch;
            }
            self.lastDownWinId = -1;
        } else if (masked == MotionEvent.ACTION_CANCEL) {
            self.lastDownWinId = -1;
        }
        boolean isScroll = (masked == MotionEvent.ACTION_SCROLL);
        boolean contactUsesTouch = false;
        if (isMouse && masked != MotionEvent.ACTION_DOWN && !isScroll && !isPassiveHover) {
            synchronized (self.motionLock) {
                MotionTarget previous = self.activeMotions.get(ws.displayId);
                contactUsesTouch = previous != null && previous.target.matches(ws)
                        && previous.event.getDownTime() == downTime
                        && previous.event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN);
            }
        }
        boolean mapMouseClickToTouch = !isScroll && MouseRoutingPolicy.useTouchCompatibility(
                masked, isMouse, buttonState, contactUsesTouch,
                self.config != null && self.config.getInputBackendMode() != InputContract.INPUT_BACKEND_SYSTEM
                        && self.config.isMouseTouchCompatibility(), self.dispatcher.isUsingUhid());
        if (mapMouseClickToTouch) {
            props[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[0].pressure = (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) ? 0.0f : 1.0f;
            coords[0].size = MouseRoutingPolicy.resolveInjectedPointerSize(masked, MotionEvent.TOOL_TYPE_FINGER);
            float fingerAxis = MotionEventSanitizer.sanitizeTouchAxis(masked, MotionEvent.TOOL_TYPE_FINGER, 0.0f);
            coords[0].touchMajor = fingerAxis;
            coords[0].touchMinor = fingerAxis;
            coords[0].toolMajor = fingerAxis;
            coords[0].toolMinor = fingerAxis;
        }
        if (isMouse && !mapMouseClickToTouch && count == 1) {
            props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
            coords[0].pressure = (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_MOVE) ? 1.0f : 0.0f;
            coords[0].size = 0.0f;
            coords[0].touchMajor = coords[0].touchMinor = 0.0f;
            coords[0].toolMajor = coords[0].toolMinor = 0.0f;
        }
        int effSource = isScroll
                ? InputDevice.SOURCE_MOUSE
                : (mapMouseClickToTouch
                        ? InputDevice.SOURCE_TOUCHSCREEN
                        : (isMouse ? InputDevice.SOURCE_MOUSE : ((source != 0) ? source : InputDevice.SOURCE_TOUCHSCREEN)));
        int normButtonState = (isScroll || mapMouseClickToTouch || (isMouse && masked == MotionEvent.ACTION_UP))
                ? 0
                : MouseRoutingPolicy.normalizeMouseButtonState(masked, isMouse, buttonState);
        long effEventTime = (eventTime > 0L) ? eventTime : SystemClock.uptimeMillis();
        long effDownTime = isScroll
                ? effEventTime
                : (downTime > 0L ? downTime : effEventTime);

        if (isScroll) {
            props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
            coords[0].pressure = 0.0f;
            coords[0].size = 0.0f;
            coords[0].touchMajor = 0.0f;
            coords[0].touchMinor = 0.0f;
            coords[0].toolMajor = 0.0f;
            coords[0].toolMinor = 0.0f;
        }
        boolean needScrollHoverPrime = isScroll && (
                self.lastHoverPrimeDisplayId != ws.displayId
                        || Float.isNaN(self.lastHoverPrimeX)
                        || Math.abs(coords[0].x - self.lastHoverPrimeX) > 1.5f
                        || Math.abs(coords[0].y - self.lastHoverPrimeY) > 1.5f
                        || (effEventTime - self.lastHoverPrimeUptimeMs) > 250L);
        if (!self.dispatcher.isUsingUhid()
                && (needScrollHoverPrime || (isMouse && !mapMouseClickToTouch && masked == MotionEvent.ACTION_DOWN))) {
            self.lastHoverPrimeDisplayId = ws.displayId;
            self.lastHoverPrimeX = coords[0].x;
            self.lastHoverPrimeY = coords[0].y;
            self.lastHoverPrimeUptimeMs = effEventTime;
            MotionEvent.PointerProperties hoverProp = new MotionEvent.PointerProperties();
            hoverProp.id = props[0].id;
            hoverProp.toolType = MotionEvent.TOOL_TYPE_MOUSE;
            MotionEvent.PointerCoords hoverCoord = new MotionEvent.PointerCoords();
            hoverCoord.x = coords[0].x;
            hoverCoord.y = coords[0].y;
            hoverCoord.pressure = 0.0f;
            hoverCoord.size = 0.0f;
            MotionEvent hoverPrime = MotionEvent.obtain(
                    effEventTime, effEventTime, MotionEvent.ACTION_HOVER_MOVE,
                    1, new MotionEvent.PointerProperties[]{hoverProp},
                    new MotionEvent.PointerCoords[]{hoverCoord},
                    0, 0, 1.0f, 1.0f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
            try {
                self.dispatchToDisplay(hoverPrime, ws.displayId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight, false);
            } finally {
                hoverPrime.recycle();
            }
        }

        int safeFlags = MotionEventSanitizer.sanitizeForwardedMotionFlags(motionFlags);
        boolean hasPen = false;
        for (int tool : toolTypes) hasPen |= tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER;
        boolean history = hasPen && !isMouse && masked == MotionEvent.ACTION_MOVE
                && PenAxes.validHistory(penTimes, penHistory, count, effDownTime, effEventTime);
        MotionEvent.PointerCoords[] initialCoords = history
                ? PenAxes.historyFrame(coords, props, penHistory, 0, ws.contentWidth, ws.contentHeight) : coords;
        MotionEvent ev = MotionEvent.obtain(
                effDownTime,
                history ? penTimes[0] : effEventTime,
                action,
                count,
                props,
                initialCoords,
                0,
                normButtonState,
                1.0f,
                1.0f,
                0,
                0,
                effSource,
                safeFlags);
        if (history) {
            for (int frame = 1; frame < penTimes.length; frame++) {
                ev.addBatch(penTimes[frame], PenAxes.historyFrame(coords, props, penHistory, frame,
                        ws.contentWidth, ws.contentHeight), 0);
            }
            ev.addBatch(effEventTime, coords, 0);
        }
        if (actionButton != 0) {
            AndroidServices.setActionButton(ev, actionButton);
        }
        try {
            boolean ok;
            synchronized (self.motionLock) {
                if (automation != null && (!automation.matches(ws)
                        || (masked == MotionEvent.ACTION_DOWN && !self.activeMotions.isEmpty()))) return false;
                MotionTarget previous = self.activeMotions.get(ws.displayId);
                boolean continuation = masked == MotionEvent.ACTION_MOVE || masked == MotionEvent.ACTION_POINTER_DOWN ||
                        masked == MotionEvent.ACTION_POINTER_UP || masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL;
                // Do not forward an orphaned drag after route/focus teardown.
                if (continuation && (previous == null || previous.raw)) {
                    self.logMotionDrop(ws, masked, "no-active-down");
                    return false;
                }
                if (continuation && previous.event.getDownTime() != ev.getDownTime()) {
                    // A delayed UP from an earlier gesture must not finish a new contact.
                    self.logMotionDrop(ws, masked, "stale-gesture");
                    return false;
                }
                if (previous != null && !previous.target.matches(ws)) {
                    self.cancelLocalMotions(ws.displayId);
                    if (continuation) return false;
                }
                if (continuation && (previous.width != ws.contentWidth || previous.height != ws.contentHeight)) {
                    self.cancelLocalMotions(ws.displayId);
                    self.logMotionDrop(ws, masked, "display-geometry-changed");
                    return false;
                }
                // Native mouse ordering, as on an actual Android pointer:
                // hover -> DOWN -> button press -> MOVE* -> button release -> UP -> hover.
                // Physical generic edge callbacks are consumed upstream, so synthesize once here.
                int nativeButton = masked == MotionEvent.ACTION_DOWN && isMouse && !mapMouseClickToTouch
                        ? MouseRoutingPolicy.nativeContactButton(normButtonState)
                        : previous != null ? previous.nativeButton : 0;
                boolean nativeSequence = nativeButton != 0 && !self.dispatcher.isUsingUhid();
                boolean nativeEdgeAccepted = false;
                if (nativeSequence && masked == MotionEvent.ACTION_UP) {
                    nativeEdgeAccepted = self.dispatchNativeMouseSupplement(ev, ws, MotionEvent.ACTION_BUTTON_RELEASE, nativeButton, 0);
                }
                ok = self.dispatchToDisplay(ev, ws.displayId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight, !isPassiveHover);
                if (ok && nativeSequence && !self.dispatcher.isUsingUhid()) {
                    if (masked == MotionEvent.ACTION_DOWN) {
                        nativeEdgeAccepted = self.dispatchNativeMouseSupplement(ev, ws, MotionEvent.ACTION_BUTTON_PRESS, nativeButton, normButtonState);
                    } else if (masked == MotionEvent.ACTION_UP) {
                        self.dispatchNativeMouseSupplement(ev, ws, MotionEvent.ACTION_HOVER_MOVE, 0, 0);
                    }
                }
                if (isMouse && masked == MotionEvent.ACTION_DOWN) {
                    if (self.logInitialInputRoute(ws, "mouse", mapMouseClickToTouch ? "touch-emulation" : "mouse",
                            ok, self.lastMouseRouteLogMs)) {
                        self.sampledWindowMouseDownTime = ev.getDownTime();
                        self.sampledWindowMouseDisplay = ws.displayId;
                    }
                }
                if (isMouse && self.sampledWindowMouseDownTime == ev.getDownTime() && self.sampledWindowMouseDisplay == ws.displayId
                        && (masked == MotionEvent.ACTION_DOWN || masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL)) {
                    System.out.println("OPALDESK_WINDOW_MOUSE_EDGE wid=" + ws.windowId + " displayId=" + ws.displayId
                            + " action=" + masked + " downTime=" + ev.getDownTime() + " accepted=" + ok
                            + " nativeEdge=" + nativeEdgeAccepted + " backend=" + self.dispatcher.getLastInjectStatus());
                    if (masked != MotionEvent.ACTION_DOWN) self.sampledWindowMouseDownTime = -1L;
                }
                if (!ok && !isPassiveHover) self.logMotionDrop(ws, masked, "injection-failed");
                if (masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL) {
                    MotionTarget removed = self.activeMotions.remove(ws.displayId);
                    if (removed != null) removed.event.recycle();
                } else if (ok && (masked == MotionEvent.ACTION_DOWN || continuation)) {
                    MotionTarget removed = self.activeMotions.put(ws.displayId, new MotionTarget(ws, ev,
                            self.dispatcher.isUsingUhid() ? 0 : nativeButton));
                    if (removed != null) removed.event.recycle();
                }
            }
            if (ok && triggerTapUpCheck) {
                TapUpListener listener = self.tapUpListener;
                if (listener != null) {
                    listener.onWindowTapUp(ws.windowId, ws.displayId, tapDownTs, tapWasTouch);
                }
            }
            return ok;
        } finally {
            ev.recycle();
        }
    }

    static boolean isValidNativeWindowMotion(PerDisplayInputRouter self, MotionEvent event) {
        if (event == null || event.getPointerCount() < 1 || event.getPointerCount() > 32
                || event.getHistorySize() > 256 || event.getDownTime() > event.getEventTime()
                || (event.getSource() & InputDevice.SOURCE_CLASS_MASK) != InputDevice.SOURCE_CLASS_POINTER) return false;
        int action = event.getActionMasked();
        if (!NativeMotionPolicy.isSupportedAction(action)) return false;
        if ((action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP)
                && event.getActionIndex() >= event.getPointerCount()) return false;
        if (NativeMotionPolicy.isButtonEdge(action) && Integer.bitCount(event.getActionButton()) != 1) return false;
        if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP) && event.getPointerCount() != 1) return false;
        if ((action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP)
                && event.getPointerCount() < 2) return false;
        int ids = 0;
        for (int i = 0; i < event.getPointerCount(); i++) {
            int id = event.getPointerId(i);
            if (id < 0 || id >= 32 || (ids & (1 << id)) != 0) return false;
            ids |= 1 << id;
            if (!Float.isFinite(event.getX(i)) || !Float.isFinite(event.getY(i))
                    || !Float.isFinite(event.getPressure(i))) return false;
            for (int h = 0; h < event.getHistorySize(); h++) {
                if (!Float.isFinite(event.getHistoricalX(i, h)) || !Float.isFinite(event.getHistoricalY(i, h))
                        || !Float.isFinite(event.getHistoricalPressure(i, h))) return false;
            }
        }
        return true;
    }

    static boolean injectNativeWindowMotion(PerDisplayInputRouter self, WindowSession ws, MotionEvent event, int viewW, int viewH, int cropTop) {
        if (ws == null || !ws.isLive() || viewW <= 1 || viewH <= 1 || !self.isValidNativeWindowMotion(event)) return false;
        final int action = event.getActionMasked();
        final boolean mouse = event.isFromSource(InputDevice.SOURCE_MOUSE);
        final boolean down = action == MotionEvent.ACTION_DOWN;
        final boolean terminal = NativeMotionPolicy.isTerminal(action);
        final boolean edge = NativeMotionPolicy.isButtonEdge(action);
        final boolean passive = NativeMotionPolicy.isIndependentGeneric(action);
        final int display = ws.displayId, width = ws.contentWidth, height = ws.contentHeight;
        final String unique = ws.vdUniqueId;
        if (width <= 1 || height <= 1) return false;
        int crop = io.github.lengsukq.opaldesk.input.RectInputMatrix.validTopCrop(cropTop, height);
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale((float) width / viewW, (float) (height - crop) / viewH);
        matrix.postTranslate(0f, crop);
        event.transform(matrix);
        // Do not clamp continuing contacts: the native app must see a drag outside its bounds.
        boolean accepted;
        boolean tap = false;
        long tapDown = 0L;
        boolean touch = !mouse;
        synchronized (self.motionLock) {
            MotionTarget previous = self.activeMotions.get(display);
            if (down) {
                self.cancelLocalMotions(display);
                previous = null;
                ws.lastActiveAtMs = System.currentTimeMillis();
                self.notifyDexInteraction(display, touch);
                if (!self.localImeActive) self.services.focusDisplayIfNeeded(display);
                self.lastDownWinId = ws.windowId;
                self.lastDownX = event.getX();
                self.lastDownY = event.getY();
                self.lastDownUptimeMs = SystemClock.uptimeMillis();
                self.lastDownIsTouch = touch;
                self.tapMovedTooFar = false;
            } else if (!passive && !edge) {
                if (previous == null || !previous.raw || !previous.target.matches(ws)
                        || previous.event.getDownTime() != event.getDownTime()
                        || previous.event.getDeviceId() != event.getDeviceId()
                        || previous.width != width || previous.height != height) {
                    self.logMotionDrop(ws, action, "raw-target-or-contact-changed");
                    return false;
                }
            }
            // Native parcels are never translated into UHID reports. The compatibility
            // transport is selected by the sender before the gesture begins.
            accepted = self.dispatcher.dispatchPinned(event, display, unique, width, height, false);
            if (!passive && !edge) {
                if (action == MotionEvent.ACTION_POINTER_DOWN || event.getPointerCount() > 1) self.tapMovedTooFar = true;
                if (action == MotionEvent.ACTION_MOVE && self.lastDownWinId == ws.windowId) {
                    float dx = event.getX() - self.lastDownX, dy = event.getY() - self.lastDownY;
                    if (dx * dx + dy * dy > TAP_SLOP_PX * TAP_SLOP_PX) self.tapMovedTooFar = true;
                }
                if (terminal) {
                    if (!accepted && previous != null) self.cancelLocalMotions(display);
                    MotionTarget removed = self.activeMotions.remove(display);
                    if (removed != null) removed.event.recycle();
                    tap = accepted && action == MotionEvent.ACTION_UP && self.lastDownWinId == ws.windowId
                            && !self.tapMovedTooFar && !self.localImeActive;
                    tapDown = self.lastDownUptimeMs;
                    self.lastDownWinId = -1;
                } else if (accepted) {
                    MotionEvent snapshot = event;
                    // POINTER_UP includes the lifted pointer on the wire. A later CANCEL
                    // must contain only the contacts that are still down.
                    if (action == MotionEvent.ACTION_POINTER_UP) {
                        int remaining = event.getPointerCount() - 1;
                        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[remaining];
                        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[remaining];
                        for (int i = 0, j = 0; i < event.getPointerCount(); i++) {
                            if (i == event.getActionIndex()) continue;
                            props[j] = new MotionEvent.PointerProperties(); event.getPointerProperties(i, props[j]);
                            coords[j] = new MotionEvent.PointerCoords(); event.getPointerCoords(i, coords[j]); j++;
                        }
                        snapshot = MotionEvent.obtain(event.getDownTime(), event.getEventTime(), MotionEvent.ACTION_MOVE,
                                remaining, props, coords, event.getMetaState(), event.getButtonState(),
                                event.getXPrecision(), event.getYPrecision(), event.getDeviceId(), event.getEdgeFlags(),
                                event.getSource(), event.getFlags());
                    }
                    MotionTarget removed;
                    try { removed = self.activeMotions.put(display, new MotionTarget(ws, snapshot, 0, true, false)); }
                    finally { if (snapshot != event) snapshot.recycle(); }
                    if (removed != null) removed.event.recycle();
                } else if (!down && previous != null) {
                    self.cancelLocalMotions(display);
                }
            }
            if (down && self.logInitialInputRoute(ws, mouse ? "mouse" : "touch", "native-parcel", accepted, self.lastMouseRouteLogMs)) {
                self.sampledWindowMouseDownTime = event.getDownTime();
                self.sampledWindowMouseDisplay = display;
            }
            if ((down || terminal || edge) && self.sampledWindowMouseDownTime == event.getDownTime()
                    && self.sampledWindowMouseDisplay == display) {
                System.out.println("OPALDESK_NATIVE_MOTION_EDGE wid=" + ws.windowId + " displayId=" + display
                        + " action=" + action + " downTime=" + event.getDownTime() + " accepted=" + accepted);
                if (terminal) self.sampledWindowMouseDownTime = -1L;
            }
        }
        if (tap && self.tapUpListener != null) self.tapUpListener.onWindowTapUp(ws.windowId, display, tapDown, touch);
        return accepted;
    }

}
