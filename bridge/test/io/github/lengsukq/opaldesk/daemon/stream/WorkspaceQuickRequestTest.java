package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.util.SimpleJson;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.junit.Assert.*;

public class WorkspaceQuickRequestTest {
    @Test public void snapshotAndExplicitRestoreUseOnlyOpaqueTargets() {
        var snapshot = decode("{\"action\":\"workspace_quick\",\"requestId\":\"A-21\",\"op\":\"snapshot\"}");
        assertNotNull(snapshot);
        assertEquals("A-21", snapshot.requestId);
        assertEquals("snapshot", snapshot.op);
        assertEquals("", snapshot.scope);

        var request = command("restore_layout", "t_42", "l_0", true);
        assertNotNull(request);
        assertEquals("t_42", request.scope);
        assertEquals("l_0", request.targetId);
        assertTrue(request.confirmed);
    }

    @Test public void rejectsUntypedTargetCircularCommandAndUnconfirmedRestore() {
        assertNull(command("restore_layout", "abc", "l_0", false));
        assertNull(command("launch", "abc", "a_0", true));
        assertNull(command("launch", "", "a_0", false));
        assertNull(command("launch", "abc", "com.other.package", false));
        assertNull(command("close_all", "abc", "w_1", false));
        assertNull(command("stop", "abc", "w_1", false));
        assertNull(command("launch", "a".repeat(65), "a_0", false));
        assertNull(decode("{\"action\":\"launch\",\"pkg\":\"x.y\",\"requestId\":\"a\"}"));
        assertNull(decode("{\"action\":\"workspace_quick\",\"requestId\":\"id\",\"op\":\"snapshot\",\"padding\":\"" +
                "a".repeat(WorkspaceQuickRequest.MAX_BYTES) + "\"}"));
    }

    @Test public void deviceStateOnlyEmitsVersionAndReplyForDesktopWorkspaceAdvertising() {
        var device = new OpalCastProtocol.DeviceState("Test", 3, 0, 1200, 800, 160, 60, 0, 8000, -1,
                false, true, 1, false, 0, "DEX", "", "", Collections.emptyList(), Collections.emptyList(), "", "", "");
        String reply = WorkspaceQuickRequest.status("42", "busy");
        var legacy = SimpleJson.parseObject(new String(OpalCastSessionPayloads.encodeDeviceState(device), StandardCharsets.UTF_8));
        assertFalse(legacy.has("workspaceQuickVersion"));
        var state = SimpleJson.parseObject(new String(OpalCastSessionPayloads.encodeDeviceState(
                device, null, false, true, reply), StandardCharsets.UTF_8));
        assertEquals("Test", state.getString("deviceName", ""));
        assertEquals(0, state.getInt("displayMode", -1));
        assertEquals(1, state.getInt("workspaceQuickVersion", -1));
        assertTrue(state.has("workspaceQuick"));
        var ended = SimpleJson.parseObject(new String(OpalCastSessionPayloads.encodeDesktopUserExit(device), StandardCharsets.UTF_8));
        assertFalse(ended.has("workspaceQuickVersion"));
    }

    private static WorkspaceQuickRequest command(String op, String scope, String id, boolean confirmed) {
        return decode(new SimpleJson.ObjectBuilder().put("action", "workspace_quick").put("requestId", "123")
                .put("op", op).put("scope", scope).put("id", id).put("confirmed", confirmed).build());
    }

    private static WorkspaceQuickRequest decode(String json) {
        return WorkspaceQuickRequest.decode(json.getBytes(StandardCharsets.UTF_8));
    }
}
