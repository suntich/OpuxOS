package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.ipc.BridgeProtocol;

import org.junit.Test;


import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PhysicalKeyboardPolicyTest {

    @Test
    public void physicalKeyboardPolicySelectsLocalWindowImeAndUhidKeyboardDelivery() {
        // Distinguish real physical alphabetic keyboards from mice, media buttons, built-in & UHID keyboards
        assertTrue(MouseRoutingPolicy.isPhysicalAlphabeticKeyboard(
                "Keychron K3 Pro", MouseRoutingPolicy.SOURCE_KEYBOARD,
                MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC, false, true));
        assertFalse(MouseRoutingPolicy.isPhysicalAlphabeticKeyboard(
                "BT5.0 Mouse", MouseRoutingPolicy.SOURCE_MOUSE, 0, false, true));
        assertFalse(MouseRoutingPolicy.isPhysicalAlphabeticKeyboard(
                "OpalDesk Virtual Keyboard 12", MouseRoutingPolicy.SOURCE_KEYBOARD,
                MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC, false, true));
        assertFalse(MouseRoutingPolicy.isPhysicalAlphabeticKeyboard(
                "AirPods AVRCP", MouseRoutingPolicy.SOURCE_KEYBOARD, 1, false, true));

        // Trusted OpalWin-* uses DISPLAY_IME_POLICY_LOCAL when physical keyboard is connected (local/external DeX)
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_LOCAL,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(true, false, true));
        // Without physical keyboard -> FALLBACK_DISPLAY so phone trackpad / touch pops soft keyboard on Display 0
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(false, false, true));
        // During remote PC/tablet casting -> always FALLBACK_DISPLAY so sender phone IME stays out of remote desktop
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(true, true, true));
        // Untrusted displays never request DISPLAY_IME_POLICY_LOCAL (avoids WMS SecurityException)
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(true, false, false));

        // Physical key events prefer per-display kernel UHID keyboard in AUTO & UHID modes (preserving positive deviceId
        // for CJK IME candidate bars), while honoring explicit INPUT_BACKEND_SYSTEM and skipping non-physical events
        assertTrue(MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(
                BridgeProtocol.INPUT_BACKEND_AUTO, true, true));
        assertTrue(MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(
                BridgeProtocol.INPUT_BACKEND_UHID, true, true));
        assertFalse(MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(
                BridgeProtocol.INPUT_BACKEND_SYSTEM, true, true));
        assertFalse(MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(
                BridgeProtocol.INPUT_BACKEND_AUTO, false, true));
        assertFalse(MouseRoutingPolicy.shouldPreferUhidForPhysicalKey(
                BridgeProtocol.INPUT_BACKEND_AUTO, true, false));

        // Do not fire Display 0 soft-keyboard fallback probe when physical keyboard owns local window IME
        assertFalse(MouseRoutingPolicy.shouldRunFallbackImeProbe(false, true, false));
        assertTrue(MouseRoutingPolicy.shouldRunFallbackImeProbe(false, false, false));
        assertTrue(MouseRoutingPolicy.shouldRunFallbackImeProbe(false, true, true));
        assertFalse(MouseRoutingPolicy.shouldRunFallbackImeProbe(true, false, false));
        assertFalse(MouseRoutingPolicy.shouldRunFallbackImeProbe(true, false, true));
    }

    @Test
    public void configurableDexImeModesAndPogoKeyboardDetectionBehaveDeterministically() {
        // Built-in tablet Pogo-Pin / dock keyboards are recognized for IME switching without matching phone gpio-keys
        assertTrue(MouseRoutingPolicy.isAlphabeticHardwareKeyboardForIme(
                "Xiaomi Pad Keyboard", MouseRoutingPolicy.SOURCE_KEYBOARD,
                MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC, false, false));
        assertTrue(MouseRoutingPolicy.isAlphabeticHardwareKeyboardForIme(
                "pogo-kbd", MouseRoutingPolicy.SOURCE_KEYBOARD,
                MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC, false, false));
        assertFalse(MouseRoutingPolicy.isAlphabeticHardwareKeyboardForIme(
                "gpio-keys", MouseRoutingPolicy.SOURCE_KEYBOARD,
                MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC, false, false));
        assertFalse(MouseRoutingPolicy.isAlphabeticHardwareKeyboardForIme(
                "OpalDesk Virtual Keyboard 4", MouseRoutingPolicy.SOURCE_KEYBOARD,
                MouseRoutingPolicy.KEYBOARD_TYPE_ALPHABETIC, false, false));

        // DEX_IME_DISPLAY_ALWAYS_LOCAL forces LOCAL even without physical keyboard, including remote cast
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_LOCAL,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(
                        false, false, true, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL, false));
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_LOCAL,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(
                        false, true, true, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL, true));
        // Untrusted VirtualDisplays still degrade safely to FALLBACK_DISPLAY to avoid WMS SecurityException
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(
                        false, false, false, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL, false));

        // DEX_IME_DISPLAY_FALLBACK_HOST keeps FALLBACK_DISPLAY even with physical keyboard
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(
                        true, false, true, BridgeProtocol.DEX_IME_DISPLAY_FALLBACK_HOST, false));

        // muteHostImeOnCast routes trusted cast displays to LOCAL (0), never HIDE (2), so apps keep
        // valid IMMS connections and OpalDeskImeService receives show/hide/commit events cleanly.
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_LOCAL,
                MouseRoutingPolicy.resolveWindowDisplayImePolicy(
                        false, true, true, BridgeProtocol.DEX_IME_DISPLAY_AUTO, true));
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_LOCAL,
                MouseRoutingPolicy.resolveRemoteOuterDisplayImePolicy(
                        BridgeProtocol.DEX_IME_DISPLAY_AUTO, true, true));
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_LOCAL,
                MouseRoutingPolicy.resolveRemoteOuterDisplayImePolicy(
                        BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL, true, true));
        assertEquals(BridgeProtocol.DISPLAY_IME_POLICY_FALLBACK_DISPLAY,
                MouseRoutingPolicy.resolveRemoteOuterDisplayImePolicy(
                        BridgeProtocol.DEX_IME_DISPLAY_AUTO, false, true));

        // Physical external monitor forces LOCAL in both AUTO and ALWAYS_LOCAL unless FALLBACK_HOST
        assertTrue(MouseRoutingPolicy.shouldForcePhysicalExternalDisplayLocalIme(
                true, false, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL));
        assertTrue(MouseRoutingPolicy.shouldForcePhysicalExternalDisplayLocalIme(
                true, false, BridgeProtocol.DEX_IME_DISPLAY_AUTO));
        assertTrue(MouseRoutingPolicy.shouldForcePhysicalExternalDisplayLocalIme(
                true, true, BridgeProtocol.DEX_IME_DISPLAY_AUTO));
        assertFalse(MouseRoutingPolicy.shouldForcePhysicalExternalDisplayLocalIme(
                true, true, BridgeProtocol.DEX_IME_DISPLAY_FALLBACK_HOST));
        assertFalse(MouseRoutingPolicy.shouldForcePhysicalExternalDisplayLocalIme(
                false, true, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL));

        // Display 0 fallback IME probe is suppressed in ALWAYS_LOCAL so Display 0 never steals focus
        assertFalse(MouseRoutingPolicy.shouldRunFallbackImeProbe(
                false, false, false, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL));
        assertFalse(MouseRoutingPolicy.shouldRunFallbackImeProbe(
                false, false, true, BridgeProtocol.DEX_IME_DISPLAY_ALWAYS_LOCAL));
        assertTrue(MouseRoutingPolicy.shouldRunFallbackImeProbe(
                false, true, false, BridgeProtocol.DEX_IME_DISPLAY_FALLBACK_HOST));
    }
}
