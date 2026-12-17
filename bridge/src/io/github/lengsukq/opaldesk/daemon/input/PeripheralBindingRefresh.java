package io.github.lengsukq.opaldesk.daemon.input;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static io.github.lengsukq.opaldesk.daemon.input.ExternalMouseRouter.PHYSICAL_KBD_DISCONNECT_DEBOUNCE_MS;

final class PeripheralBindingRefresh {
    private PeripheralBindingRefresh() {}

    static int resyncBindings(ExternalMouseRouter self, boolean forceRebind) {
        if (!self.synthesizer.isReady()) return 0;
        int boundMouseCount;
        boolean prevComboOuter, nextComboOuter;
        synchronized (self.lock) {
            prevComboOuter = self.comboKeyboardBoundToOuter;
            int outerDisplayId = -1;
            String outerUniqueId = null;
            int outerPort = -1;

            int mouseTargetMode = self.getEffectiveMouseTargetMode();
            // A monitor may have been adopted while DeX was paused. Keep its
            // selection for later, but let either active desktop pin Display 0.
            boolean pinDisplay0 = MouseRoutingPolicy.shouldPinPhysicalMiceToDisplay0(
                    self.localDesktopPinned, self.remoteDesktopActive, self.observedExternalDisplayId > 0, mouseTargetMode);
            boolean routeExternal = !pinDisplay0 && MouseRoutingPolicy.shouldRoutePhysicalPeripheralsToDisplay(
                    mouseTargetMode, self.activeExternalDisplayId, self.activeDisplayUniqueId, self.activeDisplayPort);
            if (routeExternal) {
                outerDisplayId = self.activeExternalDisplayId;
                outerUniqueId = self.activeDisplayUniqueId;
                outerPort = self.activeDisplayPort;
            } else if (pinDisplay0) {
                String d0Uid = self.synthesizer.getDisplayUniqueId(android.view.Display.DEFAULT_DISPLAY);
                int d0Port = self.synthesizer.getDisplayPhysicalPort(android.view.Display.DEFAULT_DISPLAY);
                if ((d0Uid != null && !d0Uid.isEmpty()) || d0Port >= 0) {
                    outerDisplayId = android.view.Display.DEFAULT_DISPLAY;
                    outerUniqueId = d0Uid;
                    outerPort = d0Port;
                }
            }

            boolean nativeActive = self.absoluteCompatibility && self.nativeRoutingActive.getAsBoolean();
            int absolutePhysical = nativeActive && !self.isNativeRoutingSuspended()
                    && self.hasPhysicalExternalDisplay() ? self.observedExternalDisplayId : -1;
            if (self.globalRoutingActive.getAsBoolean() || (outerDisplayId < 0 && absolutePhysical <= 0)) {
                self.unbindLocked();
                nextComboOuter = self.comboKeyboardBoundToOuter;
                boundMouseCount = 0;
            } else {
                ExternalMouseEventSynthesizer.CandidateScanResult scan;
                try {
                    scan = self.synthesizer.scanCandidateDevices();
                } catch (RuntimeException e) {
                    return self.getBoundMouseCount();
                }
                Set<String> stillPresentKeys = new HashSet<>();
                boolean sawComboKbdOnOuter = false;
                for (Map.Entry<String, ExternalMouseEventSynthesizer.CandidateDevice> entry : scan.candidatesByKey.entrySet()) {
                    String key = entry.getKey();
                    ExternalMouseEventSynthesizer.CandidateDevice cand = entry.getValue();
                    if (self.protectedDescriptor.test(cand.descriptor)) continue;
                    if (!MouseRoutingPolicy.shouldAssociateDeviceToOuterDisplay(cand.isMouse, cand.isWindowKbd)) {
                        continue;
                    }

                    int targetId = NativePeripheralCapabilities.compositeTarget(nativeActive,
                            cand.absolutePen, cand.absoluteTouch,
                            cand.keyboardType == MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC,
                            self.absolutePenExternal, self.absoluteTouchExternal, absolutePhysical, outerDisplayId);
                    if (targetId < 0) continue;
                    String targetUid = targetId == outerDisplayId ? outerUniqueId : self.synthesizer.getDisplayUniqueId(targetId);
                    int targetPort = targetId == outerDisplayId ? outerPort : self.synthesizer.getDisplayPhysicalPort(targetId);
                    if ((targetUid == null || targetUid.isEmpty()) && targetPort < 0) continue;
                    stillPresentKeys.add(key);
                    if (self.crossing.canRetain(cand, targetId)) continue;
                    ExternalMouseEventSynthesizer.BoundMouse existing = self.boundByKey.get(key);
                    boolean sameTarget = existing != null
                            && existing.isMouse == cand.isMouse
                            && existing.targetDisplayId == targetId
                            && ((targetUid == null && existing.displayUniqueId == null)
                                    || (targetUid != null && targetUid.equals(existing.displayUniqueId)));
                    if (sameTarget && !forceRebind) {
                        if (cand.isMouse && cand.keyboardType == MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC) {
                            sawComboKbdOnOuter = true;
                        }
                        continue;
                    }
                    if (existing != null) {
                        self.synthesizer.unbindSingle(existing);
                        self.boundByKey.remove(key);
                    }
                    int kind = self.synthesizer.bindSingle(cand.descriptor, cand.location, targetUid, targetPort);
                    if (kind > 0) {
                        if (cand.isMouse && cand.keyboardType == MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC) {
                            sawComboKbdOnOuter = true;
                        }
                        self.boundByKey.put(key, new ExternalMouseEventSynthesizer.BoundMouse(
                                cand.descriptor, cand.location, kind, targetId,
                                targetUid, cand.isMouse));
                        System.out.println("OPALDESK_MOUSE_ROUTED name=" + cand.name
                                + " displayId=" + targetId + " uniqueId=" + targetUid
                                + " kind=" + kind + " src=0x" + Integer.toHexString(cand.sources)
                                + " kbdType=" + cand.keyboardType + " dedMouse=" + scan.hasDedicatedMouse);
                    }
                }

                ArrayList<String> staleKeys = new ArrayList<>();
                for (String k : self.boundByKey.keySet()) {
                    if (!stillPresentKeys.contains(k)) staleKeys.add(k);
                }
                for (String stale : staleKeys) {
                    self.crossing.forgetIfMissing(stale);
                    ExternalMouseEventSynthesizer.BoundMouse bm = self.boundByKey.remove(stale);
                    if (bm != null) self.synthesizer.unbindSingle(bm);
                }

                self.comboKeyboardBoundToOuter = sawComboKbdOnOuter;
                nextComboOuter = sawComboKbdOnOuter;
                boundMouseCount = self.getBoundMouseCount();
            }
        }
        if (prevComboOuter != nextComboOuter) {
            Runnable listener = self.comboKeyboardStateListener;
            if (listener != null) {
                try { listener.run(); } catch (RuntimeException ignored) {}
            }
        }
        Runnable peripheralListener = self.peripheralRoutingListener;
        if (peripheralListener != null) peripheralListener.run();
        return boundMouseCount;
    }

