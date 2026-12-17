package io.github.lengsukq.opaldesk.input;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** User preferences are targets, not measurements or declarations of codec support. */
public final class FrameRatePolicy {
    private FrameRatePolicy() {}

    public static final int AUTO = 0;
    public static final int MIN_DISPLAY = 24; // Keep cinematic and EDID modes valid.
    public static final int MIN_TARGET = 30;
    public static final int MAX_TARGET = 185;
    public static final List<Integer> PRESETS = Collections.unmodifiableList(
            Arrays.asList(AUTO, 60, 90, 100, 120, 144, 165, MAX_TARGET));

    public static boolean isValidTarget(int value) {
        return value == AUTO || (value >= MIN_TARGET && value <= MAX_TARGET);
    }

    public static int targetOrAuto(int value) {
        return isValidTarget(value) ? value : AUTO;
    }

    /** An invalid edit must never silently reset a user's selection or send a resize. */
    public static Integer parseCustom(String draft, int ceiling) {
        if (draft == null || draft.length() < 2 || draft.length() > 3) return null;
        int value = 0;
        for (int i = 0; i < draft.length(); i++) {
            char digit = draft.charAt(i);
            if (digit < '0' || digit > '9') return null;
            value = value * 10 + digit - '0';
        }
        return value >= MIN_TARGET && value <= Math.min(ceiling, MAX_TARGET) ? value : null;
    }

    /** RESIZE_CONFIG encodes hundredths of a frame; zero leaves the encoder rate alone. */
    public static int resizeFpsX100(int fps) {
        return fps <= 0 ? 0 : Math.min(MAX_TARGET, Math.max(MIN_DISPLAY, fps)) * 100;
    }

    public static int autoRate(float panelHz) {
        if (Float.isNaN(panelHz) || Float.isInfinite(panelHz)) return 60;
        return Math.min(MAX_TARGET, Math.max(60, Math.round(panelHz)));
    }

    /** Standalone windows retain their low-cost 60 fps default; explicit targets opt in. */
    public static int request(int target, int automatic, int ceiling) {
        int selected = targetOrAuto(target);
        int request = selected == AUTO ? autoRate(automatic) : selected;
        return Math.min(request, Math.max(MIN_TARGET, ceiling));
    }
}
