package io.github.lengsukq.opaldesk.daemon.stream;

import android.view.MotionEvent;

// Only button edges allocate this plan. Movement stays on the existing session hot path.
final class ButtonEdge {
    final int changed, next, motionAction;
    private ButtonEdge(int changed, int next, int motionAction) {
        this.changed = changed;
        this.next = next;
        this.motionAction = motionAction;
    }
    boolean isChord() { return motionAction == MotionEvent.ACTION_MOVE; }
    static ButtonEdge of(int held, int reported, int actionButton, boolean down) {
        int changed = actionButton;
        // Reports describe one edge. Never adopt unrelated or intercepted buttons from the wire mask.
        if (Integer.bitCount(changed) != 1) return null;
        int next = down ? held | changed : held & ~changed;
        if (next == held) return null;
        return new ButtonEdge(changed, next, held == 0 ? MotionEvent.ACTION_DOWN :
                next == 0 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE);
    }
}
