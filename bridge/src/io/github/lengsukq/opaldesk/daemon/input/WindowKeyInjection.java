package io.github.lengsukq.opaldesk.daemon.input;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

final class WindowKeyInjection {
    private WindowKeyInjection() {}

    static boolean injectGuardedWindowKeyInternal(PerDisplayInputRouter self, WindowSession ws, int action, int keyCode, int metaState,
            int deviceId, int scanCode, int repeatCount, int displayId, int taskId, String uniqueId, KeyEvent nativeEvent) {
        synchronized (self.guardedKeyLock) {
            AcceptedKeySequences.Key key = new AcceptedKeySequences.Key(deviceId, keyCode, scanCode);
            KeyTarget previous = self.guardedKeys.get(key);
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                if (previous != null) {
                    self.guardedKeys.finish(key);
                    self.releaseGuardedKey(key, previous);
                }
                if (ws == null || !ws.isLive() || ws.displayId != displayId || ws.taskId != taskId ||
                        (!uniqueId.isEmpty() && !uniqueId.equals(ws.vdUniqueId))) return false;
                KeyTarget target = new KeyTarget(ws, nativeEvent);
                boolean accepted = self.injectWindowKeyInternal(ws, action, keyCode, metaState, deviceId, scanCode, repeatCount, nativeEvent);
                if (accepted && target.matches(ws)) self.guardedKeys.accept(key, target);
                return accepted;
            }
            if (previous == null) return false;
            if (!previous.matches(ws) || previous.display != displayId || previous.task != taskId ||
                    (previous.nativeDown != null) != (nativeEvent != null) ||
                    (!uniqueId.isEmpty() && !uniqueId.equals(previous.unique))) {
                self.guardedKeys.finish(key);
                self.releaseGuardedKey(key, previous);
                return false;
            }
            if (action == KeyEvent.ACTION_UP) self.guardedKeys.finish(key);
            else if (action != KeyEvent.ACTION_DOWN) return false;
            return self.injectWindowKeyInternal(ws, action, keyCode, metaState, deviceId, scanCode, repeatCount, nativeEvent);
        }
    }

    static boolean injectWindowKeyInternal(PerDisplayInputRouter self, WindowSession ws, int action, int keyCode, int metaState,
            int deviceId, int scanCode, int repeatCount, KeyEvent nativeEvent) {
        if (ws == null || !ws.isLive() || ws.displayId <= 0) return false;
        if (action != KeyEvent.ACTION_UP
                && MouseRoutingPolicy.shouldDropWindowKeyInjectionDuringLocalIme(self.localImeActive, deviceId)) {
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                self.logInitialInputRoute(ws, "key", "local-ime-suppressed", false, self.lastKeyRouteLogMs);
            }
            return false;
        }
        ws.lastActiveAtMs = System.currentTimeMillis();
        boolean initialDown = action == KeyEvent.ACTION_DOWN && repeatCount == 0;
        if (initialDown) {
            self.notifyDexInteraction(ws.displayId, false);
            int prevDisplay = self.lastKeyTargetDisplayId;
            if (prevDisplay > 0 && prevDisplay != ws.displayId) {
                self.releaseHeldKeysOnDisplay(prevDisplay);
            }
            self.lastKeyTargetDisplayId = ws.displayId;
            if (MouseRoutingPolicy.shouldFocusWindowDisplayOnKeyInjection(self.localImeActive)) {
                self.services.focusDisplay(ws.displayId);
            }
        }
        long now = SystemClock.uptimeMillis();
        if (nativeEvent != null) {
            boolean accepted = self.dispatcher.dispatchPinned(nativeEvent, ws.displayId, ws.vdUniqueId,
                    ws.contentWidth, ws.contentHeight, false);
            if (initialDown) self.logInitialInputRoute(ws, "key", "native-parcel", accepted, self.lastKeyRouteLogMs);
            return accepted;
        }
        int effDeviceId = (deviceId > 0) ? deviceId : KeyCharacterMap.VIRTUAL_KEYBOARD;
        int effRepeat = Math.max(0, repeatCount);
        KeyEvent ev = new KeyEvent(
                now, now, action, keyCode, effRepeat, metaState,
                effDeviceId, Math.max(0, scanCode), KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);

        boolean hasUid = ws.vdUniqueId != null && !ws.vdUniqueId.isEmpty();
        boolean isPhysicalKey = deviceId > 0;
        int backendMode = (self.config != null) ? self.config.getInputBackendMode() : 0;
        if (MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(backendMode, isPhysicalKey, hasUid)) {
            if (self.injectKeyViaUhid(ev, ws.displayId, ws.vdUniqueId)) {
                if (initialDown) self.logInitialInputRoute(ws, "key", "physical-uhid", true, self.lastKeyRouteLogMs);
                return true;
            }
        }
        boolean accepted = self.dispatchToDisplay(ev, ws.displayId, ws.vdUniqueId, ws.contentWidth, ws.contentHeight);
        if (initialDown) self.logInitialInputRoute(ws, "key", "configured-backend", accepted, self.lastKeyRouteLogMs);
        return accepted;
    }

}
