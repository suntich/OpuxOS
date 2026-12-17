package io.github.lengsukq.opaldesk.daemon.input;

import android.view.InputDevice;

/** Native, opt-in classification; never takes ownership of an existing keyboard or mouse. */
final class BetaPeripheralPolicy {
    enum Kind { NONE, TABLET, TOUCHSCREEN, GAMEPAD, OTHER, POINTER, KEYBOARD }

    static Kind classify(String name, int sources, int keyboardType, boolean virtual,
            boolean external) {
        if (virtual || !external || (name != null && name.startsWith("OpalDesk Virtual"))) return Kind.NONE;
        // Existing mouse/keyboard router remains the exclusive owner of its interfaces.
        if (MouseRoutingPolicy.shouldRouteDevice(name, sources, keyboardType, virtual, external)
                || keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return Kind.NONE;
        // Trust Android's source mask, not a vendor name or exclusive axis combination.
        if (has(sources, InputDevice.SOURCE_STYLUS)) return Kind.TABLET;
        if (has(sources, InputDevice.SOURCE_TOUCHSCREEN)) return Kind.TOUCHSCREEN;
        if (has(sources, InputDevice.SOURCE_GAMEPAD) || has(sources, InputDevice.SOURCE_JOYSTICK)) return Kind.GAMEPAD;
        return Kind.OTHER;
    }

    static Kind classifyGlobal(String name, int sources, int keyboardType, boolean virtual, boolean external) {
        if (virtual || !external || (name != null && name.startsWith("OpalDesk Virtual"))) return Kind.NONE;
        if (has(sources, InputDevice.SOURCE_GAMEPAD) || has(sources, InputDevice.SOURCE_JOYSTICK)) return Kind.GAMEPAD;
        if (has(sources, InputDevice.SOURCE_STYLUS)) return Kind.TABLET;
        if (has(sources, InputDevice.SOURCE_TOUCHSCREEN)) return Kind.TOUCHSCREEN;
        if (has(sources, InputDevice.SOURCE_MOUSE) || has(sources, InputDevice.SOURCE_TOUCHPAD)) return Kind.POINTER;
        if (has(sources, InputDevice.SOURCE_KEYBOARD) && keyboardType != InputDevice.KEYBOARD_TYPE_NONE) {
            return Kind.KEYBOARD;
        }
        return Kind.NONE;
    }

    static int globalTarget(Kind kind, int physicalOuter) {
        // Gamepads must continue to reach the foreground app's own virtual display.
        return kind != Kind.NONE && kind != Kind.GAMEPAD && physicalOuter > 0 ? physicalOuter : -1;
    }

    static boolean canBindGlobal(Integer actualDisplayId) {
        // A primary-display association could already belong to another owner.
        return actualDisplayId != null && actualDisplayId < 0;
    }

    static boolean hasPhysicalGlobalTarget(int id, String uniqueId) {
        return id > 0 && uniqueId != null && uniqueId.startsWith("local:");
    }

    static boolean has(int sources, int source) {
        return (sources & source) == source;
    }

    // A descriptor is atomic. A combined pen/touch interface follows the pen target;
    // independently enumerated interfaces can be routed separately.
    static int desiredTarget(Kind kind, boolean active, int outer, int focused,
            boolean penExternal, boolean touchExternal) {
        if (!active || kind == Kind.NONE) return -1;
        if (kind == Kind.TABLET && !penExternal) return -1;
        if (kind == Kind.TOUCHSCREEN && !touchExternal) return -1;
        if (kind == Kind.GAMEPAD) return focused > 0 ? focused : -1;
        return outer > 0 ? outer : -1;
    }

    static boolean validDescriptor(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,128}");
    }

    static boolean canBind(Integer associatedDisplayId) {
        return associatedDisplayId != null && associatedDisplayId <= 0;
    }

    static boolean shouldListen(boolean enabled, boolean sessionActive) {
        return enabled && sessionActive;
    }

    static boolean acceptsSnapshot(long previous, long incoming) {
        return incoming > previous;
    }
}
