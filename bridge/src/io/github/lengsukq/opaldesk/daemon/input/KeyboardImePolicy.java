package io.github.lengsukq.opaldesk.daemon.input;

import static io.github.lengsukq.opaldesk.daemon.input.MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC;
import static io.github.lengsukq.opaldesk.daemon.input.MouseRoutingPolicy.SOURCE_KEYBOARD;
import static io.github.lengsukq.opaldesk.daemon.input.MouseRoutingPolicy.isPhysicalAlphabeticKeyboard;

final class KeyboardImePolicy {
    private KeyboardImePolicy() {}

    static boolean isAlphabeticHardwareKeyboardForIme(
            String name, int sources, int keyboardType, boolean isVirtual, boolean isExternal) {
        if (isPhysicalAlphabeticKeyboard(name, sources, keyboardType, isVirtual, isExternal)) {
            return true;
        }
        if (isVirtual) return false;
        if ((sources & SOURCE_KEYBOARD) != SOURCE_KEYBOARD || keyboardType != KEYBOARD_TYPE_ALPHABETIC) {
            return false;
        }
        if (name == null || name.isEmpty()) return false;
        if (name.startsWith("OpalDesk Virtual")) return false;
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("gpio")
                || lower.contains("pwrkey")
                || lower.contains("pon")
                || lower.contains("kpd")
                || lower.contains("headset")
                || lower.contains("jack")
                || lower.contains("hall")
                || lower.contains("virtual")
                || lower.contains("touch")) {
            return false;
        }
        return lower.contains("keyboard") || lower.contains("kbd") || lower.contains("pogo");
    }

    static boolean shouldRunFallbackImeProbe(
            boolean localImeActive,
            boolean hasPhysicalKeyboard,
            boolean remoteDesktopActive,
            int dexImeDisplayMode,
            boolean hasPhysicalExternalDisplay,
            boolean bridgeImeActive) {
        return shouldRunFallbackImeProbe(
                localImeActive,
                hasPhysicalKeyboard,
                remoteDesktopActive,
                dexImeDisplayMode,
                hasPhysicalExternalDisplay,
                bridgeImeActive,
                false,
                -1 /* HARD_KBD_SOFT_IME_SYSTEM */);
    }

    static boolean shouldRunFallbackImeProbe(
            boolean localImeActive,
            boolean hasPhysicalKeyboard,
            boolean remoteDesktopActive,
            int dexImeDisplayMode,
            boolean hasPhysicalExternalDisplay,
            boolean bridgeImeActive,
            boolean lastTapWasTouch,
            int showImeWithHardKeyboardMode) {
        return ImeDisplayPolicyResolver.shouldRunFallbackImeProbe(
                localImeActive,
                hasPhysicalKeyboard,
                remoteDesktopActive,
                dexImeDisplayMode,
                hasPhysicalExternalDisplay,
                bridgeImeActive,
                lastTapWasTouch,
                showImeWithHardKeyboardMode,
                false);
    }

    static boolean shouldBridgeHostImeWhenSystemInputShown(
            boolean remoteDesktopActive,
            boolean hasPhysicalExternalDisplay,
            boolean hasPhysicalKeyboard,
            boolean hasExternalTouchscreen,
            int dexImeDisplayMode) {
        return shouldBridgeHostImeWhenSystemInputShown(
                remoteDesktopActive,
                hasPhysicalExternalDisplay,
                hasPhysicalKeyboard,
                hasExternalTouchscreen,
                dexImeDisplayMode,
                false,
                -1 /* HARD_KBD_SOFT_IME_SYSTEM */);
    }

    static boolean shouldBridgeHostImeWhenSystemInputShown(
            boolean remoteDesktopActive,
            boolean hasPhysicalExternalDisplay,
            boolean hasPhysicalKeyboard,
            boolean hasExternalTouchscreen,
            int dexImeDisplayMode,
            boolean lastTapWasTouch,
            int showImeWithHardKeyboardMode) {
        // Only remote cast sessions summon the remote receiver's own IME when Display 0 has already
        // shown a soft keyboard. Local DeX and wired external monitors rely on the host phone's
        // native IME directly instead of stealing focus into an overlay/Presentation bridge.
        return remoteDesktopActive;
    }

}
