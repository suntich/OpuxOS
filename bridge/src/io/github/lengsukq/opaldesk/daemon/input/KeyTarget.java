package io.github.lengsukq.opaldesk.daemon.input;

import android.view.KeyEvent;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

final class KeyTarget {
    final WindowSession window;
    final int display, task;
    final String unique;
    final KeyEvent nativeDown;
    KeyTarget(WindowSession ws) {
        this(ws, null);
    }
    KeyTarget(WindowSession ws, KeyEvent nativeDown) {
        window = ws; display = ws.displayId; task = ws.taskId;
        unique = ws.vdUniqueId;
        this.nativeDown = nativeDown == null ? null : new KeyEvent(nativeDown);
    }
    boolean matches(WindowSession ws) {
        return ws == window && ws.isLive() && ws.displayId == display &&
                ws.taskId == task && java.util.Objects.equals(ws.vdUniqueId, unique);
    }
}
