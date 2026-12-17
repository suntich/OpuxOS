package io.github.lengsukq.opaldesk.daemon.util;

import java.util.Locale;

/** Stable app and profile identities shared by window memory, launchers and remote sessions. */
public final class AppIdentity {
    private AppIdentity() {}

    public static final int PRIMARY_USER_ID = 0;
    // Canonical wire profile types shared across daemon, Android Helper, macOS, Web/Windows, and Receiver.
    public static final String PROFILE_PRIMARY = "";
    public static final String PROFILE_CLONE = "clone";
    public static final String PROFILE_WORK = "work";
    public static final String PROFILE_PRIVATE = "private";
    public static final String PROFILE_SECONDARY = "profile";

    public static final int FLAG_MANAGED_PROFILE = 0x00000020;
    // Well-known secondary user IDs assigned by mainstream Android implementations for app clones.
    private static final int USER_ID_CLONE_999 = 999; // MIUI/HyperOS, ColorOS, OriginOS, etc.
    private static final int USER_ID_CLONE_95 = 95;   // Samsung Dual Messenger
    private static final int USER_ID_CLONE_128 = 128; // Huawei/Honor App Twin

    /**
     * Classifies a user profile into a stable cross-platform tag:
     * {@code ""}, {@code "clone"}, {@code "work"}, {@code "private"}, or {@code "profile"}.
     */
    public static String classifyProfileType(int userId, String name, int flags, String userType) {
        if (userId <= PRIMARY_USER_ID) {
            return PROFILE_PRIMARY;
        }
        String ut = (userType != null) ? userType.toUpperCase(Locale.ROOT) : "";
        if (ut.contains("PRIVATE")) {
            return PROFILE_PRIVATE;
        }
        if (ut.contains("CLONE")) {
            return PROFILE_CLONE;
        }
        if ((flags & FLAG_MANAGED_PROFILE) != 0 || ut.contains("MANAGED")) {
            return PROFILE_WORK;
        }
        if (userId == USER_ID_CLONE_999 || userId == USER_ID_CLONE_95 || userId == USER_ID_CLONE_128) {
            return PROFILE_CLONE;
        }
        String n = (name != null) ? name.toLowerCase(Locale.ROOT) : "";
        if (n.contains("clone")
                || n.contains("dual")
                || n.contains("xspace")
                || n.contains("multiapp")
                || n.contains("twin")
                || n.contains("parallel")
                || n.contains("分身")
                || n.contains("双开")
                || n.contains("多开")) {
            return PROFILE_CLONE;
        }
        if (n.contains("work") || n.contains("工作")) {
            return PROFILE_WORK;
        }
        if (n.contains("private") || n.contains("隐私")) {
            return PROFILE_PRIVATE;
        }
        return PROFILE_SECONDARY;
    }

    public static String normalizeProfileType(String raw, int userId) {
        if (userId <= PRIMARY_USER_ID) {
            return PROFILE_PRIMARY;
        }
        if (raw == null || raw.trim().isEmpty()) {
            return classifyProfileType(userId, "", 0, "");
        }
        String clean = raw.trim().toLowerCase(Locale.ROOT);
        if (PROFILE_CLONE.equals(clean)
                || PROFILE_WORK.equals(clean)
                || PROFILE_PRIVATE.equals(clean)
                || PROFILE_SECONDARY.equals(clean)) {
            return clean;
        }
        return classifyProfileType(userId, clean, 0, clean);
    }

    /**
     * Formats the canonical cross-platform application identity key.
     * User 0 maps to plain {@code pkg} for 100% backward compatibility with persisted config/prefs;
     * secondary users map to {@code pkg + "#u" + userId}.
     */
    public static String formatAppKey(String pkg, int userId) {
        String safePkg = (pkg != null) ? pkg.trim() : "";
        if (safePkg.isEmpty()) return "";
        return (userId > PRIMARY_USER_ID) ? (safePkg + "#u" + userId) : safePkg;
    }
}
