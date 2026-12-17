package io.github.lengsukq.opaldesk.daemon.input;

import android.view.MotionEvent;
import io.github.lengsukq.opaldesk.daemon.compositor.WindowSession;

final class MotionTarget {
    final KeyTarget target;
    final MotionEvent event;
    final int width, height;
    final int nativeButton;
    final boolean raw, uhid;
    MotionTarget(WindowSession ws, MotionEvent event, int nativeButton) {
        this(ws, event, nativeButton, false, false);
    }
    MotionTarget(WindowSession ws, MotionEvent event, int nativeButton, boolean raw, boolean uhid) {
        this.target = new KeyTarget(ws);
        this.event = MotionEvent.obtain(event);
        this.width = ws.contentWidth;
        this.height = ws.contentHeight;
        this.nativeButton = nativeButton;
        this.raw = raw;
        this.uhid = uhid;
    }
}
