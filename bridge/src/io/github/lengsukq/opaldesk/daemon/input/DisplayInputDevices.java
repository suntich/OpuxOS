package io.github.lengsukq.opaldesk.daemon.input;

import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;

import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.UHID_RETRY_COOLDOWN_MS;
import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.UHID_SETTLE_MS;
import static io.github.lengsukq.opaldesk.daemon.input.PerDisplayInputRouter.sameUniqueId;

final class DisplayInputDevices {
    private DisplayInputDevices() {}

    static void releaseDisplayResources(PerDisplayInputRouter self, int displayId) {
        self.releaseGuardedKeys(displayId);
        self.cancelLocalMotions(displayId);
        UhidInputDevice dev;
        UhidInputDevice kbdDev;
        synchronized (self.uhidLock) {
            dev = self.uhidByDisplay.remove(displayId);
            self.uhidBlockedUntilMs.remove(displayId);
            kbdDev = self.uhidKeyboardByDisplay.remove(displayId);
            self.uhidKbdBlockedUntilMs.remove(displayId);
        }
        if (dev != null) {
            dev.close();
        }
        if (kbdDev != null) {
            kbdDev.close();
        }
    }

    static void releasePhysicalKeyboardUhidDevices(PerDisplayInputRouter self) {
        self.releaseGuardedKeys(-1);
        ArrayList<UhidInputDevice> kbds;
        synchronized (self.uhidLock) {
            self.uhidKbdBlockedUntilMs.clear();
            if (self.uhidKeyboardByDisplay.isEmpty()) return;
            kbds = new ArrayList<>(self.uhidKeyboardByDisplay.values());
            self.uhidKeyboardByDisplay.clear();
        }
        for (UhidInputDevice d : kbds) {
            d.close();
        }
    }

    static void releaseAllDisplays(PerDisplayInputRouter self) {
        self.releaseGuardedKeys(-1);
        self.cancelLocalMotions(-1);
        ArrayList<UhidInputDevice> all = new ArrayList<>();
        synchronized (self.uhidLock) {
            self.uhidBlockedUntilMs.clear();
            self.uhidKbdBlockedUntilMs.clear();
            all.addAll(self.uhidByDisplay.values());
            all.addAll(self.uhidKeyboardByDisplay.values());
            self.uhidByDisplay.clear();
            self.uhidKeyboardByDisplay.clear();
        }
        for (UhidInputDevice d : all) {
            d.close();
        }
    }

    static UhidInputDevice ensureUhidKeyboardDevice(PerDisplayInputRouter self, int displayId, String vdUniqueId) {
        boolean newlyOpened = false;
        UhidInputDevice dev;
        synchronized (self.uhidLock) {
            UhidInputDevice full = self.uhidByDisplay.get(displayId);
            if (full != null && full.isOpen() && sameUniqueId(full.getVdUniqueId(), vdUniqueId)) {
                return full;
            }
            dev = self.uhidKeyboardByDisplay.get(displayId);
            if (dev != null && dev.isOpen()) {
                if (sameUniqueId(dev.getVdUniqueId(), vdUniqueId)) {
                    return dev;
                }
                dev.close();
                self.uhidKeyboardByDisplay.remove(displayId);
            }
            Long blockedUntil = self.uhidKbdBlockedUntilMs.get(displayId);
            long nowMs = SystemClock.uptimeMillis();
            if (blockedUntil != null && nowMs < blockedUntil) {
                return null;
            }
            try {
                dev = UhidInputDevice.openKeyboardOnly(displayId, vdUniqueId, self.services.inputManager, self.services.iInputManager);
                self.uhidKeyboardByDisplay.put(displayId, dev);
                self.uhidKbdBlockedUntilMs.remove(displayId);
                newlyOpened = true;
            } catch (Exception e) {
                self.uhidKbdBlockedUntilMs.put(displayId, nowMs + UHID_RETRY_COOLDOWN_MS);
                System.err.println("OPALDESK_UHID_KBD_OPEN_WARN displayId=" + displayId + ": " + e.getMessage());
                return null;
            }
        }
        if (newlyOpened && Looper.myLooper() != Looper.getMainLooper()) {
            SystemClock.sleep(UHID_SETTLE_MS);
        }
        return dev;
    }

    static UhidInputDevice ensureUhidDevice(PerDisplayInputRouter self, int displayId, String vdUniqueId) {
        boolean newlyOpened = false;
        UhidInputDevice dev;
        synchronized (self.uhidLock) {
            dev = self.uhidByDisplay.get(displayId);
            if (dev != null && dev.isOpen()) {
                if (sameUniqueId(dev.getVdUniqueId(), vdUniqueId)) {
                    return dev;
                }
                dev.close();
                self.uhidByDisplay.remove(displayId);
            }
            // Close any standalone keyboard-only UHID on this display before opening full UHID
            // so kbdPhys is never registered twice for the same displayId.
            UhidInputDevice prevKbd = self.uhidKeyboardByDisplay.remove(displayId);
            if (prevKbd != null) {
                prevKbd.close();
            }
            Long blockedUntil = self.uhidBlockedUntilMs.get(displayId);
            long nowMs = SystemClock.uptimeMillis();
            if (blockedUntil != null && nowMs < blockedUntil) {
                return null;
            }
            try {
                dev = UhidInputDevice.open(displayId, vdUniqueId, self.services.inputManager, self.services.iInputManager);
                self.uhidByDisplay.put(displayId, dev);
                self.uhidBlockedUntilMs.remove(displayId);
                newlyOpened = true;
            } catch (Exception e) {
                self.uhidBlockedUntilMs.put(displayId, nowMs + UHID_RETRY_COOLDOWN_MS);
                System.err.println("OPALDESK_UHID_OPEN_WARN displayId=" + displayId + ": " + e.getMessage());
                return null;
            }
        }
        if (newlyOpened && Looper.myLooper() != Looper.getMainLooper()) {
            SystemClock.sleep(UHID_SETTLE_MS);
        }
        return dev;
    }

}
