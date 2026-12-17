package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.PublishedRemoteInput;

final class DirectRemoteInjection {
    private DirectRemoteInjection() {}

    static RemoteInputHitMap resolveDirectRemoteTouch(PerDisplayInputRouter self, int displayId, int width, int height, float x, float y) {
        PublishedRemoteInput p = self.remoteInputHitMap.get();
        if (p == null || self.localImeActive || self.dispatcher.isUsingUhid() || !self.supportsNativeWindowMotion()
                || !p.hit.hitsContent(System.nanoTime(), displayId, width, height, x, y)) return null;
        return p.hit;
    }

    static RemoteInputHitMap resolveDirectRemoteKey(PerDisplayInputRouter self, int display, int width, int height) {
        PublishedRemoteInput p = self.remoteInputHitMap.get();
        if (p == null || self.localImeActive || self.dispatcher.isUsingUhid() || !self.supportsNativeWindowMotion()
                || p.hit.desktopDisplay != display || p.hit.desktopWidth != width || p.hit.desktopHeight != height
                || System.nanoTime() - p.hit.expiresAtNanos >= 0) return null;
        return p.hit;
    }

    static Boolean dispatchDirectRemoteKeyDown(PerDisplayInputRouter self, RemoteInputHitMap hit, int keyCode, int metaState) {
        PublishedRemoteInput p = self.remoteInputHitMap.get();
        if (p == null || !hit.sameTarget(p.hit) || self.localImeActive || self.dispatcher.isUsingUhid()
                || System.nanoTime() - p.hit.expiresAtNanos >= 0) return null;
        var ownership = io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE;
        if (!ownership.beginDirectRemoteInput(hit.desktopDisplay, hit.generation)) return null;
        try {
            WindowSession ws = p.compositor.getDirectRemoteWindow(hit);
            if (ws == null || self.remoteInputHitMap.get() != p) return null;
            return self.injectWindowKey(ws, KeyEvent.ACTION_DOWN, keyCode, metaState);
        } finally { ownership.endSurface(); }
    }

    static Boolean dispatchDirectRemoteTouch(PerDisplayInputRouter self, RemoteInputHitMap hit, MotionEvent event) {
        if (!self.isValidNativeWindowMotion(event) || !event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return null;
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP
                && action != MotionEvent.ACTION_CANCEL && action != MotionEvent.ACTION_POINTER_DOWN
                && action != MotionEvent.ACTION_POINTER_UP) return null;
        for (int i = 0; i < event.getPointerCount(); i++) if (event.getToolType(i) != MotionEvent.TOOL_TYPE_FINGER) return null;
        PublishedRemoteInput p = self.remoteInputHitMap.get();
        if (p == null || !hit.sameTarget(p.hit) || System.nanoTime() - p.hit.expiresAtNanos >= 0
                || self.localImeActive || self.dispatcher.isUsingUhid()) return null;
        var ownership = io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE;
        if (!ownership.beginDirectRemoteInput(hit.desktopDisplay, hit.generation)) return null;
        try {
            WindowSession ws = p.compositor.getDirectRemoteWindow(hit);
            if (ws == null) return null;
            synchronized (self.motionLock) {
                MotionTarget previous = self.activeMotions.get(hit.displayId);
                if (action == MotionEvent.ACTION_DOWN ? !self.activeMotions.isEmpty() :
                        previous == null || !previous.raw || !previous.target.matches(ws)
                                || previous.event.getDownTime() != event.getDownTime()
                                || !previous.event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return null;
                PublishedRemoteInput current = self.remoteInputHitMap.get();
                if (current == null || !hit.sameTarget(current.hit) || System.nanoTime() - current.hit.expiresAtNanos >= 0) return null;
                if (action == MotionEvent.ACTION_DOWN && !current.hit.hitsContent(System.nanoTime(),
                        hit.desktopDisplay, hit.desktopWidth, hit.desktopHeight, event.getX(), event.getY())) return null;
                MotionEvent copy = MotionEvent.obtain(event);
                try {
                    copy.offsetLocation(-hit.surface.left, -hit.surface.top);
                    return self.injectNativeWindowMotion(ws, copy, hit.surface.width(), hit.surface.height(), 0);
                } finally { copy.recycle(); }
            }
        } finally { ownership.endSurface(); }
    }

    static void cancelDirectRemoteTouch(PerDisplayInputRouter self, RemoteInputHitMap hit, long downTime) {
        if (hit == null) return;
        synchronized (self.motionLock) {
            MotionTarget previous = self.activeMotions.get(hit.displayId);
            if (previous != null && previous.raw && previous.event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)
                    && previous.target.task == hit.taskId && previous.target.window.windowId == hit.windowId
                    && java.util.Objects.equals(previous.target.unique, hit.uniqueId)
                    && previous.event.getDownTime() == downTime) self.cancelLocalMotions(hit.displayId);
        }
    }