    static void refreshPhysicalKeyboardState(ExternalMouseRouter self, boolean notifyListener) {
        int mask = self.synthesizer.detectHardwareInputFlags();
        boolean kbdDetected = (mask & 1) != 0;
        boolean touchDetected = (mask & 2) != 0;
        boolean kbdChanged = false;
        boolean touchChanged;
        Runnable taskToSchedule = null;
        Runnable taskToCancel = null;
        synchronized (self.lock) {
            touchChanged = (touchDetected != self.externalTouchscreenConnected);
            self.externalTouchscreenConnected = touchDetected;
            if (kbdDetected) {
                taskToCancel = self.clearPendingKbdDisconnectLocked();
                if (!self.physicalKeyboardConnected) {
                    self.physicalKeyboardConnected = true;
                    kbdChanged = true;
                }
            } else if (self.physicalKeyboardConnected) {
                if (self.delayScheduler != null && notifyListener) {
                    if (self.pendingKbdDisconnectRunnable == null) {
                        final Runnable disconnectTask = new Runnable() {
                            @Override
                            public void run() {
                                self.commitDebouncedKbdDisconnect(this);
                            }
                        };
                        self.pendingKbdDisconnectRunnable = disconnectTask;
                        taskToSchedule = disconnectTask;
                    }
                } else {
                    taskToCancel = self.clearPendingKbdDisconnectLocked();
                    self.physicalKeyboardConnected = false;
                    kbdChanged = true;
                }
            }
            self.syncExternalDisplayImePolicyLocked();
        }
        if (taskToCancel != null && self.delayScheduler != null) {
            self.delayScheduler.removeCallbacks(taskToCancel);
        }
        if (taskToSchedule != null) {
            self.delayScheduler.postDelayed(taskToSchedule, PHYSICAL_KBD_DISCONNECT_DEBOUNCE_MS);
        }
        if (kbdChanged) {
            self.emitPhysicalKeyboardStateChanged(kbdDetected, notifyListener);
        }
        if (touchChanged) {
            System.out.println("OPALDESK_EXTERNAL_TOUCH_STATE connected=" + touchDetected);
            if (notifyListener) self.notifyExternalImeContextChanged();
        }
    }

    static Runnable clearPendingKbdDisconnectLocked(ExternalMouseRouter self) {
        Runnable pending = self.pendingKbdDisconnectRunnable;
        self.pendingKbdDisconnectRunnable = null;
        return pending;
    }

    static void commitDebouncedKbdDisconnect(ExternalMouseRouter self, Runnable task) {
        int mask = self.synthesizer.detectHardwareInputFlags();
        boolean kbdDetected = (mask & 1) != 0;
        boolean touchDetected = (mask & 2) != 0;
        boolean kbdChanged = false;
        boolean touchChanged;
        synchronized (self.lock) {
            if (self.pendingKbdDisconnectRunnable != task) {
                return;
            }
            self.pendingKbdDisconnectRunnable = null;
            touchChanged = (touchDetected != self.externalTouchscreenConnected);
            self.externalTouchscreenConnected = touchDetected;
            if (kbdDetected) {
                self.syncExternalDisplayImePolicyLocked();
            } else if (self.physicalKeyboardConnected) {
                self.physicalKeyboardConnected = false;
                kbdChanged = true;
                self.syncExternalDisplayImePolicyLocked();
            }
        }
        if (kbdChanged) {
            self.emitPhysicalKeyboardStateChanged(false, true);
        }
        if (touchChanged) {
            System.out.println("OPALDESK_EXTERNAL_TOUCH_STATE connected=" + touchDetected);
            self.notifyExternalImeContextChanged();
        }
    }

}
