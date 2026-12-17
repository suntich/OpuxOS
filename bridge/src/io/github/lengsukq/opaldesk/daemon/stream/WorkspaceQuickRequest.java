package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.util.SimpleJson;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/** Additive v2 WINDOW_ACTION envelope. Values are selections from an issued snapshot, not app IDs. */
public final class WorkspaceQuickRequest {
    static final String ACTION = "workspace_quick";
    static final int VERSION = 1;
    static final int MAX_BYTES = 1024;
    public static final int MAX_REPLY_BYTES = 48 * 1024;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Set<String> COMMANDS = Set.of("launch", "focus", "switch_group", "restore_layout", "minimize");
    public final String requestId;
    public final String op;
    public final String scope;
    public final String targetId;
    public final boolean confirmed;

    private WorkspaceQuickRequest(String requestId, String op, String scope, String targetId, boolean confirmed) {
        this.requestId = requestId;
        this.op = op;
        this.scope = scope;
        this.targetId = targetId;
        this.confirmed = confirmed;
    }

    static WorkspaceQuickRequest decode(byte[] payload) {
        if (payload == null || payload.length < 2 || payload.length > MAX_BYTES) return null;
        try {
            var json = SimpleJson.parseObject(new String(payload, StandardCharsets.UTF_8));
            if (!ACTION.equals(json.getString("action", ""))) return null;
            String requestId = json.getString("requestId", "");
            if (!isToken(requestId)) return null;
            String op = json.getString("op", "");
            String scope = json.getString("scope", "");
            String id = json.getString("id", "");
            boolean confirmed = json.getBoolean("confirmed", false);
            if ("snapshot".equals(op) && scope.isEmpty() && id.isEmpty() && !confirmed) {
                return new WorkspaceQuickRequest(requestId, op, "", "", false);
            }
            if (!COMMANDS.contains(op) || !isToken(scope) || !isToken(id)
                    || confirmed != "restore_layout".equals(op)) return null;
            return new WorkspaceQuickRequest(requestId, op, scope, id, confirmed);
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    static String status(String id, String status) {
        return new SimpleJson.ObjectBuilder().put("requestId", id).put("status", status).build();
    }

    private static boolean isToken(String value) { return TOKEN.matcher(value).matches(); }
}
