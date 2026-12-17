package io.github.lengsukq.opaldesk.daemon.contract;

/** AOSP display flags and policies used by local and remote displays. */
public final class DisplayContract {
    private DisplayContract() {}

    // ---- Physical External Display Scaling Modes (TX_SET_EXTERNAL_DISPLAY_MODE) ----
    /** Smart auto: disables OS scaling strictly at 1:1 native size when pixel anisotropy is detected. */
    public static final int EXTERNAL_SCALING_SMART_AUTO = 0;
    /** Explicit user opt-in: 1:1 native pixel output with OS scaling disabled (fixes 4:3 / portable black bars). */
    public static final int EXTERNAL_SCALING_NATIVE_1TO1 = 1;
    /** Explicit restore/revert: always re-enable standard OS AUTO scaling (used by 15s black-screen auto-revert). */
    public static final int EXTERNAL_SCALING_FORCE_SYSTEM_AUTO = 2;

    // ---- VirtualDisplay Flag Bitmasks (AOSP DisplayManager constants) ----
    /** VIRTUAL_DISPLAY_FLAG_PUBLIC (1<<0) | VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY (1<<3) */
    public static final int VD_FLAGS_BASE_PUBLIC = (1 << 0) | (1 << 3);
    /**
     * Trusted VirtualDisplay flags granted to {@code com.android.shell} (uid=2000) that participate
     * in Android's global focus & InputMethodManagerService handoff:
     * PUBLIC (0x1) | OWN_CONTENT_ONLY (0x8) | SUPPORTS_TOUCH (0x40) | TRUSTED (0x400).
     * Intentionally omits OWN_FOCUS (0x4000) and STEAL_TOP_FOCUS_DISABLED (0x10000) so tapping any
     * EditText inside an isolated app window transfers IMMS client focus and opens the system IME.
     * Excludes PRESENTATION (0x2) so video apps never show "casting to external screen" placeholders.
     */
    public static final int VD_FLAGS_TRUSTED_IME = 0x00449;
    public static final int VD_FLAGS_TRUSTED_ISOLATED = 0x14449;
    public static final int VD_FLAGS_TRUSTED_FOCUS = 0x04449;
    /** DisplayManager.VIRTUAL_DISPLAY_FLAG_TRUSTED (1<<10): permits local IME & system input policies. */
    public static final int VD_FLAG_TRUSTED = 1 << 10;
    public static final int VD_FLAG_SECURE = 0x0004;
    /** DisplayManager.VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL (1<<8): never dump tasks onto Display 0. */
    public static final int VD_FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    /**
     * AOSP {@code WindowManager.REMOVE_CONTENT_MODE_DESTROY = 2}
     * ({@code UNDEFINED = 0}, {@code MOVE_TO_PRIMARY = 1}, {@code DESTROY = 2}):
     * destroys residual tasks on VirtualDisplay removal instead of migrating them onto Display 0.
     */
    public static final int REMOVE_CONTENT_MODE_DESTROY = 2;

    // ---- Display IME Policies (WindowManagerPolicyConstants) ----
    public static final int DISPLAY_IME_POLICY_LOCAL = 0;
    public static final int DISPLAY_IME_POLICY_FALLBACK_DISPLAY = 1;
    public static final int DISPLAY_IME_POLICY_HIDE = 2;
}
