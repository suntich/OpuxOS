package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.Display;
import android.view.KeyEvent;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;
import io.github.lengsukq.opaldesk.daemon.contract.InputBindingRule;
import io.github.lengsukq.opaldesk.daemon.contract.WindowContract;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static io.github.lengsukq.opaldesk.daemon.stream.OpalCastInputAdapter.STANDALONE_BACK_EXIT_DELAYS_MS;

final class CastSystemActions {
    private CastSystemActions() {}

    static boolean executeInputBindingAction(OpalCastInputAdapter self,
            String actionId, ActiveRemoteSession sourceSession) {
        if (actionId == null || actionId.trim().isEmpty()) return false;
        String act = actionId.trim().toLowerCase(Locale.ROOT);
        ActiveRemoteSession s = sourceSession;
        if (s == null) {
            int deskSid = self.desktopSessionIdSupplier.getAsInt();
            s = (deskSid > 0) ? self.sessions.get(deskSid) : null;
        }
        switch (act) {
            case InputBindingRule.ACTION_BACK:
                if (s != null && !s.closed && (s.isMirror() || s.standalone)) {
                    self.injectKeyClick(s.inputTargetDisplayId(), s.inputTargetUniqueId(),
                            s.inputTargetWidth(), s.inputTargetHeight(), KeyEvent.KEYCODE_BACK);
                    return true;
                }
                WindowSession focusedBack = self.compositor.getFocusedLiveWindow();
                if (focusedBack != null && self.inputRouter.sendBackToWindow(focusedBack)) {
                    self.compositor.notifyBackSent(focusedBack.windowId);
                    return true;
                }
                if (s != null && !s.closed && s.inputTargetDisplayId() >= 0) {
                    self.injectKeyClick(s.inputTargetDisplayId(), s.inputTargetUniqueId(),
                            s.inputTargetWidth(), s.inputTargetHeight(), KeyEvent.KEYCODE_BACK);
                    return true;
                }
                return false;
            case InputBindingRule.ACTION_TOGGLE_MAXIMIZE: {
                WindowSession focused = self.compositor.getFocusedLiveWindow();
                return focused != null && self.compositor.performWindowAction(
                        focused.windowId, WindowContract.WIN_ACTION_TOGGLE_MAXIMIZE, null);
            }
            case InputBindingRule.ACTION_TOGGLE_FULLSCREEN: {
                WindowSession focused = self.compositor.getFocusedLiveWindow();
                return focused != null && self.compositor.performWindowAction(
                        focused.windowId, WindowContract.WIN_ACTION_TOGGLE_FULLSCREEN, null);
            }
            case InputBindingRule.ACTION_SNAP_LEFT:
                return self.compositor.snapFocusedWindow(true);
            case InputBindingRule.ACTION_SNAP_RIGHT:
                return self.compositor.snapFocusedWindow(false);
            case InputBindingRule.ACTION_TILE_2_SPLIT:
                return self.compositor.applyQuickSplitTwo();
            case InputBindingRule.ACTION_CLOSE_WINDOW: {
                WindowSession focused = self.compositor.getFocusedLiveWindow();
                if (focused == null) return false;
                self.inputRouter.releaseAllHeldKeys();
                return self.compositor.performWindowAction(
                        focused.windowId, WindowContract.WIN_ACTION_CLOSE, null);
            }
            case InputBindingRule.ACTION_MINIMIZE_WINDOW: {
                WindowSession focused = self.compositor.getFocusedLiveWindow();
                if (focused == null) return false;
                self.inputRouter.releaseAllHeldKeys();
                return self.compositor.performWindowAction(
                        focused.windowId, WindowContract.WIN_ACTION_MINIMIZE, null);
            }
            case InputBindingRule.ACTION_SWITCH_WINDOW:
                self.inputRouter.releaseAllHeldKeys();
                return self.compositor.switchNextWindow();
            case InputBindingRule.ACTION_SPOTLIGHT:
                if (self.helperInputActionDispatcher.test(InputBindingRule.ACTION_SPOTLIGHT)) {
                    return true;
                }
                if (s != null && !s.closed && s.inputTargetDisplayId() >= 0) {
                    self.injectKeyClick(s.inputTargetDisplayId(), s.inputTargetUniqueId(),
                            s.inputTargetWidth(), s.inputTargetHeight(), KeyEvent.KEYCODE_SEARCH);
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    static boolean isWorkstationShortcut(int keyCode, int metaState) {
        boolean alt = (metaState & (KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON | KeyEvent.META_ALT_RIGHT_ON)) != 0;
        boolean ctrl = (metaState & (KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON | KeyEvent.META_CTRL_RIGHT_ON)) != 0;
        if (alt && (keyCode == KeyEvent.KEYCODE_TAB || keyCode == KeyEvent.KEYCODE_2
                || keyCode == KeyEvent.KEYCODE_3 || keyCode == KeyEvent.KEYCODE_4
                || keyCode == KeyEvent.KEYCODE_G)) {
            return true;
        }
        return ctrl && keyCode == KeyEvent.KEYCODE_W;
    }

    static void handleSystemAction(OpalCastInputAdapter self, int sessionId, ActiveRemoteSession s, OpalCastProtocol.SystemActionMsg msg) {
        if (s == null || msg == null) return;
        if (s.companion) {
            if (msg.action == OpalCastProtocol.SYS_DISCONNECT) {
                self.server.disconnectSession(sessionId, "client_system_disconnect");
            }
            return;
        }
        switch (msg.action) {
            case OpalCastProtocol.SYS_BACK:
                if (s.isMirror()) {
                    self.injectKeyClick(Display.DEFAULT_DISPLAY, s.mirrorTargetUniqueId,
                            s.inputTargetWidth(), s.inputTargetHeight(), KeyEvent.KEYCODE_BACK);
                } else if (!s.standalone) {
                    WindowSession focused = self.compositor.getFocusedLiveWindow();
                    if (focused != null && self.inputRouter.sendBackToWindow(focused)) {
                        self.compositor.notifyBackSent(focused.windowId);
                    }
                } else {
                    self.injectKeyClick(s.displayId, s.vdUniqueId, s.width, s.height, KeyEvent.KEYCODE_BACK);
                    final int checkDisplayId = s.displayId;
                    final String checkPkg = s.appPackage;
                    final int checkUserId = s.appUserId;
                    for (long delayMs : STANDALONE_BACK_EXIT_DELAYS_MS) {
                        try {
                            self.probeScheduler.schedule(() -> {
                                if (s.closed || s.displayId != checkDisplayId) return;
                                int visibleTid = self.displayDriver.findTopVisibleTaskIdOnDisplay(
                                        checkDisplayId, checkPkg, checkUserId);
                                if (visibleTid <= 0) {
                                    System.out.println("OPALDESK_STANDALONE_BACK_EXITED sid=" + sessionId
                                            + " pkg=" + checkPkg + " user=" + checkUserId);
                                    self.server.disconnectSession(sessionId, "app_exited");
                                }
                            }, delayMs, TimeUnit.MILLISECONDS);
                        } catch (RuntimeException ignored) {
                            break;
                        }
                    }
                }
                break;
            case OpalCastProtocol.SYS_HOME:
                if (msg.arg == OpalCastProtocol.SYS_HOME_EXIT_FULLSCREEN_ONLY) {
                    if (!s.closed && !s.isMirror() && !s.standalone
                            && self.desktopSessionIdSupplier.getAsInt() == sessionId) {
                        self.compositor.exitFullscreenIfActive();
                    }
                    break;
                }
                if (s.isMirror()) {
                    self.injectKeyClick(Display.DEFAULT_DISPLAY, s.mirrorTargetUniqueId,
                            s.inputTargetWidth(), s.inputTargetHeight(), KeyEvent.KEYCODE_HOME);
                } else if (!s.standalone) {
                    if (!self.compositor.exitFullscreenIfActive()) {
                        self.compositor.minimizeAllWindows();
                    }
                }
                break;
            case OpalCastProtocol.SYS_RECENTS:
                if (s.isMirror()) {
                    self.injectKeyClick(Display.DEFAULT_DISPLAY, s.mirrorTargetUniqueId,
                            s.inputTargetWidth(), s.inputTargetHeight(), KeyEvent.KEYCODE_APP_SWITCH);
                }
                break;
            case OpalCastProtocol.SYS_TOGGLE_DISPLAY_MODE:
                if (!s.standalone) {
                    s.mediaQueue.submit(self.worker, () -> self.switchDesktopDisplayMode.accept(s,
                            DisplayGeometryUtil.resolveTargetDisplayMode(s.displayMode, msg.arg)));
                }
                break;
            case OpalCastProtocol.SYS_TOGGLE_BLACKOUT:
                if (!s.standalone) {
                    boolean powerOn = (msg.arg == 0);
                    self.services.setPrimaryPhysicalDisplayPower(powerOn);
                    self.pushDeviceState.accept(s);
                    self.notifyRemoteStateChanged.run();
                }
                break;
            case OpalCastProtocol.SYS_SET_AUDIO_ENABLED:
                s.audioRequested = (msg.arg != 0);
                System.out.println("OPALDESK_REMOTE_AUDIO_REQUEST sid=" + sessionId + " enabled=" + s.audioRequested);
                self.worker.execute(() -> {
                    self.mediaDevices.reconcileAudioOwner();
                    self.pushDeviceState.accept(s);
                });
                break;
            case OpalCastProtocol.SYS_DISCONNECT:
                self.server.disconnectSession(sessionId, "client_system_disconnect");
                break;
            default:
                break;
        }
    }

}
