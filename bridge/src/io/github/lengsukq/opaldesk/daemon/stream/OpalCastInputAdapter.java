package io.github.lengsukq.opaldesk.daemon.stream;

import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.util.Cleanup;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.platform.ImmsDumpInspector;
import io.github.lengsukq.opaldesk.daemon.input.InputBindingEngine;
import io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter;
import io.github.lengsukq.opaldesk.daemon.contract.InputContract;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidDisplayDriver;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

/**
 * Adapts remote OpalCast pointer, touch, keyboard, host-trackpad, IME, and system-action
 * events onto Android per-display input injection and compositor operations.
 */
final class OpalCastInputAdapter {
    private static final long[] STANDALONE_IME_PROBE_DELAYS_MS = new long[]{140L, 340L, 600L};
    static final long[] STANDALONE_BACK_EXIT_DELAYS_MS = new long[]{260L, 580L};

    final AndroidServices services;
    final CompositorEngine compositor;
    final AndroidDisplayDriver displayDriver;
    final PerDisplayInputRouter inputRouter;
    private final InputBindingEngine inputBindingEngine;
    final RemoteStreamServer server;
    final RemoteMediaDevicesCoordinator mediaDevices;
    final Map<Integer, ActiveRemoteSession> sessions;
    final IntSupplier desktopSessionIdSupplier;
    private final BooleanSupplier localHostTextFieldFocusedSupplier;
    private final BooleanSupplier bridgeImeActiveSupplier;
    final ExecutorService worker;
    final ScheduledExecutorService probeScheduler;
    final Consumer<ActiveRemoteSession> pushDeviceState;
    final Runnable notifyRemoteStateChanged;
    final BiConsumer<ActiveRemoteSession, Integer> switchDesktopDisplayMode;
    final Predicate<String> helperInputActionDispatcher;

