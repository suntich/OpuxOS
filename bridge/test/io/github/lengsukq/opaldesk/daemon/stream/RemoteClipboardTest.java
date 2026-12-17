package io.github.lengsukq.opaldesk.daemon.stream;

import java.util.HashMap;
import org.junit.Test;
import static org.junit.Assert.*;

public class RemoteClipboardTest {
    @Test public void staleSessionCannotWriteEvenWhenIdIsReused() {
        var sessions = new HashMap<Integer, ActiveRemoteSession>();
        var route = new RemoteClipboard(new Object(), sessions, () -> 1, null, null);
        var old = new ActiveRemoteSession(1, 1, false, false, "", "", 0, "");
        sessions.put(1, old);
        assertEquals(1, route.clipboardPollOwner());
        assertTrue(route.canWriteClipboard(1, old, OpalCastProtocol.TEXT_MODE_COMMIT_PASTE));
        var next = new ActiveRemoteSession(1, 1, false, true, "", "", 0, "");
        sessions.put(1, next);
        assertEquals(-1, route.clipboardPollOwner());
        assertFalse(route.canWriteClipboard(1, old, OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY));
        assertFalse(route.canWriteClipboard(1, next, OpalCastProtocol.TEXT_MODE_COMMIT_PASTE));
        next.closed = true;
        assertFalse(route.canWriteClipboard(1, next, OpalCastProtocol.TEXT_MODE_SET_CLIPBOARD_ONLY));
    }
}
