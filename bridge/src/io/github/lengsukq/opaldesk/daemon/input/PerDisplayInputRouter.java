package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.platform.DisplayInputLifecycle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Per-Window VirtualDisplay Input Router.
 *
 * <p>Routes multi-touch, stylus, mouse hover/button/scroll, and key events directly into a
 * target window's isolated {@code displayId} via {@code IInputManager.injectInputEvent}, with
 * automatic fallback to Linux kernel {@code /dev/uhid} ({@link UhidInputDevice}) per display
 * when OEM ROMs restrict {@code INJECT_EVENTS}.
 */
public final class PerDisplayInputRouter implements DisplayInputLifecycle {
    static final long UHID_SETTLE_MS = 120L;
    static final long UHID_RETRY_COOLDOWN_MS = 10_000L;
    static final float TAP_SLOP_PX = 36f;

    /** Callback notified after a clean short tap (ACTION_UP without drag) inside a live window. */
    public interface TapUpListener {
        void onWindowTapUp(int windowId, int displayId, long tapDownUptimeMs, boolean isTouch);
    }

    /** Optional mouse metadata edges must never trigger a backend switch or retry a click. */
    boolean dispatchNativeMouseSupplement(MotionEvent base, WindowSession ws, int action, int button, int buttons) {
        return injectNativeMouseSupplement(base, ws.displayId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight, action, button, buttons);
    }

    /** Shared native edge/hover builder for both remote desktop and app-window injection. */
    public boolean injectNativeMouseSupplement(MotionEvent base, int displayId, String uniqueId, int width, int height,
            int action, int button, int buttons) {
        if (base == null || displayId < 0 || dispatcher.isUsingUhid() || base.getPointerCount() != 1) return false;
        if (action != MotionEvent.ACTION_HOVER_MOVE && action != MotionEvent.ACTION_BUTTON_PRESS
                && action != MotionEvent.ACTION_BUTTON_RELEASE) return false;
        if (action != MotionEvent.ACTION_HOVER_MOVE && Integer.bitCount(button) != 1) return false;
        MotionEvent.PointerProperties prop = new MotionEvent.PointerProperties();
        base.getPointerProperties(0, prop);
        prop.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords coord = new MotionEvent.PointerCoords();
        base.getPointerCoords(0, coord);
        coord.pressure = buttons == 0 ? 0f : 1f;
        coord.size = 0f;
        MotionEvent extra = MotionEvent.obtain(
                action == MotionEvent.ACTION_HOVER_MOVE ? base.getEventTime() : base.getDownTime(),
                base.getEventTime(), action, 1, new MotionEvent.PointerProperties[]{prop},
                new MotionEvent.PointerCoords[]{coord}, base.getMetaState(), buttons, 1f, 1f,
                base.getDeviceId(), 0, InputDevice.SOURCE_MOUSE, 0);
        try {
            if (button != 0) {
                AndroidServices.setActionButton(extra, button);
                if (extra.getActionButton() != button) return false;
            }
            return dispatchToDisplay(extra, displayId, uniqueId, width, height, false);
        } finally {
            extra.recycle();
        }
    }
    final Object motionLock = new Object();
    final Map<Integer, MotionTarget> activeMotions = new HashMap<>();
    private long lastMotionDropLogMs = 0L;
    final java.util.concurrent.atomic.AtomicLong lastMouseRouteLogMs = new java.util.concurrent.atomic.AtomicLong(-5000L);
    final java.util.concurrent.atomic.AtomicLong lastKeyRouteLogMs = new java.util.concurrent.atomic.AtomicLong(-5000L);
    private final java.util.concurrent.atomic.AtomicLong lastRemoteMouseLogMs = new java.util.concurrent.atomic.AtomicLong(-5000L);
    private volatile long sampledRemoteMouseDownTime = -1L;
    private volatile int sampledRemoteMouseDisplay = -1;
    long sampledWindowMouseDownTime = -1L;
    int sampledWindowMouseDisplay = -1;

