package io.github.lengsukq.opaldesk.daemon.platform;

import android.hardware.display.DisplayManager;
import android.view.Display;

import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import static io.github.lengsukq.opaldesk.daemon.platform.AndroidDisplayPowerHelper.isCmdDisplaySuccess;

final class ExternalDisplayActivation {
    private ExternalDisplayActivation() {}

    static int enableDisabledConnectedExternalDisplays(AndroidDisplayPowerHelper self) {
        Set<Integer> enabledIds = new HashSet<>();
        Set<Integer> standbyPowerOffIds = new LinkedHashSet<>();
        boolean primaryDisplayOn = false;
        if (self.services.displayManager != null) {
            try {
                Display d0 = self.services.displayManager.getDisplay(Display.DEFAULT_DISPLAY);
                if (d0 != null) {
                    primaryDisplayOn = d0.getState() != Display.STATE_OFF;
                }
                Display[] active = self.services.displayManager.getDisplays();
                if (active != null) {
                    for (Display d : active) {
                        if (d == null || d.getDisplayId() < 0) continue;
                        int id = d.getDisplayId();
                        enabledIds.add(id);
                        int type = DisplayInfoReader.queryDisplayTypeReflective(d);
                        if (ConnectedDisplayEnablerPolicy.isStandbyExternalDisplayForWake(
                                id, d.getName(), type, d.getState(), primaryDisplayOn)) {
                            standbyPowerOffIds.add(id);
                        }
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }

        Set<Integer> candidates = new LinkedHashSet<>();

        // Path 1: DisplayManager.getDisplays(DISPLAY_CATEGORY_ALL_INCLUDING_DISABLED)
        if (self.services.displayManager != null) {
            try {
                Display[] all = self.services.displayManager.getDisplays(
                        ConnectedDisplayEnablerPolicy.DISPLAY_CATEGORY_ALL_INCLUDING_DISABLED);
                if (all != null) {
                    for (Display d : all) {
                        if (d == null) continue;
                        int id = d.getDisplayId();
                        int type = DisplayInfoReader.queryDisplayTypeReflective(d);
                        if (ConnectedDisplayEnablerPolicy.isCandidateDisabledExternalDisplay(
                                id, d.getName(), type, enabledIds.contains(id))) {
                            candidates.add(id);
                        }
                    }
                }
            } catch (RuntimeException e) {
                System.err.println("OPALDESK_EXT_ENABLE_ALL_CAT_WARN: " + AndroidServices.unwrapMessage(e));
            }
        }

        // Path 2: IDisplayManager.getDisplayIds(true) + getDisplayInfo(id)
        if (self.services.iDisplayManager != null) {
            try {
                Method getIdsM = AndroidServices.findMethodOrNull(
                        self.services.iDisplayManager.getClass(), "getDisplayIds", boolean.class);
                Method getInfoM = AndroidServices.findMethodOrNull(
                        self.services.iDisplayManager.getClass(), "getDisplayInfo", int.class);
                if (getIdsM != null) {
                    Object rawIds = getIdsM.invoke(self.services.iDisplayManager, true);
                    if (rawIds instanceof int[]) {
                        for (int id : (int[]) rawIds) {
                            if (id <= 0 || enabledIds.contains(id) || candidates.contains(id)) continue;
                            int type = ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN;
                            String name = "";
                            if (getInfoM != null) {
                                Object info = getInfoM.invoke(self.services.iDisplayManager, id);
                                if (info != null) {
                                    type = DisplayInfoReader.readIntFieldQuietly(info, "type", ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN);
                                    name = DisplayInfoReader.readStringFieldQuietly(info, "name");
                                }
                            }
                            if (ConnectedDisplayEnablerPolicy.isCandidateDisabledExternalDisplay(
                                    id, name, type, false)) {
                                candidates.add(id);
                            }
                        }
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_EXT_ENABLE_IDM_LIST_WARN: " + AndroidServices.unwrapMessage(e));
            }
        }

        // Path 3: Shell fallback via `cmd display get-displays`
        if (candidates.isEmpty()) {
            ShellCommand.Result res = ShellCommand.runWithTimeout(
                    2500L, "/system/bin/cmd", "display", "get-displays", "-t", "EXTERNAL");
            if (res != null && res.isSuccess() && res.output != null && !res.output.isEmpty()) {
                candidates.addAll(ConnectedDisplayEnablerPolicy
                        .parseDisabledExternalDisplayIdsFromCmdOutput(res.output, enabledIds));
            }
        }
        if (candidates.isEmpty()) {
            ShellCommand.Result res = ShellCommand.runWithTimeout(
                    2500L, "/system/bin/cmd", "display", "get-displays", "-c",
                    ConnectedDisplayEnablerPolicy.DISPLAY_CATEGORY_ALL_INCLUDING_DISABLED);
            if (res != null && res.isSuccess() && res.output != null && !res.output.isEmpty()) {
                candidates.addAll(ConnectedDisplayEnablerPolicy
                        .parseDisabledExternalDisplayIdsFromCmdOutput(res.output, enabledIds));
            }
        }

        if (!primaryDisplayOn || self.isHostScreenOff()) return 0;
        int enabledCount = 0;
        for (int displayId : candidates) {
            if (self.enableSingleConnectedDisplay(displayId)) {
                enabledCount++;
            }
        }
        for (int displayId : standbyPowerOffIds) {
            if (candidates.contains(displayId)) continue;
            if (self.powerOnSingleExternalDisplay(displayId)) {
                enabledCount++;
            }
        }
        if (!candidates.isEmpty() || !standbyPowerOffIds.isEmpty()) {
            System.out.println("OPALDESK_EXT_ENABLE_SCAN disabled=" + candidates.size()
                    + " standby=" + standbyPowerOffIds.size()
                    + " woken=" + enabledCount);
        }
        return enabledCount;
    }

    static boolean powerOnSingleExternalDisplay(AndroidDisplayPowerHelper self, int displayId) {
        if (displayId <= 0) return false;
        ShellCommand.Result res = ShellCommand.runWithTimeout(
                2500L, "/system/bin/cmd", "display", "power-on", Integer.toString(displayId));
        boolean ok = isCmdDisplaySuccess(res);
        System.out.println("OPALDESK_POWER_ON_EXT_DISPLAY id=" + displayId + " ok=" + ok);
        return ok;
    }

    static boolean enableSingleConnectedDisplay(AndroidDisplayPowerHelper self, int displayId) {
        if (displayId <= 0) return false;
        if (self.services.iDisplayManager != null) {
            try {
                Method m = AndroidServices.findMethodOrNull(
                        self.services.iDisplayManager.getClass(), "enableConnectedDisplay", int.class);
                if (m != null) {
                    m.invoke(self.services.iDisplayManager, displayId);
                    System.out.println("OPALDESK_ENABLE_CONNECTED_DISPLAY id=" + displayId + " ok=true via=IDisplayManager");
                    return true;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_ENABLE_DISP_IDM_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        if (self.services.displayManager != null) {
            try {
                Method m = AndroidServices.findMethodOrNull(
                        DisplayManager.class, "enableConnectedDisplay", int.class);
                if (m != null) {
                    m.invoke(self.services.displayManager, displayId);
                    System.out.println("OPALDESK_ENABLE_CONNECTED_DISPLAY id=" + displayId + " ok=true via=DisplayManager");
                    return true;
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_ENABLE_DISP_DM_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        try {
            Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object dmg = dmgCls.getMethod("getInstance").invoke(null);
            Method m = AndroidServices.findMethodOrNull(dmgCls, "enableConnectedDisplay", int.class);
            if (dmg != null && m != null) {
                m.invoke(dmg, displayId);
                System.out.println("OPALDESK_ENABLE_CONNECTED_DISPLAY id=" + displayId + " ok=true via=DisplayManagerGlobal");
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        ShellCommand.Result res = ShellCommand.runWithTimeout(
                2500L, "/system/bin/cmd", "display", "enable-display", Integer.toString(displayId));
        boolean ok = isCmdDisplaySuccess(res);
        System.out.println("OPALDESK_ENABLE_CONNECTED_DISPLAY id=" + displayId + " ok=" + ok + " via=cmd");
        return ok;
    }

}
