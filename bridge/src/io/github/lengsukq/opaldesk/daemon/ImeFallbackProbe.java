package io.github.lengsukq.opaldesk.daemon;

import android.os.SystemClock;

import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.input.ImeDisplayPolicyResolver;
import io.github.lengsukq.opaldesk.daemon.platform.ImmsDumpInspector;
import io.github.lengsukq.opaldesk.daemon.input.MouseRoutingPolicy;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;

final class ImeFallbackProbe {
    private ImeFallbackProbe() {}

    static void scheduleImeFallbackProbe(OpalDeskDaemon self, int windowId, int displayId, long tapDownUptimeMs, boolean isTouch) {
        boolean hasPhysKbd = self.mouseRouter != null && self.mouseRouter.hasPhysicalKeyboard();
        boolean hasPhysicalExt = self.mouseRouter != null && self.mouseRouter.hasPhysicalExternalDisplay();
        boolean remoteDesktop = self.remoteBridge != null && self.remoteBridge.hasActiveDesktopSession();
        boolean lockedSystemIme = ImeDisplayPolicyResolver.hasLockedSystemIme(self.config);
        if (self.config.shuttingDown || windowId <= 0 || displayId <= 0
                || !ImeDisplayPolicyResolver.shouldRunFallbackImeProbe(
                        self.inputRouter.isLocalImeActive(),
                        hasPhysKbd,
                        remoteDesktop,
                        self.config.getDexImeDisplayMode(),
                        hasPhysicalExt,
                        false, // Actual bridge IME lookup runs on the worker, never on tap delivery.
                        isTouch,
                        self.config.getShowImeWithHardKeyboard(),
                        lockedSystemIme)) {
            return;
        }
        self.imeProbes.schedule(gen -> self.runImeFallbackProbe(gen, windowId, displayId, tapDownUptimeMs, isTouch));
    }

    static void runImeFallbackProbe(OpalDeskDaemon self, long gen, int windowId, int displayId, long tapDownUptimeMs, boolean isTouch) {
        boolean hasPhysKbd = self.mouseRouter != null && self.mouseRouter.hasPhysicalKeyboard();
        boolean hasExtTouch = self.mouseRouter != null && self.mouseRouter.hasExternalTouchscreen();
        boolean hasPhysicalExt = self.mouseRouter != null && self.mouseRouter.hasPhysicalExternalDisplay();
        boolean remoteDesktopActive = self.remoteBridge != null && self.remoteBridge.hasActiveDesktopSession();
        boolean lockedSystemIme = ImeDisplayPolicyResolver.hasLockedSystemIme(self.config);
        int dexMode = self.config.getDexImeDisplayMode();
        int hardKbdSoftMode = self.config.getShowImeWithHardKeyboard();
        if (self.config.shuttingDown || !self.imeProbes.isCurrent(gen)
                || !ImeDisplayPolicyResolver.shouldRunFallbackImeProbe(
                        self.inputRouter.isLocalImeActive(),
                        hasPhysKbd,
                        remoteDesktopActive,
                        dexMode,
                        hasPhysicalExt,
                        false, // Already checked by ImeFallbackProbes.
                        isTouch,
                        hardKbdSoftMode,
                        lockedSystemIme)) {
            return;
        }
        WindowSession ws = self.compositor.getWindowSnapshot(windowId);
        if (ws == null || !ws.isLive() || !ws.focused || ws.displayId != displayId) return;

        ImmsDumpInspector.Snapshot snap = AndroidServices.inspectInputMethodService(displayId);
        if (snap == null || !self.imeProbes.isCurrent(gen)) return;

        long nowUptime = SystemClock.uptimeMillis();
        if (remoteDesktopActive) {
            // While casting desktop to a remote receiver (e.g. Phone -> Tablet), always summon the
            // receiver's soft keyboard — even if Android 16 opened a fallback IME on the sender phone!
            if (ImmsDumpInspector.shouldTriggerRemoteCastIme(
                    snap, displayId, self.lastHandledImmsShowSeq.get(), tapDownUptimeMs, nowUptime)) {
                if (!self.imeProbes.finish(gen)) return;
                self.lastHandledImmsShowSeq.set(snap.latestShowSeq);
                int rawType = snap.effectiveInputType(displayId);
                int hostType = ImmsDumpInspector.sanitizeHostInputType(rawType);
                System.out.println("OPALDESK_REMOTE_IME_FORWARD win=" + windowId
                        + " display=" + displayId
                        + " seq=" + snap.latestShowSeq
                        + " inputShown=" + snap.inputShown
                        + " hostType=0x" + Integer.toHexString(hostType));
                self.remoteBridge.sendDesktopImeRequest(true, hostType);
            }
            return;
        }

        boolean bridgeOverShown = MouseRoutingPolicy.shouldBridgeHostImeWhenSystemInputShown(
                false, hasPhysicalExt, hasPhysKbd, hasExtTouch, dexMode, isTouch, hardKbdSoftMode);
        if (snap.inputShown && !bridgeOverShown) {
            // Native cross-display fallback IME opened cleanly on Display 0 (e.g. local DeX or
            // non-touch external monitor in AUTO/FALLBACK_HOST mode) — do not interfere.
            if (!self.imeProbes.finish(gen)) return;
            if (snap.latestShowSeq > self.lastHandledImmsShowSeq.get()) {
                self.lastHandledImmsShowSeq.set(snap.latestShowSeq);
            }
            return;
        }

        boolean shouldTrigger = bridgeOverShown
                ? ImmsDumpInspector.shouldTriggerRemoteCastIme(
                        snap, displayId, self.lastHandledImmsShowSeq.get(), tapDownUptimeMs, nowUptime)
                : ImmsDumpInspector.shouldTriggerHostImeBridge(
                        snap, displayId, self.lastHandledImmsShowSeq.get(), tapDownUptimeMs, nowUptime);
        if (shouldTrigger && self.imeProbes.finish(gen)) {
            self.lastHandledImmsShowSeq.set(snap.latestShowSeq);
            int rawType = snap.effectiveInputType(displayId);
            int hostType = ImmsDumpInspector.sanitizeHostInputType(rawType);
            System.out.println("OPALDESK_IME_AUTO_BRIDGE win=" + windowId
                    + " display=" + displayId
                    + " seq=" + snap.latestShowSeq
                    + " reason=" + snap.latestShowReason
                    + " inputShown=" + snap.inputShown
                    + " extBridge=" + bridgeOverShown
                    + " isTouch=" + isTouch
                    + " rawType=0x" + Integer.toHexString(rawType)
                    + " hostType=0x" + Integer.toHexString(hostType));
            self.helperBridge.pushImeRequest(windowId, true, hostType);
        }
    }

}
