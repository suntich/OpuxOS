package io.github.lengsukq.opaldesk.daemon.platform;

/** Pure JVM policy for the root-to-shell bootstrap. */
public final class ShellIdentityPolicy {
    private ShellIdentityPolicy() {}

    public static boolean isShellContext(String context) {
        return "u:r:shell:s0".equals(context);
    }

    public static boolean isVerifiedIdentity(int uid, int euid, int gid, int egid, String context) {
        return uid == 2000 && euid == 2000 && gid == 2000 && egid == 2000 && isShellContext(context);
    }

    /** Verify kernel credentials, including saved and filesystem IDs, not only effective UID.
     * The SELinux label is intentionally not treated as proof of Linux credential isolation. */
    public static boolean hasDroppedRootCredentials(String status, int[] allowedGroups) {
        if (status == null || allowedGroups == null) return false;
        java.util.Map<String, String> fields = new java.util.HashMap<>();
        for (String line : status.split("\\n")) {
            int sep = line.indexOf(':');
            if (sep > 0) fields.put(line.substring(0, sep), line.substring(sep + 1).trim());
        }
        for (String key : new String[]{"Uid", "Gid"}) {
            String ids = fields.get(key);
            if (ids == null || !ids.matches("2000\\s+2000\\s+2000\\s+2000")) return false;
        }
        for (String key : new String[]{"CapInh", "CapPrm", "CapEff", "CapAmb"}) {
            String value = fields.get(key);
            if (value == null || !value.matches("0+")) return false;
        }
        if (!"1".equals(fields.get("NoNewPrivs"))) return false;
        String groups = fields.get("Groups");
        if (groups == null) return false;
        if (!groups.isEmpty()) {
            for (String group : groups.split("\\s+")) {
                int gid;
                try { gid = Integer.parseInt(group); } catch (NumberFormatException ex) { return false; }
                boolean allowed = false;
                for (int candidate : allowedGroups) if (gid == candidate) { allowed = true; break; }
                if (!allowed || gid == 0 || gid == 1000) return false;
            }
        }
        return true;
    }
}
