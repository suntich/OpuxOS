package io.github.lengsukq.opaldesk.input;

import java.util.Locale;

/** No persisted device identifiers, event stream, key codes or touch data in this protocol. */
public final class MouseCrossing {
    private MouseCrossing() {}

    // Otherwise the request is the nonnegative *source* display. The peer cannot choose a destination.
    public static final int VERIFY = -1;
    public static final int CLEAR = -2;

    /** Android InputDevice constants. A combined keyboard/touchpad/pen must keep its original target. */
    private static final int MOUSE = 0x2002, TOUCHPAD = 0x100008, TOUCH = 0x1002, STYLUS = 0x4002,
            JOYSTICK = 0x1000010, GAMEPAD = 0x401, ALPHABETIC = 2;

    public static boolean dedicated(String name, int sources, int keyboardType, boolean virtual, boolean external) {
        if (!external || virtual || keyboardType == ALPHABETIC || (sources & MOUSE) != MOUSE
                || (sources & TOUCHPAD) == TOUCHPAD || (sources & TOUCH) == TOUCH
                || (sources & STYLUS) == STYLUS || (sources & GAMEPAD) == GAMEPAD
                || (sources & JOYSTICK) == JOYSTICK || name == null || name.isEmpty()) return false;
        String label = name.toLowerCase(Locale.ROOT);
        return !label.startsWith("opaldesk virtual") && !label.contains("touchpad")
                && !label.contains("trackpad") && !label.contains("stylus") && !label.contains(" pen")
                && !label.contains("m-pencil") && !label.contains("consumer control")
                && !label.contains("system control") && !label.contains("system multi axis");
    }
}