    /** Sample a complete remote sequence; no pointer coordinates or input text are logged. */
    public void logRemoteMouseEdge(int displayId, int action, long downTime, boolean accepted, boolean nativeEdgeAccepted) {
        if (action == MotionEvent.ACTION_DOWN) {
            long now = SystemClock.uptimeMillis();
            long previous = lastRemoteMouseLogMs.get();
            if (now - previous >= 5000L && lastRemoteMouseLogMs.compareAndSet(previous, now)) {
                sampledRemoteMouseDownTime = downTime;
                sampledRemoteMouseDisplay = displayId;
            }
        }
        boolean sampled = sampledRemoteMouseDownTime == downTime && sampledRemoteMouseDisplay == displayId;
        if (sampled) {
            System.out.println("OPALDESK_REMOTE_MOUSE_EDGE displayId=" + displayId + " action=" + action
                    + " downTime=" + downTime + " accepted=" + accepted + " nativeEdge=" + nativeEdgeAccepted
                    + " backend=" + dispatcher.getLastInjectStatus());
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) sampledRemoteMouseDownTime = -1L;
        }
    }

    // Record only sampled initial edges: never log key codes, typed text or coordinates.
    boolean logInitialInputRoute(WindowSession ws, String kind, String route, boolean accepted,
            java.util.concurrent.atomic.AtomicLong lastLog) {
        long now = SystemClock.uptimeMillis();
        long previous = lastLog.get();
        if (now - previous < 5000L || !lastLog.compareAndSet(previous, now)) return false;
        System.out.println("OPALDESK_INPUT_ROUTE kind=" + kind + " wid=" + ws.windowId
                + " displayId=" + ws.displayId + " focused=" + ws.focused
                + " taskConfirmed=" + (ws.taskConfirmedDisplayId == ws.displayId)
                + " localIme=" + localImeActive + " route=" + route
                + " backend=" + dispatcher.getLastInjectStatus() + " accepted=" + accepted);
        return true;
    }



    public void releaseLocalInputSequences() {
        releaseGuardedKeys(-1);
        cancelLocalMotions(-1);
    }

    /** Resize invalidates only contacts in this display's old coordinate space. */
    @Override
    public void cancelMotionsForDisplay(int displayId) {
        if (displayId > 0) cancelLocalMotions(displayId);
    }

    void logMotionDrop(WindowSession ws, int action, String reason) {
        long now = SystemClock.uptimeMillis();
        if (lastMotionDropLogMs == 0 || now - lastMotionDropLogMs >= 1000L) {
            lastMotionDropLogMs = now;
            System.err.println("OPALDESK_MOTION_DROP wid=" + ws.windowId + " displayId="
                    + ws.displayId + " action=" + action + " reason=" + reason);
        }
    }

    void cancelLocalMotions(int displayId) {
        synchronized (motionLock) {
            java.util.Iterator<Map.Entry<Integer, MotionTarget>> iterator = activeMotions.entrySet().iterator();
            while (iterator.hasNext()) {
                MotionTarget motion = iterator.next().getValue();
                if (displayId > 0 && motion.target.display != displayId) continue;
                iterator.remove();
                try {
                    WindowSession ws = motion.target.window;
                    if (motion.target.matches(ws)) {
                        motion.event.setAction(MotionEvent.ACTION_CANCEL);
                        if (motion.raw) dispatcher.dispatchPinned(motion.event, motion.target.display,
                                motion.target.unique, motion.width, motion.height, motion.uhid);
                        else dispatchToDisplay(motion.event, ws.displayId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight);
                    }
                } finally { motion.event.recycle(); }
            }
            if (activeMotions.isEmpty()) {
                lastDownWinId = -1;
                activeSideNavMouseSuppression = false;
            }
        }
    }

    /**
     * Callback invoked synchronously BEFORE {@code ACTION_DOWN} or {@code KeyEvent} is injected
     * into a DeX {@code VirtualDisplay}, allowing {@code DexImeManager} to reclaim
     * {@code OpalDeskImeService} immediately if Display 0 had temporarily borrowed the phone IME.
     */
    public interface DexInteractionListener {
        void onDexDisplayInteraction(int displayId, boolean isTouch);
    }

    /** Callback notified whenever effective input injection status changes (SYSTEM / UHID / BLOCKED). */
    public interface InjectStatusListener {
        void onInjectStatusChanged(int newStatus);
    }

    final AndroidServices services;
    final DaemonConfig config;
    final InputFallbackDispatcher dispatcher;
    final Object uhidLock = new Object();
    final Map<Integer, UhidInputDevice> uhidByDisplay = new HashMap<>();
    final Map<Integer, Long> uhidBlockedUntilMs = new HashMap<>();
    final Map<Integer, UhidInputDevice> uhidKeyboardByDisplay = new HashMap<>();
    final Map<Integer, Long> uhidKbdBlockedUntilMs = new HashMap<>();

    volatile boolean localImeActive = false;
    private volatile boolean physicalKeyboardConnected = false;
    private volatile java.util.function.BooleanSupplier hostMouseAnchoredProvider;
    volatile int lastKeyTargetDisplayId = -1;
    final Object guardedKeyLock = new Object();
    final AcceptedKeySequences<KeyTarget> guardedKeys = new AcceptedKeySequences<>();



    public boolean injectGuardedWindowKey(WindowSession ws, int action, int keyCode, int metaState,
            int deviceId, int scanCode, int repeatCount, int displayId, int taskId, String uniqueId) {
        return injectGuardedWindowKeyInternal(ws, action, keyCode, metaState, deviceId, scanCode, repeatCount,
                displayId, taskId, uniqueId, null);
    }

    public boolean injectGuardedNativeWindowKey(WindowSession ws, KeyEvent event, int displayId, int taskId, String uniqueId) {
        if (event == null || event.getDownTime() > event.getEventTime()
                || (event.getAction() != KeyEvent.ACTION_DOWN && event.getAction() != KeyEvent.ACTION_UP)) return false;
        return injectGuardedWindowKeyInternal(ws, event.getAction(), event.getKeyCode(), event.getMetaState(),
                event.getDeviceId(), event.getScanCode(), event.getRepeatCount(), displayId, taskId,
                uniqueId == null ? "" : uniqueId, event);
    }

    private boolean injectGuardedWindowKeyInternal(WindowSession ws, int action, int keyCode, int metaState,
            int deviceId, int scanCode, int repeatCount, int displayId, int taskId, String uniqueId, KeyEvent nativeEvent) {
        return WindowKeyInjection.injectGuardedWindowKeyInternal(this, ws, action, keyCode, metaState, deviceId,
                scanCode, repeatCount, displayId, taskId, uniqueId, nativeEvent);
    }

    void releaseGuardedKey(AcceptedKeySequences.Key key, KeyTarget target) {
        // Never inject into a recycled display. Resource teardown closes the old UHID device.
        if (!target.matches(target.window)) return;
        if (target.nativeDown != null) {
            KeyEvent up = KeyEvent.changeAction(KeyEvent.changeTimeRepeat(target.nativeDown,
                    SystemClock.uptimeMillis(), 0), KeyEvent.ACTION_UP);
            dispatcher.dispatchPinned(up, target.display, target.unique,
                    target.window.contentWidth, target.window.contentHeight, false);
            return;
        }
        injectWindowKey(target.window, KeyEvent.ACTION_UP, key.code, 0, key.device, key.scan, 0);
    }

    void releaseGuardedKeys(int displayId) {
        synchronized (guardedKeyLock) {
            for (Map.Entry<AcceptedKeySequences.Key, KeyTarget> entry :
                    guardedKeys.drain(target -> displayId <= 0 || target.display == displayId)) {
                releaseGuardedKey(entry.getKey(), entry.getValue());
            }
        }
    }
    volatile TapUpListener tapUpListener;
    private volatile DexInteractionListener dexInteractionListener;

    int lastDownWinId = -1;
    float lastDownX = 0f;
    float lastDownY = 0f;
    long lastDownUptimeMs = 0L;
    boolean lastDownIsTouch = false;
    boolean tapMovedTooFar = false;
    volatile boolean activeSideNavMouseSuppression = false;
    int lastHoverPrimeDisplayId = -1;
    float lastHoverPrimeX = Float.NaN;
    float lastHoverPrimeY = Float.NaN;
    long lastHoverPrimeUptimeMs = 0L;

    public PerDisplayInputRouter(AndroidServices services, DaemonConfig config) {
        this.services = services;
        this.config = config;
        this.dispatcher = new InputFallbackDispatcher(config, new InputFallbackDispatcher.BackendAdapter() {
            @Override
            public boolean isSystemInjectorAvailable() {
                return services != null && services.hasSystemInputInjector();
            }

            @Override
            public boolean injectViaSystem(Object ev, int displayId) throws Exception {
                if (services == null || !(ev instanceof InputEvent)) return false;
                InputEvent ie = (InputEvent) ev;
                // Never let a display-targeted injection silently land on the
                // source/default display if this ROM hides setDisplayId.
                if (services.setDisplayIdMethod == null) return false;
                services.setDisplayIdMethod.invoke(ie, displayId);
                return services.invokeSystemInjectInputEvent(ie, 0);
            }

            @Override
            public boolean injectViaUhid(Object ev, int displayId, String vdUniqueId, int dispW, int dispH) {
                if (!(ev instanceof InputEvent)) return false;
                return PerDisplayInputRouter.this.injectViaUhid((InputEvent) ev, displayId, vdUniqueId, dispW, dispH);
            }
        });
    }

    public void setTapUpListener(TapUpListener listener) {
        this.tapUpListener = listener;
    }

    public void setDexInteractionListener(DexInteractionListener listener) {
        this.dexInteractionListener = listener;
    }

    void notifyDexInteraction(int displayId, boolean isTouch) {
        DexInteractionListener listener = this.dexInteractionListener;
        if (listener != null && displayId > 0) {
            try {
                listener.onDexDisplayInteraction(displayId, isTouch);
            } catch (RuntimeException ignored) {
            }
        }
    }

    public void setInjectStatusListener(InjectStatusListener listener) {
        this.dispatcher.setStatusListener(listener != null ? listener::onInjectStatusChanged : null);
    }

    public void setLocalImeActive(boolean active) {
        this.localImeActive = active;
        if (active) {
            releaseAllHeldKeys();
        }
    }

    public boolean isLocalImeActive() {
        return localImeActive;
    }

    public void setPhysicalKeyboardConnected(boolean connected) {
        this.physicalKeyboardConnected = connected;
    }

    public void setHostMouseAnchoredProvider(java.util.function.BooleanSupplier provider) {
        this.hostMouseAnchoredProvider = provider;
    }

    public boolean isPhysicalKeyboardConnected() {
        return physicalKeyboardConnected;
    }

    public int getLastInjectStatus() {
        return dispatcher.getLastInjectStatus();
    }

    public int onInputBackendConfigChanged(int mode) {
        synchronized (uhidLock) {
            uhidBlockedUntilMs.clear();
            uhidKbdBlockedUntilMs.clear();
        }
        return dispatcher.onInputBackendConfigChanged(mode, this::releaseAllDisplays);
    }

    /** Automation uses the ordinary per-display route, with a stricter target/idle gate. */
    public boolean injectAutomationTap(WindowSession ws, int displayId, int taskId, String uniqueId,
            int width, int height, float x, float y) {
        if (!automationTapTargetMatches(ws, displayId, taskId, uniqueId, width, height) ||
                !Float.isFinite(x) || !Float.isFinite(y) || x < 0 || y < 0 || x >= width || y >= height) return false;
        synchronized (motionLock) {
            if (!activeMotions.isEmpty()) return false;
        }
        long down = SystemClock.uptimeMillis();
        int[] ids = new int[]{0};
        int[] tools = new int[]{MotionEvent.TOOL_TYPE_FINGER};
        float[] xs = new float[]{x}, ys = new float[]{y};
        AutomationTapTarget target = new AutomationTapTarget(displayId, taskId, uniqueId, width, height);
        boolean accepted = injectWindowMotion(ws, MotionEvent.ACTION_DOWN, down, down,
                InputDevice.SOURCE_TOUCHSCREEN, 0, 0, 0, 0, ids, tools, xs, ys, new float[]{1f}, 0, null, null, target, null, null, null);
        if (!accepted) return false;
        boolean completed = injectWindowMotion(ws, MotionEvent.ACTION_UP, down, SystemClock.uptimeMillis(),
                InputDevice.SOURCE_TOUCHSCREEN, 0, 0, 0, 0, ids, tools, xs, ys, new float[]{0f}, 0, null, null, target, null, null, null);
        if (!completed) {
            synchronized (motionLock) {
                MotionTarget current = activeMotions.get(displayId);
                if (current != null && current.target.matches(ws) && current.event.getDownTime() == down) {
                    cancelLocalMotions(displayId);
                }
            }
        }
        return completed;
    }

    private static boolean automationTapTargetMatches(WindowSession ws, int displayId, int taskId,
            String uniqueId, int width, int height) {
        return ws != null && ws.isLive() && ws.focused && taskId > 0 && uniqueId != null && !uniqueId.isEmpty()
                && ws.displayId == displayId && ws.taskId == taskId && ws.taskConfirmedDisplayId == displayId
                && uniqueId.equals(ws.vdUniqueId) && ws.contentWidth == width && ws.contentHeight == height;
    }

    static final class AutomationTapTarget {
        final int display, task, width, height;
        final String unique;
        AutomationTapTarget(int display, int task, String unique, int width, int height) {
            this.display = display; this.task = task; this.unique = unique; this.width = width; this.height = height;
        }
        boolean matches(WindowSession ws) {
            return automationTapTargetMatches(ws, display, task, unique, width, height);
        }
    }

    public boolean injectWindowMotion(
            WindowSession ws,
            int action,
            long downTime,
            long eventTime,
            int source,
            int buttonState,
            int actionButton,
            float hScroll,
            float vScroll,
            int[] pointerIds,
            int[] toolTypes,
            float[] xs,
            float[] ys,
            float[] pressures) {
        return injectWindowMotion(
                ws, action, downTime, eventTime, source, buttonState, actionButton,
                hScroll, vScroll, pointerIds, toolTypes, xs, ys, pressures, 0, null, null);
    }

    public boolean injectWindowMotion(
            WindowSession ws,
            int action,
            long downTime,
            long eventTime,
            int source,
            int buttonState,
            int actionButton,
            float hScroll,
            float vScroll,
            int[] pointerIds,
            int[] toolTypes,
            float[] xs,
            float[] ys,
            float[] pressures,
            int motionFlags,
            float[] touchMajors,
            float[] touchMinors) {
        return injectWindowMotion(ws, action, downTime, eventTime, source, buttonState, actionButton,
                hScroll, vScroll, pointerIds, toolTypes, xs, ys, pressures, motionFlags, touchMajors, touchMinors, null, null, null, null);
    }

    public boolean injectWindowMotion(WindowSession ws, int action, long downTime, long eventTime,
            int source, int buttonState, int actionButton, float hScroll, float vScroll,
            int[] pointerIds, int[] toolTypes, float[] xs, float[] ys, float[] pressures,
            int motionFlags, float[] touchMajors, float[] touchMinors, float[] penAxes,
            long[] penTimes, float[] penHistory) {
        return injectWindowMotion(ws, action, downTime, eventTime, source, buttonState, actionButton,
                hScroll, vScroll, pointerIds, toolTypes, xs, ys, pressures, motionFlags, touchMajors, touchMinors, null, penAxes, penTimes, penHistory);
    }

    private boolean injectWindowMotion(WindowSession ws, int action, long downTime, long eventTime,
            int source, int buttonState, int actionButton, float hScroll, float vScroll,
            int[] pointerIds, int[] toolTypes, float[] xs, float[] ys, float[] pressures,
            int motionFlags, float[] touchMajors, float[] touchMinors, AutomationTapTarget automation, float[] penAxes,
            long[] penTimes, float[] penHistory) {
        return WindowMotionInjection.injectWindowMotion(this, ws, action, downTime, eventTime, source, buttonState,
                actionButton, hScroll, vScroll, pointerIds, toolTypes, xs, ys, pressures, motionFlags, touchMajors,
                touchMinors, automation, penAxes, penTimes, penHistory);
    }

    public boolean injectWindowKey(WindowSession ws, int action, int keyCode, int metaState) {
        return injectWindowKey(ws, action, keyCode, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0);
    }

    public boolean injectWindowKey(
            WindowSession ws,
            int action,
            int keyCode,
            int metaState,
            int deviceId,
            int scanCode,
            int repeatCount) {
        return injectWindowKeyInternal(ws, action, keyCode, metaState, deviceId, scanCode, repeatCount, null);
    }

    boolean injectWindowKeyInternal(WindowSession ws, int action, int keyCode, int metaState,
            int deviceId, int scanCode, int repeatCount, KeyEvent nativeEvent) {
        return WindowKeyInjection.injectWindowKeyInternal(this, ws, action, keyCode, metaState, deviceId, scanCode,
                repeatCount, nativeEvent);
    }

    /** Pre-warms a display-bound kernel UHID keyboard on a background thread so keystroke #1 has zero settle pause. */
    public void prewarmKeyboardForDisplay(int displayId, String vdUniqueId) {
        if (displayId <= 0 || vdUniqueId == null || vdUniqueId.isEmpty()) return;
        int backendMode = (config != null) ? config.getInputBackendMode() : 0;
        if (!MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(backendMode, true, true)) return;
        ensureUhidKeyboardDevice(displayId, vdUniqueId);
    }

    /** Releases held modifier/key state across all open UHID keyboards (prevents stuck Alt/Ctrl on focus switch). */
    public void releaseAllHeldKeys() {
        releaseGuardedKeys(-1);
        ArrayList<UhidInputDevice> devs = new ArrayList<>();
        synchronized (uhidLock) {
            devs.addAll(uhidByDisplay.values());
            devs.addAll(uhidKeyboardByDisplay.values());
        }
        for (UhidInputDevice d : devs) {
            if (d != null) {
                d.releaseAllKeys();
            }
        }
    }

    public void releaseHeldKeysOnDisplay(int displayId) {
        if (displayId <= 0) return;
        releaseGuardedKeys(displayId);
        UhidInputDevice fullDev;
        UhidInputDevice kbdDev;
        synchronized (uhidLock) {
            fullDev = uhidByDisplay.get(displayId);
            kbdDev = uhidKeyboardByDisplay.get(displayId);
        }
        if (fullDev != null) fullDev.releaseAllKeys();
        if (kbdDev != null) kbdDev.releaseAllKeys();
    }

    public boolean sendBackToWindow(WindowSession ws) {
        if (ws == null || !ws.isLive() || ws.displayId <= 0) return false;
        boolean down = injectWindowKey(ws, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0);
        boolean up = injectWindowKey(ws, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0);
        return down || up;
    }

    public boolean supportsNativeWindowMotion() {
        return services != null && services.setDisplayIdMethod != null && services.hasSystemInputInjector();
    }

    /** Validate the borrowed native event without reconstructing or normalizing it. */
    public boolean isValidNativeWindowMotion(MotionEvent event) {
        return WindowMotionInjection.isValidNativeWindowMotion(this, event);
    }

    /** True pass-through of the Android framework event across the compositor boundary.
     * Preserve the actual edges, history, axes, source and flags. Never synthesize a second click. */
    public boolean injectNativeWindowMotion(WindowSession ws, MotionEvent event, int viewW, int viewH, int cropTop) {
        return WindowMotionInjection.injectNativeWindowMotion(this, ws, event, viewW, viewH, cropTop);
    }

    public boolean isUsingUhid() {
        return dispatcher.isUsingUhid();
    }

    static final class PublishedRemoteInput {
        final io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine compositor;
        final RemoteInputHitMap hit;
        PublishedRemoteInput(io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine compositor, RemoteInputHitMap hit) {
            this.compositor = compositor; this.hit = hit;
        }
    }
    final java.util.concurrent.atomic.AtomicReference<PublishedRemoteInput> remoteInputHitMap =
            new java.util.concurrent.atomic.AtomicReference<>();

    public void publishRemoteInputHitMap(io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine compositor,
            RemoteInputHitMap hit) {
        if (hit.validGeometry()) remoteInputHitMap.set(new PublishedRemoteInput(compositor, hit));
        else clearRemoteInputHitMap(hit.generation);
    }

    public void clearRemoteInputHitMap(long generation) {
        remoteInputHitMap.updateAndGet(p -> p != null && p.hit.generation == generation ? null : p);
    }

    /** A desktop action can open an overlay; discard its last published geometry immediately. */
    public void invalidateRemoteInputForDisplay(int displayId) {
        remoteInputHitMap.updateAndGet(p -> p != null && p.hit.desktopDisplay == displayId ? null : p);
    }

    public RemoteInputHitMap resolveDirectRemotePrimary(int displayId, int width, int height, float x, float y) {
        if (config.isMouseTouchCompatibility()) return null;
        return resolveDirectRemoteTouch(displayId, width, height, x, y);
    }

    public RemoteInputHitMap resolveDirectRemoteTouch(int displayId, int width, int height, float x, float y) {
        return DirectRemoteInjection.resolveDirectRemoteTouch(this, displayId, width, height, x, y);
    }

    /** Keyboard ownership follows the renderer-approved focused window, not pointer coordinates. */
    public RemoteInputHitMap resolveDirectRemoteKey(int display, int width, int height) {
        return DirectRemoteInjection.resolveDirectRemoteKey(this, display, width, height);
    }

    public Boolean dispatchDirectRemoteKeyDown(RemoteInputHitMap hit, int keyCode, int metaState) {
        return DirectRemoteInjection.dispatchDirectRemoteKeyDown(this, hit, keyCode, metaState);
    }

    /** The protocol already created a touchscreen MotionEvent. Map it once and preserve every pointer. */
    public Boolean dispatchDirectRemoteTouch(RemoteInputHitMap hit, MotionEvent event) {
        return DirectRemoteInjection.dispatchDirectRemoteTouch(this, hit, event);
    }

    public void cancelDirectRemoteTouch(RemoteInputHitMap hit, long downTime) {
        DirectRemoteInjection.cancelDirectRemoteTouch(this, hit, downTime);
    }

    /** Use the same window mouse pipeline for direct protocol input. No desktop injection on this route. */
    public Boolean dispatchDirectRemoteMouse(RemoteInputHitMap hit, MotionEvent event, int previousButtons, boolean synthesizeEdges) {
        return DirectRemoteInjection.dispatchDirectRemoteMouse(this, hit, event, previousButtons, synthesizeEdges);
    }

    public void cancelDirectRemotePrimary(RemoteInputHitMap hit, long downTime) {
        DirectRemoteInjection.cancelDirectRemotePrimary(this, hit, downTime);
    }

    /** null means route through the desktop; false means injection was attempted, never retry elsewhere. */
    private Boolean tryDirectRemoteScroll(MotionEvent event, int displayId, int width, int height) {
        return DirectRemoteInjection.tryDirectRemoteScroll(this, event, displayId, width, height);
    }

    /** Supplemental native button edge: failure must not switch a working mouse stream to UHID.
     * The caller separately sends MOVE with the button state on the ordinary dispatch path. */
    public boolean tryNativeMouseButtonEdge(MotionEvent event, int displayId, String uniqueId, int width, int height) {
        return DirectRemoteInjection.tryNativeMouseButtonEdge(this, event, displayId, uniqueId, width, height);
    }

    /** Direct display-targeted motion injection for remote OpalCast sessions (supports Display 0 for Mirror mode). */
    public boolean injectRawEventToDisplay(InputEvent ev, int displayId, String vdUniqueId, int dispW, int dispH) {
        if (ev == null || displayId < 0) return false;
        boolean isPassiveHover = false;
        if (ev instanceof MotionEvent) {
            MotionEvent me = (MotionEvent) ev;
            int masked = me.getActionMasked();
            if (masked == MotionEvent.ACTION_SCROLL) {
                Boolean direct = tryDirectRemoteScroll(me, displayId, dispW, dispH);
                if (direct != null) return direct;
            }
            if (masked == MotionEvent.ACTION_DOWN) invalidateRemoteInputForDisplay(displayId);
            isPassiveHover = MouseRoutingPolicy.isPassiveHoverAction(masked);
            if (isPassiveHover && dispatcher.isUsingUhid()) {
                return true;
            }
            if (displayId > 0 && masked == MotionEvent.ACTION_DOWN) {
                boolean isMouse = (me.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
                notifyDexInteraction(displayId, !isMouse);
            }
        }
        return dispatchToDisplay(ev, displayId, vdUniqueId, dispW, dispH, !isPassiveHover);
    }

    /** Direct display-targeted key injection for remote OpalCast sessions (supports Display 0 for Mirror mode). */
    public boolean injectRawKeyToDisplay(
            int displayId, String vdUniqueId, int dispW, int dispH, int action, int keyCode, int metaState) {
        return injectRawKeyToDisplay(displayId, vdUniqueId, dispW, dispH, action, keyCode, metaState, 0, false);
    }

    /** Direct display-targeted key injection with optional /dev/uhid physical keyboard routing. */
    public boolean injectRawKeyToDisplay(
            int displayId,
            String vdUniqueId,
            int dispW,
            int dispH,
            int action,
            int keyCode,
            int metaState,
            boolean preferPhysicalUhid) {
        return injectRawKeyToDisplay(
                displayId, vdUniqueId, dispW, dispH, action, keyCode, metaState, 0, preferPhysicalUhid);
    }

    /** Direct display-targeted key injection preserving repeat count and guarding Display 0 local IME focus. */
    public boolean injectRawKeyToDisplay(
            int displayId,
            String vdUniqueId,
            int dispW,
            int dispH,
            int action,
            int keyCode,
            int metaState,
            int repeatCount,
            boolean preferPhysicalUhid) {
        return injectRawKeyToDisplay(displayId, vdUniqueId, dispW, dispH, action, keyCode, metaState, repeatCount, preferPhysicalUhid, true);
    }

    /** Held-key releases/repeats target the original display without changing focus or keyboard ownership. */
    public boolean injectHeldKeyToDisplay(int displayId, String vdUniqueId, int dispW, int dispH,
            int action, int keyCode, int metaState, int repeatCount) {
        if (displayId < 0) return false;
        String current = services.getDisplayUniqueId(displayId);
        if (vdUniqueId != null && !vdUniqueId.isEmpty() && current != null && !current.isEmpty()
                && !vdUniqueId.equals(current)) return false;
        return injectRawKeyToDisplay(displayId, vdUniqueId, dispW, dispH, action, keyCode, metaState, repeatCount, false, false);
    }

    private boolean injectRawKeyToDisplay(int displayId, String vdUniqueId, int dispW, int dispH,
            int action, int keyCode, int metaState, int repeatCount, boolean preferPhysicalUhid, boolean focus) {
        if (displayId < 0) return false;
        if (focus && displayId > 0 && action == KeyEvent.ACTION_DOWN) {
            notifyDexInteraction(displayId, false);
        }
        if (focus && (displayId == 0 || MouseRoutingPolicy.shouldFocusWindowDisplayOnKeyInjection(localImeActive))) {
            services.focusDisplay(displayId);
        }
        long now = SystemClock.uptimeMillis();
        KeyEvent ev = new KeyEvent(
                now, now, action, keyCode, Math.max(0, repeatCount), metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
        boolean hasUid = displayId > 0 && vdUniqueId != null && !vdUniqueId.isEmpty();
        int backendMode = (config != null) ? config.getInputBackendMode() : 0;
        if (preferPhysicalUhid && MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(backendMode, true, hasUid)) {
            if (injectKeyViaUhid(ev, displayId, vdUniqueId)) {
                return true;
            }
        }
        return dispatchToDisplay(ev, displayId, vdUniqueId, dispW, dispH);
    }

    @Override
    public void releaseDisplayResources(int displayId) {
        DisplayInputDevices.releaseDisplayResources(this, displayId);
    }

    /** Closes all standalone keyboard-only UHID devices when no physical keyboard remains connected. */
    public void releasePhysicalKeyboardUhidDevices() {
        DisplayInputDevices.releasePhysicalKeyboardUhidDevices(this);
    }

    public void releaseAllDisplays() {
        DisplayInputDevices.releaseAllDisplays(this);
    }

    boolean dispatchToDisplay(InputEvent ev, int displayId, String vdUniqueId, int dispW, int dispH) {
        return dispatcher.dispatch(ev, displayId, vdUniqueId, dispW, dispH, true);
    }

    boolean dispatchToDisplay(
            InputEvent ev,
            int displayId,
            String vdUniqueId,
            int dispW,
            int dispH,
            boolean allowAutoUhidFallback) {
        return dispatcher.dispatch(ev, displayId, vdUniqueId, dispW, dispH, allowAutoUhidFallback);
    }

    private boolean injectViaUhid(InputEvent ev, int displayId, String vdUniqueId, int dispW, int dispH) {
        UhidInputDevice dev = ensureUhidDevice(displayId, vdUniqueId);
        return dev != null && dev.injectInputEvent(ev, Math.max(2, dispW), Math.max(2, dispH));
    }

    boolean injectKeyViaUhid(KeyEvent ev, int displayId, String vdUniqueId) {
        UhidInputDevice dev = ensureUhidKeyboardDevice(displayId, vdUniqueId);
        return dev != null && dev.injectInputEvent(ev, 2, 2);
    }

    private UhidInputDevice ensureUhidKeyboardDevice(int displayId, String vdUniqueId) {
        return DisplayInputDevices.ensureUhidKeyboardDevice(this, displayId, vdUniqueId);
    }

    private UhidInputDevice ensureUhidDevice(int displayId, String vdUniqueId) {
        return DisplayInputDevices.ensureUhidDevice(this, displayId, vdUniqueId);
    }

    static boolean sameUniqueId(String a, String b) {
        return (a == null && b == null) || (a != null && a.equals(b));
    }
}
