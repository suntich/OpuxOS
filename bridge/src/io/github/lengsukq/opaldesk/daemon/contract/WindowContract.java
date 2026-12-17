package io.github.lengsukq.opaldesk.daemon.contract;

/** Window model values also exposed through Binder. */
public final class WindowContract {
    private WindowContract() {}

    public static final int REPLAY_CHANGED = -2;
    public static final int REPLAY_EXISTS = -3;
    public static final int REPLAY_BUDGET = -4;
    public static final int REPLAY_INVALID = -5;
    public static final int REPLAY_CONFLICT = -6;

    public static final String STATE_LIVE = "LIVE";
    public static final String STATE_HIBERNATED = "HIBERNATED";
    public static final String STATE_MINIMIZED = "MINIMIZED";
    public static final String PRES_FLOATING = "FLOATING";
    public static final String PRES_STAGE_AREA = "STAGE_AREA";
    public static final String PRES_STAGE_RESTORE = "STAGE_RESTORE";
    public static final String PRES_MULTITASK_AREA = "MULTITASK_AREA";
    public static final String PRES_MULTITASK_RESTORE = "MULTITASK_RESTORE";
    public static final String PRES_MAXIMIZED = "MAXIMIZED";
    public static final String PRES_FULLSCREEN = "FULLSCREEN";
    public static final String PRES_SNAP_LEFT = "SNAP_LEFT";
    public static final String PRES_SNAP_RIGHT = "SNAP_RIGHT";
    public static final String PRES_SNAP_TL = "SNAP_TL";
    public static final String PRES_SNAP_TR = "SNAP_TR";
    public static final String PRES_SNAP_BL = "SNAP_BL";
    public static final String PRES_SNAP_BR = "SNAP_BR";
    public static final int WIN_ACTION_FOCUS = 1;
    public static final int WIN_ACTION_MINIMIZE = 2;
    public static final int WIN_ACTION_TOGGLE_MAXIMIZE = 3;
    public static final int WIN_ACTION_CLOSE = 4;
    public static final int WIN_ACTION_SEND_BACK = 5;
    public static final int WIN_ACTION_WAKE = 6;
    public static final int WIN_ACTION_RELOAD_APP = 10;
    public static final int WIN_ACTION_TOGGLE_FULLSCREEN = 11;
    public static final int WIN_ACTION_TOGGLE_ORIENTATION = 12;
    public static final int WIN_ACTION_STAGE_PARK = 13;
    public static final int WIN_ACTION_CLOSE_VERIFIED = 14;
}
