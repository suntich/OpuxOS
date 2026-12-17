package io.github.lengsukq.opaldesk.daemon.contract;

/** Input modes and IME identity shared by local routing, remote events and Binder. */
public final class InputContract {
    private InputContract() {}

    public static final int TRACKPAD_TOUCH_SWIPE = 0x40000000;

    public static final String OPALDESK_BRIDGE_IME_SERVICE_SUFFIX = "/.ime.OpalDeskImeService";
    public static final String OPALDESK_BRIDGE_IME_ID =
            BridgeBuildConfig.HELPER_PACKAGE + OPALDESK_BRIDGE_IME_SERVICE_SUFFIX;

    public static boolean isManagedOpalImeId(String imeId) {
        if (imeId == null || imeId.isEmpty()) return false;
        return OPALDESK_BRIDGE_IME_ID.equals(imeId.trim());
    }

    // ---- Physical External Mouse Output Routing Targets ----
    public static final int MOUSE_TARGET_LOCAL = 0;
    public static final int MOUSE_TARGET_EXTERNAL = 1;
    /** Transient runtime pin: associates external physical mice/keyboards to Display 0 while Local DeX is active. */
    public static final int MOUSE_TARGET_PIN_LOCAL_DISPLAY0 = 2;
    /** Releases transient Display 0 pin when Local DeX pauses or closes. */
    public static final int MOUSE_TARGET_UNPIN_LOCAL_DISPLAY0 = 3;
    /** Releases active external/remote display routing back to Display 0 without overwriting saved user prefs. */
    public static final int MOUSE_TARGET_RELEASE_EXTERNAL = 4;

    // ---- Input Backends & Status ----
    public static final int INPUT_BACKEND_AUTO = 0;
    public static final int INPUT_BACKEND_SYSTEM = 1;
    public static final int INPUT_BACKEND_UHID = 2;

    public static final int INJECT_STATUS_SYSTEM = 1;
    public static final int INJECT_STATUS_UHID = 2;
    public static final int INJECT_STATUS_BLOCKED = -1;

    // ---- User-Configurable DeX IME Display Modes ----
    /** Smart automatic policy: LOCAL on external displays & physical keyboards, FALLBACK on Display 0 touch. */
    public static final int DEX_IME_DISPLAY_AUTO = 0;
    /** Always render IME inside DeX / external monitor displays (never pop on Display 0). */
    public static final int DEX_IME_DISPLAY_ALWAYS_LOCAL = 1;
    /** Always route IME back to host phone Display 0. */
    public static final int DEX_IME_DISPLAY_FALLBACK_HOST = 2;

    // ---- Optional Physical Keyboard Soft-IME Override (show_ime_with_hard_keyboard) ----
    public static final int HARD_KBD_SOFT_IME_SYSTEM = -1;
    public static final int HARD_KBD_SOFT_IME_HIDE = 0;
    public static final int HARD_KBD_SOFT_IME_SHOW = 1;
}