    static Boolean dispatchDirectRemoteMouse(PerDisplayInputRouter self, RemoteInputHitMap hit, MotionEvent event, int previousButtons, boolean synthesizeEdges) {
        if (!self.isValidNativeWindowMotion(event) || !event.isFromSource(InputDevice.SOURCE_MOUSE)
                || event.getPointerCount() != 1) return null;
        int action = event.getActionMasked();
        PublishedRemoteInput p = self.remoteInputHitMap.get();
        if (p == null || !hit.sameTarget(p.hit) || System.nanoTime() - p.hit.expiresAtNanos >= 0
                || self.localImeActive || self.dispatcher.isUsingUhid()) return null;
        var ownership = io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE;
        if (!ownership.beginDirectRemoteInput(hit.desktopDisplay, hit.generation)) return null;
        try {
            WindowSession ws = p.compositor.getDirectRemoteWindow(hit);
            if (ws == null) return null;
            synchronized (self.motionLock) {
                MotionTarget previous = self.activeMotions.get(hit.displayId);
                if (action == MotionEvent.ACTION_DOWN ? !self.activeMotions.isEmpty() :
                        previous == null || !previous.raw || !previous.target.matches(ws)
                                || !previous.event.isFromSource(InputDevice.SOURCE_MOUSE)
                                || previous.event.getDownTime() != event.getDownTime()) return null;
                PublishedRemoteInput current = self.remoteInputHitMap.get();
                if (current == null || !hit.sameTarget(current.hit) || System.nanoTime() - current.hit.expiresAtNanos >= 0) return null;
                if (action == MotionEvent.ACTION_DOWN && !hit.hitsContent(System.nanoTime(), hit.desktopDisplay,
                        hit.desktopWidth, hit.desktopHeight, event.getX(), event.getY())) return null;
                MotionEvent copy = MotionEvent.obtain(event);
                try {
                    copy.offsetLocation(-hit.surface.left, -hit.surface.top);
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    m.setScale((float) hit.width / hit.surface.width(), (float) hit.height / hit.surface.height());
                    copy.transform(m);
                    int next = event.getButtonState();
                    if (action == MotionEvent.ACTION_DOWN) {
                        self.injectNativeMouseSupplement(copy, hit.displayId, hit.uniqueId, hit.width, hit.height,
                                MotionEvent.ACTION_HOVER_MOVE, 0, 0);
                    } else if (synthesizeEdges && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
                        NativeMotionPolicy.emitMouseEdges(previousButtons, next, (bit, remaining, pressed) ->
                                self.injectNativeMouseSupplement(copy, hit.displayId, hit.uniqueId, hit.width, hit.height,
                                        pressed ? MotionEvent.ACTION_BUTTON_PRESS : MotionEvent.ACTION_BUTTON_RELEASE, bit, remaining));
                    }
                    boolean accepted = self.injectNativeWindowMotion(ws, copy, hit.width, hit.height, 0);
                    if (accepted && synthesizeEdges && action == MotionEvent.ACTION_DOWN) {
                        NativeMotionPolicy.emitMouseEdges(0, next, (bit, remaining, pressed) ->
                                self.injectNativeMouseSupplement(copy, hit.displayId, hit.uniqueId, hit.width, hit.height,
                                        MotionEvent.ACTION_BUTTON_PRESS, bit, remaining));
                    }
                    return accepted;
                } finally { copy.recycle(); }
            }
        } finally { ownership.endSurface(); }
    }

