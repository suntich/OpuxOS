package io.github.lengsukq.opaldesk.daemon.platform;

import io.github.lengsukq.opaldesk.daemon.contract.DisplayContract;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import io.github.lengsukq.opaldesk.daemon.util.ShellCommand;

import java.lang.reflect.Method;
import java.util.Locale;

import static io.github.lengsukq.opaldesk.daemon.platform.AndroidDisplayPowerHelper.DISPLAY_MODE_FLAG_ANISOTROPY_CORRECTION;

final class ExternalDisplayModes {
    private ExternalDisplayModes() {}

    static boolean setWiredDisplayRotation(AndroidDisplayPowerHelper self, int displayId, int rotation) {
        if (displayId <= Display.DEFAULT_DISPLAY || rotation < 0 || rotation > 3 || self.services.displayManager == null) return false;
        try {
            Display display = self.services.displayManager.getDisplay(displayId);
            if (display == null || !display.isValid() || (display.getFlags() & Display.FLAG_PRIVATE) != 0) return false;
            // TYPE_EXTERNAL (2) covers USB-C DisplayPort and HDMI; reject wireless/virtual displays.
            Object type = Display.class.getMethod("getType").invoke(display);
            if (!(type instanceof Integer) || ((Integer) type) != 2) return false;
            if (display.getRotation() == rotation) return true;
            self.overrideJournal.markRotation(displayId, true);
            ShellCommand.Result result = ShellCommand.runWithTimeout(3000L, "/system/bin/wm",
                    "user-rotation", "-d", Integer.toString(displayId), "lock", Integer.toString(rotation));
            if (!result.isSuccess()) {
                self.overrideJournal.markRotation(displayId, false);
                return false;
            }
            // Some vendor WMS implementations accept the command but ignore it. Verify the actual
            // logical display rotation rather than reporting success just from the exit code.
            for (int i = 0; i < 16; i++) {
                Display current = self.services.displayManager.getDisplay(displayId);
                if (current == null || !current.isValid()) return false;
                if (current.getRotation() == rotation) return true;
                SystemClock.sleep(100L);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_EXT_ROTATION_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
        }
        return false;
    }

    static boolean clearWiredDisplayRotation(AndroidDisplayPowerHelper self, int displayId) {
        if (displayId <= Display.DEFAULT_DISPLAY) return false;
        self.overrideJournal.markRotation(displayId, false);
        ShellCommand.Result result = ShellCommand.runWithTimeout(
                2500L, "/system/bin/wm", "user-rotation", "-d", Integer.toString(displayId), "free");
        return result != null && result.isSuccess();
    }

    @SuppressWarnings("deprecation")
    static boolean setExternalDisplayMode(AndroidDisplayPowerHelper self, int displayId, int width, int height, float fps, int scalingModePref) {
        if (displayId <= 0 || self.services.displayManager == null) return false;
        try {
            Display disp = self.services.displayManager.getDisplay(displayId);
            if (disp == null) return false;
            Display.Mode curMode = disp.getMode();
            int nativeW = (curMode != null) ? curMode.getPhysicalWidth() : 0;
            int nativeH = (curMode != null) ? curMode.getPhysicalHeight() : 0;
            android.util.DisplayMetrics extMetrics = new android.util.DisplayMetrics();
            try { disp.getRealMetrics(extMetrics); } catch (RuntimeException ignored) {}

            Display.Mode[] modes = disp.getSupportedModes();
            int modeCount = (modes != null) ? modes.length : 0;
            int[] widths = new int[modeCount];
            int[] heights = new int[modeCount];
            float[] rates = new float[modeCount];
            boolean[] syntheticFlags = new boolean[modeCount];
            for (int i = 0; i < modeCount; i++) {
                widths[i] = modes[i].getPhysicalWidth();
                heights[i] = modes[i].getPhysicalHeight();
                rates[i] = modes[i].getRefreshRate();
                syntheticFlags[i] = isSyntheticOrAnisotropyMode(modes[i]);
            }

            boolean hasAnisotropy = DisplayGeometryUtil.hasExternalPixelAnisotropy(
                    nativeW, nativeH, extMetrics.xdpi, extMetrics.ydpi, widths, heights, syntheticFlags);

            if (width <= 0 || height <= 0) {
                return self.resetExternalDisplayMode(displayId, disp, nativeW, nativeH, extMetrics, hasAnisotropy, scalingModePref);
            }

            boolean disableScaling = DisplayGeometryUtil.shouldDisableScalingForNativeAnisotropy(
                    width, height, nativeW, nativeH, hasAnisotropy, scalingModePref);
            if (disableScaling) {
                int[] aligned = DisplayGeometryUtil.alignExternalForcedSize(width, height);
                if (aligned == null) return false;
                if (fps > 1f && modeCount > 0) {
                    int fpsIdx = DisplayGeometryUtil.selectBestEdidModeIndex(
                            widths, heights, rates, syntheticFlags, nativeW, nativeH, fps);
                    if (fpsIdx >= 0 && !syntheticFlags[fpsIdx]) {
                        self.applyUserPreferredDisplayMode(disp, displayId, modes[fpsIdx]);
                    }
                }
                boolean forcedOk = self.setForcedExternalDisplaySize(displayId, aligned[0], aligned[1]);
                boolean scalingOffOk = self.setForcedExternalDisplayScalingMode(displayId, 1);
                System.out.println("OPALDESK_SET_DISP_MODE_NATIVE_1TO1 id=" + displayId
                        + " req=" + width + "x" + height + "@" + fps
                        + " native=" + nativeW + "x" + nativeH
                        + " dpi=" + Math.round(extMetrics.xdpi) + "x" + Math.round(extMetrics.ydpi)
                        + " anisotropy=" + hasAnisotropy
                        + " applied=" + aligned[0] + "x" + aligned[1]
                        + " scalingOff=" + scalingOffOk + " ok=" + forcedOk);
                return forcedOk && (scalingModePref != DisplayContract.EXTERNAL_SCALING_NATIVE_1TO1 || scalingOffOk);
            }

            if (self.overrideJournal.hasScalingOverride(displayId)
                    || scalingModePref == DisplayContract.EXTERNAL_SCALING_FORCE_SYSTEM_AUTO) {
                self.setForcedExternalDisplayScalingMode(displayId, 0);
            }

            int exactIdx = DisplayGeometryUtil.selectBestEdidModeIndex(
                    widths, heights, rates, syntheticFlags, width, height, fps);
            if (exactIdx >= 0) {
                self.clearForcedExternalDisplaySize(displayId);
                if (self.applyUserPreferredDisplayMode(disp, displayId, modes[exactIdx])) {
                    System.out.println("OPALDESK_SET_DISP_MODE_EDID id=" + displayId
                            + " mode=" + widths[exactIdx] + "x" + heights[exactIdx] + "@" + rates[exactIdx]
                            + " synthetic=" + syntheticFlags[exactIdx]);
                    return true;
                }
            }

            int[] aligned = DisplayGeometryUtil.alignExternalForcedSize(width, height);
            if (aligned == null) return false;
            if (fps > 1f && modeCount > 0) {
                int fpsIdx = DisplayGeometryUtil.selectBestEdidModeForRefreshRate(
                        widths, heights, rates, nativeW, nativeH, fps);
                if (fpsIdx >= 0) {
                    self.applyUserPreferredDisplayMode(disp, displayId, modes[fpsIdx]);
                }
            }
            boolean forcedOk = self.setForcedExternalDisplaySize(displayId, aligned[0], aligned[1]);
            System.out.println("OPALDESK_SET_DISP_MODE_FORCED id=" + displayId
                    + " req=" + width + "x" + height + "@" + fps
                    + " applied=" + aligned[0] + "x" + aligned[1] + " ok=" + forcedOk);
            return forcedOk;
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_SET_DISP_MODE_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    static boolean resetExternalDisplayMode(AndroidDisplayPowerHelper self,
            int displayId, Display disp, int nativeW, int nativeH,
            android.util.DisplayMetrics extMetrics, boolean hasAnisotropy, int scalingModePref) {
        boolean clearedForced = self.clearForcedExternalDisplaySize(displayId);
        boolean clearedEdid = self.clearUserPreferredDisplayMode(disp, displayId);
        boolean scalingReset = self.setForcedExternalDisplayScalingMode(displayId, 0);
        boolean appliedNative1To1 = false;
        boolean recoveredMirror = false;
        int afterW = 0;
        int afterH = 0;

        if (scalingModePref == DisplayContract.EXTERNAL_SCALING_NATIVE_1TO1 && nativeW >= 320 && nativeH >= 320) {
            int[] alignedNative = DisplayGeometryUtil.alignExternalForcedSize(nativeW, nativeH);
            if (alignedNative != null) {
                boolean pinned = self.setForcedExternalDisplaySize(displayId, alignedNative[0], alignedNative[1]);
                boolean offOk = self.setForcedExternalDisplayScalingMode(displayId, 1);
                appliedNative1To1 = pinned && offOk;
            }
        } else {
            android.os.SystemClock.sleep(60L);
            Display freshDisp = self.services.displayManager.getDisplay(displayId);
            android.graphics.Point afterPt = new android.graphics.Point();
            if (freshDisp != null) {
                try { freshDisp.getRealSize(afterPt); } catch (RuntimeException ignored) {}
            }
            afterW = afterPt.x;
            afterH = afterPt.y;
            int[] primaryState = self.services.getPrimaryDisplayState();
            boolean mirrorCollapsed = DisplayGeometryUtil.isMirroredPrimaryDisplayCollapse(
                    nativeW, nativeH, afterW, afterH, primaryState[0], primaryState[1]);
            boolean autoDisableScaling = DisplayGeometryUtil.shouldDisableScalingForNativeAnisotropy(
                    nativeW, nativeH, nativeW, nativeH, hasAnisotropy, scalingModePref);
            if (autoDisableScaling && nativeW >= 320 && nativeH >= 320) {
                int[] alignedNative = DisplayGeometryUtil.alignExternalForcedSize(nativeW, nativeH);
                if (alignedNative != null) {
                    boolean pinned = self.setForcedExternalDisplaySize(displayId, alignedNative[0], alignedNative[1]);
                    boolean offOk = self.setForcedExternalDisplayScalingMode(displayId, 1);
                    appliedNative1To1 = pinned && offOk;
                }
            } else if (mirrorCollapsed && nativeW >= 320 && nativeH >= 320) {
                int[] alignedNative = DisplayGeometryUtil.alignExternalForcedSize(nativeW, nativeH);
                if (alignedNative != null) {
                    recoveredMirror = self.setForcedExternalDisplaySize(displayId, alignedNative[0], alignedNative[1]);
                }
            }
        }

        System.out.println("OPALDESK_RESET_DISP_MODE id=" + displayId
                + " native=" + nativeW + "x" + nativeH
                + " dpi=" + Math.round(extMetrics.xdpi) + "x" + Math.round(extMetrics.ydpi)
                + " anisotropy=" + hasAnisotropy
                + " forcedCleared=" + clearedForced
                + " edidCleared=" + clearedEdid
                + " scalingReset=" + scalingReset
                + " after=" + afterW + "x" + afterH
                + " mirrorRecovered=" + recoveredMirror
                + " native1to1=" + appliedNative1To1);
        return clearedForced || clearedEdid || scalingReset || appliedNative1To1 || recoveredMirror;
    }

    static boolean isSyntheticOrAnisotropyMode(Display.Mode mode) {
        if (mode == null) return false;
        try {
            Method mSynth = AndroidServices.findMethodOrNull(Display.Mode.class, "isSynthetic");
            if (mSynth != null && Boolean.TRUE.equals(mSynth.invoke(mode))) return true;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        try {
            Method mFlags = AndroidServices.findMethodOrNull(Display.Mode.class, "getFlags");
            if (mFlags != null) {
                Object val = mFlags.invoke(mode);
                if (val instanceof Number
                        && ((((Number) val).intValue()) & DISPLAY_MODE_FLAG_ANISOTROPY_CORRECTION) != 0) {
                    return true;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return false;
    }

    static boolean setExternalDisplayRefreshRate(AndroidDisplayPowerHelper self, int displayId, float fps) {
        if (displayId <= 0 || self.services.displayManager == null || fps <= 1f) return false;
        try {
            Display disp = self.services.displayManager.getDisplay(displayId);
            if (disp == null) return false;
            Display.Mode[] modes = disp.getSupportedModes();
            if (modes == null || modes.length == 0) return false;
            int[] widths = new int[modes.length];
            int[] heights = new int[modes.length];
            float[] rates = new float[modes.length];
            for (int i = 0; i < modes.length; i++) {
                widths[i] = modes[i].getPhysicalWidth();
                heights[i] = modes[i].getPhysicalHeight();
                rates[i] = modes[i].getRefreshRate();
            }
            Display.Mode cur = disp.getMode();
            int curW = (cur != null) ? cur.getPhysicalWidth() : 0;
            int curH = (cur != null) ? cur.getPhysicalHeight() : 0;
            int idx = DisplayGeometryUtil.selectBestEdidModeForRefreshRate(widths, heights, rates, curW, curH, fps);
            if (idx < 0) return false;
            boolean ok = self.applyUserPreferredDisplayMode(disp, displayId, modes[idx]);
            if (ok) {
                System.out.println("OPALDESK_SET_EXT_FPS_EDID id=" + displayId
                        + " mode=" + widths[idx] + "x" + heights[idx] + "@" + rates[idx]);
            }
            return ok;
        } catch (RuntimeException e) {
            System.err.println("OPALDESK_SET_EXT_FPS_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            return false;
        }
    }

    static boolean applyUserPreferredDisplayMode(AndroidDisplayPowerHelper self, Display disp, int displayId, Display.Mode chosen) {
        if (displayId <= 0 || chosen == null) return false;
        self.overrideJournal.markPreferredMode(displayId, true);
        boolean ok = self.invokeSetUserPreferredDisplayMode(disp, displayId, chosen);
        if (!ok) {
            self.overrideJournal.markPreferredMode(displayId, false);
        }
        return ok;
    }

    static boolean invokeSetUserPreferredDisplayMode(AndroidDisplayPowerHelper self, Display disp, int displayId, Display.Mode chosen) {
        if (disp != null) {
            try {
                Method dispSet = AndroidServices.findMethodOrNull(Display.class, "setUserPreferredDisplayMode", Display.Mode.class);
                if (dispSet != null) { dispSet.invoke(disp, chosen); return true; }
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_SET_EDID_DISP_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        try {
            Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object dmg = dmgCls.getMethod("getInstance").invoke(null);
            Method dmgSet = AndroidServices.findMethodOrNull(dmgCls, "setUserPreferredDisplayMode", int.class, Display.Mode.class);
            if (dmg != null && dmgSet != null) { dmgSet.invoke(dmg, displayId, chosen); return true; }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_SET_EDID_DMG_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
        }
        try {
            Method setM = AndroidServices.findMethodOrNull(DisplayManager.class, "setUserPreferredDisplayMode", int.class, Display.Mode.class);
            if (setM != null && self.services.displayManager != null) {
                setM.invoke(self.services.displayManager, displayId, chosen);
                return true;
            }
            if (self.services.iDisplayManager != null) {
                for (Method m : self.services.iDisplayManager.getClass().getMethods()) {
                    if (!"setUserPreferredDisplayMode".equals(m.getName())) continue;
                    int pc = m.getParameterCount();
                    if (pc == 2) { m.invoke(self.services.iDisplayManager, displayId, chosen); return true; }
                    if (pc == 3 && m.getParameterTypes()[2] == boolean.class) {
                        m.invoke(self.services.iDisplayManager, displayId, chosen, true);
                        return true;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_SET_EDID_MODE_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
        }
        ShellCommand.Result res = ShellCommand.runWithTimeout(
                new String[]{
                        "/system/bin/cmd", "display", "set-user-preferred-display-mode",
                        Integer.toString(chosen.getPhysicalWidth()),
                        Integer.toString(chosen.getPhysicalHeight()),
                        String.format(Locale.US, "%.2f", chosen.getRefreshRate()),
                        Integer.toString(displayId)
                }, 2500L);
        return isCmdDisplaySuccess(res);
    }

    static boolean clearUserPreferredDisplayMode(AndroidDisplayPowerHelper self, Display disp, int displayId) {
        if (displayId <= 0) return false;
        self.overrideJournal.markPreferredMode(displayId, false);
        if (disp != null) {
            try {
                Method dispClear = AndroidServices.findMethodOrNull(Display.class, "clearUserPreferredDisplayMode");
                if (dispClear != null) { dispClear.invoke(disp); return true; }
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_CLEAR_EDID_DISP_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        try {
            Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object dmg = dmgCls.getMethod("getInstance").invoke(null);
            Method dmgSet = AndroidServices.findMethodOrNull(dmgCls, "setUserPreferredDisplayMode", int.class, Display.Mode.class);
            if (dmg != null && dmgSet != null) { dmgSet.invoke(dmg, displayId, null); return true; }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_CLEAR_EDID_DMG_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
        }
        try {
            Method clearM = AndroidServices.findMethodOrNull(DisplayManager.class, "clearUserPreferredDisplayMode", int.class);
            if (clearM != null && self.services.displayManager != null) {
                clearM.invoke(self.services.displayManager, displayId);
                return true;
            }
            if (self.services.iDisplayManager != null) {
                for (Method m : self.services.iDisplayManager.getClass().getMethods()) {
                    if ("clearUserPreferredDisplayMode".equals(m.getName()) && m.getParameterCount() == 1) {
                        m.invoke(self.services.iDisplayManager, displayId);
                        return true;
                    }
                }
                for (Method m : self.services.iDisplayManager.getClass().getMethods()) {
                    if (!"setUserPreferredDisplayMode".equals(m.getName())) continue;
                    int pc = m.getParameterCount();
                    if (pc == 2) { m.invoke(self.services.iDisplayManager, displayId, null); return true; }
                    if (pc == 3 && m.getParameterTypes()[2] == boolean.class) {
                        m.invoke(self.services.iDisplayManager, displayId, null, true);
                        return true;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.err.println("OPALDESK_CLEAR_EDID_MODE_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
        }
        ShellCommand.Result res = ShellCommand.runWithTimeout(
                new String[]{"/system/bin/cmd", "display", "clear-user-preferred-display-mode", Integer.toString(displayId)},
                2500L);
        return isCmdDisplaySuccess(res);
    }

    static boolean isCmdDisplaySuccess(ShellCommand.Result res) {
        if (res == null || !res.isSuccess()) return false;
        String out = (res.output != null) ? res.output.toLowerCase(Locale.US) : "";
        return !out.contains("error") && !out.contains("exception") && !out.contains("unknown command");
    }

    static boolean setForcedExternalDisplayScalingMode(AndroidDisplayPowerHelper self, int displayId, int mode) {
        if (displayId <= 0) return false;
        int safeMode = (mode == 1) ? 1 : 0;
        if (self.services.iWindowManager != null && self.services.setForcedDisplayScalingModeMethod != null) {
            if (safeMode == 1) self.overrideJournal.markScaling(displayId, true);
            try {
                self.services.setForcedDisplayScalingModeMethod.invoke(self.services.iWindowManager, displayId, safeMode);
                if (safeMode == 0) self.overrideJournal.markScaling(displayId, false);
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_FORCED_SCALING_BINDER_WARN id=" + displayId
                        + " mode=" + safeMode + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        // Some platform/OEM shell implementations ignore the display argument and
        // change Display 0. Never use an unverified shell fallback for scaling.
        System.err.println("OPALDESK_EXT_SCALING_UNAVAILABLE id=" + displayId + " mode=" + safeMode);
        return false;
    }

    static boolean setForcedExternalDisplaySize(AndroidDisplayPowerHelper self, int displayId, int width, int height) {
        if (displayId <= 0 || width <= 0 || height <= 0) return false;
        self.overrideJournal.markSize(displayId, true);
        if (self.services.iWindowManager != null && self.services.setForcedDisplaySizeMethod != null) {
            try {
                self.services.setForcedDisplaySizeMethod.invoke(self.services.iWindowManager, displayId, width, height);
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_FORCED_SIZE_BINDER_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        ShellCommand.Result res = ShellCommand.runWithTimeout(
                new String[]{"/system/bin/cmd", "window", "size", width + "x" + height, "-d", Integer.toString(displayId)},
                2500L);
        if (res.isSuccess()) {
            return true;
        }
        self.overrideJournal.markSize(displayId, false);
        return false;
    }

    static boolean clearForcedExternalDisplaySize(AndroidDisplayPowerHelper self, int displayId) {
        if (displayId <= 0) return false;
        self.overrideJournal.markSize(displayId, false);
        if (self.services.iWindowManager != null && self.services.clearForcedDisplaySizeMethod != null) {
            try {
                self.services.clearForcedDisplaySizeMethod.invoke(self.services.iWindowManager, displayId);
                return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                System.err.println("OPALDESK_CLEAR_FORCED_SIZE_BINDER_WARN id=" + displayId + ": " + AndroidServices.unwrapMessage(e));
            }
        }
        ShellCommand.Result res = ShellCommand.runWithTimeout(
                new String[]{"/system/bin/cmd", "window", "size", "reset", "-d", Integer.toString(displayId)},
                2500L);
        return res.isSuccess();
    }

    static void clearAllForcedExternalDisplaySizes(AndroidDisplayPowerHelper self) {
        ExternalDisplayOverrideJournal.Snapshot snap = self.overrideJournal.drainAll();
        ExternalDisplayOverrideJournal.applySnapshot(snap, self.createOverrideResetter());
    }

}