    OpalCastInputAdapter(
            AndroidServices services,
            CompositorEngine compositor,
            AndroidDisplayDriver displayDriver,
            PerDisplayInputRouter inputRouter,
            InputBindingEngine inputBindingEngine,
            RemoteStreamServer server,
            RemoteMediaDevicesCoordinator mediaDevices,
            Map<Integer, ActiveRemoteSession> sessions,
            IntSupplier desktopSessionIdSupplier,
            BooleanSupplier localHostTextFieldFocusedSupplier,
            BooleanSupplier bridgeImeActiveSupplier,
            ExecutorService worker,
            Consumer<ActiveRemoteSession> pushDeviceState,
            Runnable notifyRemoteStateChanged,
            BiConsumer<ActiveRemoteSession, Integer> switchDesktopDisplayMode,
            Predicate<String> helperInputActionDispatcher) {
        this.services = services;
        this.compositor = compositor;
        this.displayDriver = displayDriver;
        this.inputRouter = inputRouter;
        this.inputBindingEngine = inputBindingEngine;
        this.server = server;
        this.mediaDevices = mediaDevices;
        this.sessions = sessions;
        this.desktopSessionIdSupplier = desktopSessionIdSupplier;
        this.localHostTextFieldFocusedSupplier = localHostTextFieldFocusedSupplier;
        this.bridgeImeActiveSupplier = bridgeImeActiveSupplier;
        this.worker = worker;
        this.probeScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "OpalCastImeProbe");
            t.setDaemon(true);
            return t;
        });
        this.pushDeviceState = pushDeviceState;
        this.notifyRemoteStateChanged = notifyRemoteStateChanged != null ? notifyRemoteStateChanged : () -> {};
        this.switchDesktopDisplayMode = switchDesktopDisplayMode;
        this.helperInputActionDispatcher = helperInputActionDispatcher != null ? helperInputActionDispatcher : action -> false;
    }

    void cancelProtocolMouseLocked(ActiveRemoteSession s) {
        if (s.mouseOwner == 0) return;
        if (s.directMouseHit != null) {
            inputRouter.cancelDirectRemotePrimary(s.directMouseHit, s.mouseDownTimeMs);
            clearMouseState(s);
            return;
        }
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties prop = new MotionEvent.PointerProperties();
        prop.id = 0;
        boolean touchSwipe = s.mouseButtons == InputContract.TRACKPAD_TOUCH_SWIPE;
        prop.toolType = touchSwipe ? MotionEvent.TOOL_TYPE_FINGER : MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coord = new MotionEvent.PointerCoords();
        coord.x = s.lastMouseX;
        coord.y = s.lastMouseY;
        MotionEvent cancel = MotionEvent.obtain(s.mouseDownTimeMs > 0L ? s.mouseDownTimeMs : now,
                now, MotionEvent.ACTION_CANCEL, 1, new MotionEvent.PointerProperties[]{prop},
                new MotionEvent.PointerCoords[]{coord}, 0, 0, 1f, 1f, 0, 0,
                touchSwipe ? InputDevice.SOURCE_TOUCHSCREEN : InputDevice.SOURCE_MOUSE, 0);
        try {
            boolean ok = inputRouter.injectRawEventToDisplay(cancel, s.mouseTargetDisplayId,
                    s.mouseTargetUniqueId, s.mouseTargetWidth, s.mouseTargetHeight);
            inputRouter.logRemoteMouseEdge(s.mouseTargetDisplayId, MotionEvent.ACTION_CANCEL,
                    s.mouseDownTimeMs, ok, false);
        } finally {
            cancel.recycle();
            clearMouseState(s);
        }
    }

    private void injectHeldKey(HeldKeyTarget held, int action, int metaState, int repeatCount) {
        if (held.windowId > 0 && compositor != null) {
            WindowSession original = compositor.getWindowSnapshot(held.windowId);
            if (!held.matchesWindow(original)) return;
        }
        inputRouter.injectHeldKeyToDisplay(held.displayId, held.uniqueId, held.width, held.height,
                action, held.keyCode, metaState, repeatCount);
    }

    void shutdown() {
        probeScheduler.shutdownNow();
    }

    boolean onBridgeImeShowRequested(int imeDisplayId, String pkg, int rawInputType) {
        int hostType = ImmsDumpInspector.sanitizeHostInputType(rawInputType);
        return routeBridgeImeEvent(imeDisplayId, pkg, true, hostType);
    }

    boolean onBridgeImeHideRequested(int imeDisplayId, String pkg) {
        return routeBridgeImeEvent(imeDisplayId, pkg, false, 0);
    }

    private boolean routeBridgeImeEvent(int imeDisplayId, String pkg, boolean show, int hostType) {
        String cleanPkg = (pkg != null) ? pkg.trim() : "";
        if (imeDisplayId > 0) {
            for (ActiveRemoteSession s : sessions.values()) {
                if (s != null && !s.closed && s.standalone && s.displayId == imeDisplayId) {
                    server.sendImeRequest(s.sessionId, show, hostType);
                    return true;
                }
            }
        } else if (!cleanPkg.isEmpty()) {
            // Android IMMS can transiently report imeDisplayId=0 during onShowInputRequested;
            // fall back to matching active standalone or focused/live desktop window package.
            ActiveRemoteSession match = null;
            for (ActiveRemoteSession s : sessions.values()) {
                if (s == null || s.closed || !s.standalone || !cleanPkg.equals(s.appPackage)) continue;
                // The package alone cannot distinguish a primary app from its clone.
                if (match != null) return false;
                match = s;
            }
            if (match != null) {
                server.sendImeRequest(match.sessionId, show, hostType);
                return true;
            }
        }
        int deskSid = desktopSessionIdSupplier.getAsInt();
        ActiveRemoteSession desk = (deskSid > 0) ? sessions.get(deskSid) : null;
        if (desk != null && !desk.closed) {
            if (desk.isMirror()) {
                // Mirror mode shares Display 0: route to remote IME only when Display 0 is blacked out
                // (or hiding an already-routed remote IME request).
                boolean hostBlackedOut = services != null && services.isHostScreenOff();
                if (imeDisplayId <= 0 && (hostBlackedOut || !show)) {
                    server.sendImeRequest(deskSid, show, hostType);
                    return true;
                }
                return false;
            }
            WindowSession focused = compositor.getFocusedLiveWindow();
            boolean matchDisplay = imeDisplayId > 0
                    && ((focused != null && focused.displayId == imeDisplayId) || desk.displayId == imeDisplayId);
            boolean matchPkg = imeDisplayId <= 0 && !cleanPkg.isEmpty()
                    && ((focused != null && cleanPkg.equals(focused.pkg))
                            || isOpenLiveCompositorPackage(cleanPkg)
                            || "io.github.lengsukq.opaldesk".equals(cleanPkg));
            if (matchDisplay || matchPkg) {
                server.sendImeRequest(deskSid, show, hostType);
                return true;
            }
        }
        return false;
    }

    private boolean isOpenLiveCompositorPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || compositor == null) return false;
        for (CompositorEngine.WindowAppTarget target : compositor.getOpenWindowAppTargets()) {
            if (target != null && pkg.equals(target.pkg)) {
                return true;
            }
        }
        return false;
    }

    private void scheduleStandaloneImeProbe(ActiveRemoteSession s, long tapDownMs) {
        if (s == null || !s.standalone || s.closed || s.displayId <= 0 || bridgeImeActiveSupplier.getAsBoolean()) return;
        final long gen = s.imeProbeGen.incrementAndGet();
        final int targetDisplayId = s.displayId;
        for (long delayMs : STANDALONE_IME_PROBE_DELAYS_MS) {
            try {
                probeScheduler.schedule(
                        () -> runStandaloneImeProbeOnce(s, gen, targetDisplayId, tapDownMs),
                        delayMs,
                        TimeUnit.MILLISECONDS);
            } catch (RuntimeException ignored) {
                return;
            }
        }
    }

    private void runStandaloneImeProbeOnce(
            ActiveRemoteSession s, long gen, int targetDisplayId, long tapDownMs) {
        if (s.closed || s.imeProbeGen.get() != gen || s.displayId != targetDisplayId
                || bridgeImeActiveSupplier.getAsBoolean()) {
            return;
        }
        ImmsDumpInspector.Snapshot snap = AndroidServices.inspectInputMethodService(targetDisplayId);
        if (snap == null || s.closed || s.imeProbeGen.get() != gen) return;
        long nowMs = SystemClock.uptimeMillis();
        if (ImmsDumpInspector.shouldTriggerRemoteCastIme(
                snap, targetDisplayId, s.lastImeShowSeq.get(), tapDownMs, nowMs)) {
            s.lastImeShowSeq.set(snap.latestShowSeq);
            s.imeProbeGen.compareAndSet(gen, gen + 1L);
            int rawType = snap.effectiveInputType(targetDisplayId);
            int hostType = ImmsDumpInspector.sanitizeHostInputType(rawType);
            System.out.println("OPALDESK_STANDALONE_IME_FORWARD sid=" + s.sessionId
                    + " display=" + targetDisplayId
                    + " seq=" + snap.latestShowSeq
                    + " hostType=0x" + Integer.toHexString(hostType));
            server.sendImeRequest(s.sessionId, true, hostType);
        }
    }

    boolean injectHostTrackpadEvent(
            int action, float x, float y, float hScroll, float vScroll, int buttonState) {
        return injectHostTrackpadEvent(action, x, y, hScroll, vScroll, buttonState, -1, 0L);
    }

    boolean injectHostTrackpadEvent(
            int action, float x, float y, float hScroll, float vScroll, int buttonState, int expectedDisplayId, long airToken) {
        return HostTrackpadInjection.injectHostTrackpadEvent(this, action, x, y, hScroll, vScroll, buttonState,
                expectedDisplayId, airToken);
    }

    boolean injectHostTrackpadLocked(ActiveRemoteSession s,
            int action, float x, float y, float hScroll, float vScroll, int buttonState, long airToken) {
        return HostTrackpadInjection.injectHostTrackpadLocked(this, s, action, x, y, hScroll, vScroll, buttonState,
                airToken);
    }

    static void clearMouseState(ActiveRemoteSession s) {
        s.mouseOwner = 0;
        s.directMouseHit = null;
        s.directMouseCancelled = false;
        s.airMouseOwnerToken = 0L;
        s.mouseButtons = 0;
        s.mouseDownTimeMs = 0L;
        s.mouseTargetDisplayId = -1;
    }

    void handleMouseEvent(ActiveRemoteSession s, OpalCastProtocol.MouseEventMsg msg) {
        if (s == null || s.closed || s.companion || msg == null) return;
        synchronized (s.inputStateLock) {
            handleMouseEventLocked(s, msg);
        }
    }

    private void handleMouseEventLocked(ActiveRemoteSession s, OpalCastProtocol.MouseEventMsg msg) {
        io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot geometry = s.readInputGeometry();
        if (geometry == null) return;
        if (s.mouseOwner == 2 || s.mouseOwner == 3 || !Float.isFinite(msg.x) || !Float.isFinite(msg.y)) return;
        if (s.mouseOwner == 1 && !PointerState.matchesMouseTarget(s, geometry)) {
            // A resize/session handoff invalidates the coordinate space. Cancel only
            // the original identity (never inject into a reused display ID).
            if (s.directMouseHit != null || (s.mouseTargetDisplayId == geometry.displayId
                    && java.util.Objects.equals(s.mouseTargetUniqueId, geometry.uniqueId))) {
                cancelProtocolMouseLocked(s);
            } else {
                clearMouseState(s);
            }
            if (msg.action != OpalCastProtocol.MOUSE_BUTTON_DOWN) return;
        }
        int targetDisplayId = geometry.displayId;

        if (inputBindingEngine != null
                && (msg.action == OpalCastProtocol.MOUSE_BUTTON_DOWN
                || msg.action == OpalCastProtocol.MOUSE_BUTTON_UP)) {
            boolean isDown = (msg.action == OpalCastProtocol.MOUSE_BUTTON_DOWN);
            int buttonMask = msg.actionButton;
            if (Integer.bitCount(buttonMask) != 1) return;
            InputBindingEngine.MatchResult match =
                    inputBindingEngine.onMouseButtonEvent(s.bindingHeldState, isDown, buttonMask, s.lastKeyMetaState);
            if (match.consumed) {
                if (s.directMouseHit != null) {
                    inputRouter.cancelDirectRemotePrimary(s.directMouseHit, s.mouseDownTimeMs);
                    clearMouseState(s);
                }
                if (match.actionId != null) {
                    executeInputBindingAction(match.actionId, s);
                }
                return;
            }
        }

        int targetW = geometry.targetWidth;
        int targetH = geometry.targetHeight;
        String targetUid = geometry.uniqueId;
        float x = geometry.mapX(msg.x);
        float y = geometry.mapY(msg.y);
        if (!s.isInputGeometryCurrent(geometry)) return;
        long now = SystemClock.uptimeMillis();

        final boolean buttonDown = msg.action == OpalCastProtocol.MOUSE_BUTTON_DOWN;
        final boolean buttonUp = msg.action == OpalCastProtocol.MOUSE_BUTTON_UP;
        final ButtonEdge edge = buttonDown || buttonUp
                ? ButtonEdge.of(s.mouseButtons, msg.buttons, msg.actionButton, buttonDown) : null;
        if ((buttonDown || buttonUp) && (edge == null || (buttonUp && s.mouseOwner != 1))) return;
        final int buttons = edge != null ? edge.next : s.mouseButtons;
        final int androidAction;
        if (edge != null) {
            androidAction = edge.motionAction;
            if (androidAction == MotionEvent.ACTION_DOWN && (s.standalone || s.isMirror())
                    && !localHostTextFieldFocusedSupplier.getAsBoolean() && services != null) {
                services.focusDisplayIfNeeded(targetDisplayId);
            }
        } else if (msg.action == OpalCastProtocol.MOUSE_SCROLL) {
            androidAction = MotionEvent.ACTION_SCROLL;
        } else if (msg.action == OpalCastProtocol.MOUSE_HOVER_EXIT) {
            androidAction = MotionEvent.ACTION_HOVER_EXIT;
        } else {
            androidAction = buttons != 0 ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_HOVER_MOVE;
        }

        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()};
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;

        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords()};
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = (buttons != 0) ? 1.0f : 0.0f;
        coords[0].size = 0.0f;
        if (androidAction == MotionEvent.ACTION_SCROLL) {
            coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, msg.hScroll);
            coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, msg.vScroll);
        }

        long downTime = androidAction == MotionEvent.ACTION_DOWN || s.mouseDownTimeMs <= 0L ? now : s.mouseDownTimeMs;
        boolean nativeEdgeAccepted = false;
        // UHID has a touchscreen and Back-key fallback, not a native multi-button mouse.
        // Preserve its initial primary contact through chords, without synthesizing another tap or Back.
        int routedButtons = PointerState.routedMouseButtons(androidAction, buttons, inputRouter.isUsingUhid());
        MotionEvent ev = MotionEvent.obtain(downTime, now, androidAction, 1, props, coords,
                s.lastKeyMetaState, routedButtons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        boolean accepted;
        try {
            if (s.directMouseHit != null) {
                if (!s.directMouseCancelled && !Boolean.TRUE.equals(inputRouter.dispatchDirectRemoteMouse(
                        s.directMouseHit, ev, s.mouseButtons, true))) {
                    inputRouter.cancelDirectRemotePrimary(s.directMouseHit, s.mouseDownTimeMs);
                    s.directMouseCancelled = true;
                }
                s.mouseButtons = buttons;
                if (buttons == 0) clearMouseState(s);
                return;
            }
            if (!s.standalone && !s.isMirror() && s.mouseOwner == 0 && s.activeTouchPointers.isEmpty()
                    && androidAction == MotionEvent.ACTION_DOWN && Integer.bitCount(buttons) == 1
                    && (buttons & (MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_TERTIARY)) != 0
                    && !localHostTextFieldFocusedSupplier.getAsBoolean()) {
                var hit = inputRouter.resolveDirectRemotePrimary(targetDisplayId, targetW, targetH, x, y);
                if (hit != null) {
                    Boolean result = inputRouter.dispatchDirectRemoteMouse(hit, ev, 0, true);
                    if (result != null) {
                        s.directMouseHit = hit;
                        s.mouseOwner = 1; s.mouseDownTimeMs = downTime; s.mouseButtons = buttons;
                        s.mouseTargetDisplayId = targetDisplayId; s.mouseTargetUniqueId = targetUid;
                        s.mouseTargetWidth = targetW; s.mouseTargetHeight = targetH;
                        s.directMouseCancelled = !result;
                        if (s.directMouseCancelled) inputRouter.cancelDirectRemotePrimary(hit, downTime);
                        return;
                    }
                }
            }
            if (edge != null && !inputRouter.isUsingUhid()) {
                if (edge.motionAction == MotionEvent.ACTION_DOWN) {
                    inputRouter.injectNativeMouseSupplement(ev, targetDisplayId, targetUid, targetW, targetH,
                            MotionEvent.ACTION_HOVER_MOVE, 0, 0);
                } else {
                    // Chord edges precede their MOVE; the final RELEASE precedes UP.
                    nativeEdgeAccepted = inputRouter.injectNativeMouseSupplement(ev, targetDisplayId, targetUid,
                            targetW, targetH, buttonDown ? MotionEvent.ACTION_BUTTON_PRESS
                                    : MotionEvent.ACTION_BUTTON_RELEASE, edge.changed, buttons);
                }
            }
            accepted = inputRouter.injectRawEventToDisplay(ev, targetDisplayId, targetUid, targetW, targetH);
            if (accepted && edge != null && !inputRouter.isUsingUhid()) {
                if (edge.motionAction == MotionEvent.ACTION_DOWN) {
                    nativeEdgeAccepted = inputRouter.injectNativeMouseSupplement(ev, targetDisplayId, targetUid,
                            targetW, targetH, MotionEvent.ACTION_BUTTON_PRESS, edge.changed, buttons);
                } else if (edge.motionAction == MotionEvent.ACTION_UP) {
                    inputRouter.injectNativeMouseSupplement(ev, targetDisplayId, targetUid, targetW, targetH,
                            MotionEvent.ACTION_HOVER_MOVE, 0, 0);
                }
            }
            if (edge != null) inputRouter.logRemoteMouseEdge(targetDisplayId, androidAction, downTime,
                    accepted, nativeEdgeAccepted);
        } finally {
            ev.recycle();
        }
        if (androidAction == MotionEvent.ACTION_UP) {
            if (!accepted) cancelProtocolMouseLocked(s);
            else clearMouseState(s);
            if (accepted && s.standalone) scheduleStandaloneImeProbe(s, downTime);
        } else if (accepted || nativeEdgeAccepted) {
            if (androidAction == MotionEvent.ACTION_DOWN) {
                s.mouseOwner = 1;
                s.mouseDownTimeMs = now;
                s.mouseTargetDisplayId = targetDisplayId;
                s.mouseTargetUniqueId = targetUid;
                s.mouseTargetWidth = targetW;
                s.mouseTargetHeight = targetH;
            }
            if (s.mouseOwner == 1) {
                s.mouseButtons = buttons;
                s.lastMouseX = x;
                s.lastMouseY = y;
            }
        }
    }

    void handleTouchEvent(ActiveRemoteSession s, OpalCastProtocol.TouchEventMsg msg) {
        if (s == null || s.closed || s.companion || msg == null) return;
        synchronized (s.inputStateLock) {
            handleTouchEventLocked(s, msg);
        }
    }

    private void handleTouchEventLocked(ActiveRemoteSession s, OpalCastProtocol.TouchEventMsg msg) {
        if (s.directMouseHit != null && msg.action == OpalCastProtocol.TOUCH_DOWN) {
            inputRouter.cancelDirectRemotePrimary(s.directMouseHit, s.mouseDownTimeMs);
            s.directMouseCancelled = true;
        }
        // A token-owned phone swipe is a real touchscreen gesture, not a second mouse.
        if (s.mouseOwner == 3 && s.mouseButtons == InputContract.TRACKPAD_TOUCH_SWIPE) return;
        io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot geometry = s.readInputGeometry();
        if (geometry == null) return;
        // Never pass a continuation from a rejected pointer transition to the backend.
        // A fresh DOWN can start immediately after we have canceled the old contact set.
        if (s.touchCancelPending || msg.action == OpalCastProtocol.TOUCH_CANCEL) {
            if (!PointerState.resumeAfterCancellation(s, msg.action, geometry, () -> sendOwnedTouchCancel(s))) return;
        }
        if (!PointerState.matchesTouchContacts(s, msg)) return;
        int targetDisplayId = geometry.displayId;
        int targetW = geometry.targetWidth;
        int targetH = geometry.targetHeight;
        String targetUid = geometry.uniqueId;
        int count = msg.pointers.length;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        boolean isTouchEnd = (msg.action == OpalCastProtocol.TOUCH_UP || msg.action == OpalCastProtocol.TOUCH_CANCEL);
        for (int i = 0; i < count; i++) {
            if (!Float.isFinite(msg.pointers[i].x) || !Float.isFinite(msg.pointers[i].y)) return;
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = msg.pointers[i].pointerId;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = geometry.mapX(msg.pointers[i].x);
            coords[i].y = geometry.mapY(msg.pointers[i].y);
            coords[i].pressure = isTouchEnd ? 0f : (msg.pointers[i].pressure > 0f ? msg.pointers[i].pressure : 1f);
            coords[i].size = isTouchEnd ? 0f : 0.04f;
        }
        long now = SystemClock.uptimeMillis();
        int action = msg.action;
        if (action == OpalCastProtocol.TOUCH_POINTER_DOWN) {
            action = MotionEvent.ACTION_POINTER_DOWN | (msg.actionIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        } else if (action == OpalCastProtocol.TOUCH_POINTER_UP) {
            action = MotionEvent.ACTION_POINTER_UP | (msg.actionIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        }
        if (!s.isInputGeometryCurrent(geometry)) return;
        final long touchDownTs = msg.action == OpalCastProtocol.TOUCH_DOWN || s.touchDownTimeMs <= 0L ? now : s.touchDownTimeMs;
        if (msg.action == OpalCastProtocol.TOUCH_DOWN
                && (s.standalone || s.isMirror())
                && !localHostTextFieldFocusedSupplier.getAsBoolean()
                && services != null) {
            services.focusDisplay(targetDisplayId);
        }
        MotionEvent ev = MotionEvent.obtain(
                touchDownTs,
                now, action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        boolean accepted;
        try {
            Boolean direct = s.directTouch.route(inputRouter, ev, targetDisplayId, targetW, targetH,
                    !s.standalone && !s.isMirror() && s.mouseOwner == 0 && !localHostTextFieldFocusedSupplier.getAsBoolean());
            accepted = direct != null ? direct : inputRouter.injectRawEventToDisplay(ev, targetDisplayId, targetUid, targetW, targetH);
        } finally {
            ev.recycle();
        }
        if (PointerState.updateTouchOwnership(s, msg.action, geometry, now, accepted)) {
            for (int i = 0; i < count; i++) {
                PointerState.recordPoint(s, msg, i, coords[i].x, coords[i].y);
            }
        }
        if (s.touchCancelPending) PointerState.cancelOwnedTouch(s, () -> sendOwnedTouchCancel(s), false);
        if (accepted && s.standalone && msg.action == OpalCastProtocol.TOUCH_UP) {
            scheduleStandaloneImeProbe(s, touchDownTs);
        }
    }

    void handleKeyEvent(ActiveRemoteSession s, OpalCastProtocol.KeyEventMsg msg) {
        if (s == null || s.closed || s.companion || msg == null) return;
        synchronized (s.inputStateLock) {
            handleKeyEventLocked(s, msg);
        }
    }

    private void handleKeyEventLocked(ActiveRemoteSession s, OpalCastProtocol.KeyEventMsg msg) {
        io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot geometry = s.readInputGeometry();
        if (geometry == null) return;
        int targetDisplayId = geometry.displayId;
        s.lastKeyMetaState = msg.metaState;
        int action = (msg.action == OpalCastProtocol.KEY_DOWN) ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP;

        HeldKeyTarget held = s.getHeldKeyTarget(msg.androidKeyCode);
        if (held == null && inputBindingEngine != null) {
            InputBindingEngine.MatchResult match =
                    inputBindingEngine.onKeyEvent(s.bindingHeldState, action, msg.androidKeyCode, msg.metaState, msg.repeatCount);
            if (match.consumed) {
                if (match.actionId != null) {
                    executeInputBindingAction(match.actionId, s);
                }
                return;
            }
        }

        // A held key must repeat/release on its original target even if focus
        // moved to another app or the desktop after DOWN.
        if (held != null) {
            if (action == KeyEvent.ACTION_UP) s.forgetHeldKeyTarget(msg.androidKeyCode);
            injectHeldKey(held, action, msg.metaState, msg.repeatCount);
            return;
        }
        if (action == KeyEvent.ACTION_UP || msg.repeatCount > 0) return;

        if (!s.standalone && !s.isMirror() && !localHostTextFieldFocusedSupplier.getAsBoolean()
                && !isWorkstationShortcut(msg.androidKeyCode, msg.metaState)) {
            WindowSession focused = compositor.getFocusedLiveWindow();
            if (focused != null) {
                HeldKeyTarget target = new HeldKeyTarget(
                        msg.androidKeyCode, focused.windowId, focused.displayId, focused.vdUniqueId,
                        focused.contentWidth, focused.contentHeight, focused.taskId);
                boolean accepted = inputRouter.injectWindowKey(
                        focused, action, msg.androidKeyCode, msg.metaState,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, msg.repeatCount);
                if (accepted) s.rememberHeldKeyTarget(target);
                return;
            }
        }
        if (!s.isInputGeometryCurrent(geometry)) return;
        int targetW = geometry.targetWidth;
        int targetH = geometry.targetHeight;
        String targetUid = geometry.uniqueId;
        inputRouter.invalidateRemoteInputForDisplay(targetDisplayId);
        boolean accepted = inputRouter.injectRawKeyToDisplay(
                targetDisplayId, targetUid, targetW, targetH,
                action, msg.androidKeyCode, msg.metaState, msg.repeatCount, false);
        if (accepted) {
            s.rememberHeldKeyTarget(new HeldKeyTarget(
                    msg.androidKeyCode, -1, targetDisplayId, targetUid, targetW, targetH, -1));
        }
    }

    /**
     * Synthesizes release events for every held key, mouse button, and active touch pointer owned
     * by {@code s} so disconnects and DeX↔Mirror transitions never leave stuck input state on any
     * target display (including {@code OpalWin-*} windows).
     */
    void releaseSessionHeldInput(ActiveRemoteSession s, boolean clearGlobalBindings) {
        if (s == null || s.companion) return;
        synchronized (s.inputStateLock) {
            releaseSessionHeldInputLocked(s, clearGlobalBindings);
        }
    }

    private void releaseSessionHeldInputLocked(ActiveRemoteSession s, boolean clearGlobalBindings) {
        List<HeldKeyTarget> keysToRelease;
        int heldButtons;
        float mouseX, mouseY;
        long mouseDownTs;
        int mouseDispId, mouseW, mouseH;
        String mouseUid;

        keysToRelease = new ArrayList<>(s.heldKeys.values());
        s.heldKeys.clear();
        s.lastKeyMetaState = 0;
        heldButtons = s.mouseButtons;
        mouseX = s.lastMouseX;
        mouseY = s.lastMouseY;
        mouseDownTs = s.mouseDownTimeMs;
        mouseDispId = s.mouseTargetDisplayId;
        mouseUid = s.mouseTargetUniqueId;
        mouseW = s.mouseTargetWidth;
        mouseH = s.mouseTargetHeight;
        if (s.directMouseHit != null) {
            Cleanup.run("direct mouse", () -> inputRouter.cancelDirectRemotePrimary(s.directMouseHit, s.mouseDownTimeMs));
            heldButtons = 0;
        }
        clearMouseState(s);

        for (HeldKeyTarget held : keysToRelease) {
            try {
                injectHeldKey(held, KeyEvent.ACTION_UP, 0, 0);
            } catch (RuntimeException ignored) {
            }
        }

        long now = SystemClock.uptimeMillis();
        if (heldButtons != 0 && mouseDispId >= 0) {
            boolean touchSwipe = heldButtons == InputContract.TRACKPAD_TOUCH_SWIPE;
            MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[]{new MotionEvent.PointerProperties()};
            props[0].id = 0;
            props[0].toolType = touchSwipe ? MotionEvent.TOOL_TYPE_FINGER : MotionEvent.TOOL_TYPE_MOUSE;
            MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[]{new MotionEvent.PointerCoords()};
            coords[0].x = mouseX;
            coords[0].y = mouseY;
            coords[0].pressure = 0f;
            coords[0].size = 0f;
            MotionEvent upEv = MotionEvent.obtain(
                    mouseDownTs > 0L ? mouseDownTs : now, now, MotionEvent.ACTION_CANCEL,
                    1, props, coords, 0, 0, 1f, 1f, 0, 0, touchSwipe ? InputDevice.SOURCE_TOUCHSCREEN : InputDevice.SOURCE_MOUSE, 0);
            try {
                inputRouter.injectRawEventToDisplay(upEv, mouseDispId, mouseUid, mouseW, mouseH);
            } catch (RuntimeException ignored) {
            } finally {
                upEv.recycle();
            }
        }

        Cleanup.run("touch", () -> PointerState.cancelOwnedTouch(s, () -> sendOwnedTouchCancel(s), true));
        Cleanup.run("direct touch", () -> s.directTouch.finish(inputRouter));

        if (clearGlobalBindings) {
            inputRouter.releaseAllHeldKeys();
        }
        s.bindingHeldState.clear();
        if (inputBindingEngine != null && clearGlobalBindings) {
            inputBindingEngine.clearActiveHeldState();
        }
    }

    // The enclosing per-session lock pins the contact snapshot until dispatch returns.
    private boolean sendOwnedTouchCancel(ActiveRemoteSession s) {
        if (s.directTouch.isDirect()) {
            s.directTouch.finish(inputRouter);
            return true;
        }
        int count = s.activeTouchPointers.size();
        if (count < 1 || count > 10 || s.touchTargetDisplayId < 0) return false;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        int i = 0;
        for (Map.Entry<Integer, float[]> entry : s.activeTouchPointers.entrySet()) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = entry.getKey();
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = entry.getValue()[0];
            coords[i].y = entry.getValue()[1];
            i++;
        }
        long now = SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(s.touchDownTimeMs > 0L ? s.touchDownTimeMs : now, now,
                MotionEvent.ACTION_CANCEL, count, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            return inputRouter.injectRawEventToDisplay(cancel, s.touchTargetDisplayId, s.touchTargetUniqueId,
                    s.touchTargetWidth, s.touchTargetHeight);
        } finally {
            cancel.recycle();
        }
    }

    boolean executeInputBindingAction(
            String actionId, ActiveRemoteSession sourceSession) {
        return CastSystemActions.executeInputBindingAction(this, actionId, sourceSession);
    }

    static boolean isWorkstationShortcut(int keyCode, int metaState) {
        return CastSystemActions.isWorkstationShortcut(keyCode, metaState);
    }

    void handleSystemAction(int sessionId, ActiveRemoteSession s, OpalCastProtocol.SystemActionMsg msg) {
        CastSystemActions.handleSystemAction(this, sessionId, s, msg);
    }

    void injectKeyClick(int displayId, String uniqueId, int width, int height, int keyCode) {
        inputRouter.injectRawKeyToDisplay(displayId, uniqueId, width, height, KeyEvent.ACTION_DOWN, keyCode, 0);
        inputRouter.injectRawKeyToDisplay(displayId, uniqueId, width, height, KeyEvent.ACTION_UP, keyCode, 0);
    }
}