    static void cancelDirectRemotePrimary(PerDisplayInputRouter self, RemoteInputHitMap hit, long downTime) {
        if (hit == null) return;
        synchronized (self.motionLock) {
            MotionTarget previous = self.activeMotions.get(hit.displayId);
            if (previous != null && previous.event.isFromSource(InputDevice.SOURCE_MOUSE) && previous.target.task == hit.taskId
                    && previous.target.window.windowId == hit.windowId && java.util.Objects.equals(previous.target.unique, hit.uniqueId)
                    && previous.event.getDownTime() == downTime) self.cancelLocalMotions(hit.displayId);
        }
    }

    static Boolean tryDirectRemoteScroll(PerDisplayInputRouter self, MotionEvent event, int displayId, int width, int height) {
        PublishedRemoteInput published = self.remoteInputHitMap.get();
        if (published == null || self.dispatcher.isUsingUhid() || !self.supportsNativeWindowMotion()
                || !event.isFromSource(InputDevice.SOURCE_MOUSE) || event.getPointerCount() != 1
                || event.getMetaState() != 0) return null;
        RemoteInputHitMap hit = published.hit;
        if (!hit.hitsScroll(System.nanoTime(), displayId, width, height, event.getActionMasked(),
                event.getButtonState(), event.getX(), event.getY())) return null;
        float h = event.getAxisValue(MotionEvent.AXIS_HSCROLL), v = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (!Float.isFinite(h) || !Float.isFinite(v) || (h == 0 && v == 0)) return null;
        var ownership = io.github.lengsukq.opaldesk.daemon.compositor.DesktopOwnership.INSTANCE;
        if (!ownership.beginDirectRemoteInput(displayId, hit.generation)) return null;
        try {
            WindowSession ws = published.compositor.getDirectRemoteWindow(hit);
            if (ws == null || self.localImeActive) return null;
            synchronized (self.motionLock) {
                if (!self.activeMotions.isEmpty() || self.remoteInputHitMap.get() != published) return null;
                // Use the existing target-display wheel injection (including hover priming), not
                // another desktop MotionEvent. Both OpalCast and Moonlight share this entry.
                boolean accepted = self.injectWindowMotion(ws, MotionEvent.ACTION_SCROLL, event.getEventTime(),
                        event.getEventTime(), InputDevice.SOURCE_MOUSE, 0, 0, h, v,
                        new int[]{0}, new int[]{MotionEvent.TOOL_TYPE_MOUSE},
                        new float[]{hit.mapX(event.getX())}, new float[]{hit.mapY(event.getY())}, new float[]{0f});
                self.logInitialInputRoute(ws, "scroll", "remote-direct", accepted, self.lastMouseRouteLogMs);
                return accepted;
            }
        } finally { ownership.endSurface(); }
    }

    static boolean tryNativeMouseButtonEdge(PerDisplayInputRouter self, MotionEvent event, int displayId, String uniqueId, int width, int height) {
        if (event == null || displayId < 0 || !event.isFromSource(InputDevice.SOURCE_MOUSE) || self.dispatcher.isUsingUhid()) return false;
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_BUTTON_PRESS && action != MotionEvent.ACTION_BUTTON_RELEASE) return false;
        return self.dispatchToDisplay(event, displayId, uniqueId, width, height, false);
    }

}
