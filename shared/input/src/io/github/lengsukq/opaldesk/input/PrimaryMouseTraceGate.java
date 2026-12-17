package io.github.lengsukq.opaldesk.input;

/** A bounded, in-memory sampling gate shared by the two sides of the input transport. */
public final class PrimaryMouseTraceGate {
    public enum Phase { HOST, WINDOW, ROUTE, BINDER }

    private static final long SAMPLE_INTERVAL_MS = 5_000L;
    private static final long SAMPLE_LIFETIME_MS = 30_000L;
    private static final int PRIMARY_BUTTON = 1;
    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int CANCEL = 3;
    private static final int BUTTON_PRESS = 11;
    private static final int BUTTON_RELEASE = 12;
    private static final int EDGE_COUNT = 5;

    private long chosenAtMs = -1L;
    private long sampledDownTimeMs = -1L;
    private int sampledDevice;
    private int observed;

    public static boolean isEdge(int action) {
        return edgeIndex(action) >= 0;
    }

    public synchronized boolean shouldLog(Phase phase, boolean canStart, int action, long downTimeMs,
            int deviceId, int buttons, int changedButton, long nowMs) {
        int edge = edgeIndex(action);
        if (edge < 0 || deviceId <= 0 || downTimeMs < 0 || downTimeMs > nowMs
                || ((action == BUTTON_PRESS || action == BUTTON_RELEASE) && changedButton != PRIMARY_BUTTON)) {
            return false;
        }
        boolean matching = sampledDownTimeMs == downTimeMs && sampledDevice == deviceId;
        if (!matching && canStart && action == DOWN && (buttons & PRIMARY_BUTTON) != 0
                && (chosenAtMs < 0L || nowMs - chosenAtMs >= SAMPLE_INTERVAL_MS)) {
            chosenAtMs = nowMs;
            sampledDownTimeMs = downTimeMs;
            sampledDevice = deviceId;
            observed = 0;
            matching = true;
        }
        if (!matching || nowMs - sampledDownTimeMs > SAMPLE_LIFETIME_MS) return false;
        int mask = 1 << (phase.ordinal() * EDGE_COUNT + edge);
        if ((observed & mask) != 0) return false;
        observed |= mask;
        return true;
    }

    private static int edgeIndex(int action) {
        switch (action) {
            case DOWN: return 0;
            case UP: return 1;
            case CANCEL: return 2;
            case BUTTON_PRESS: return 3;
            case BUTTON_RELEASE: return 4;
            default: return -1;
        }
    }
}
