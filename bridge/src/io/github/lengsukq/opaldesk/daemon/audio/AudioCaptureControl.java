package io.github.lengsukq.opaldesk.daemon.audio;

import java.util.Collection;

/**
 * Host capture lifecycle only. The projection boundary exposes a revocable,
 * UID-checked lease instead of passing this controller to a plugin.
 * Audio frames stay on the existing listener path.
 */
public interface AudioCaptureControl {
    boolean start(boolean splitByUid, Collection<Integer> initialUids);
    boolean isActive();
    boolean isSplitPolicyActive();
    boolean setSplitMode(boolean splitByUid, Collection<Integer> currentUids);
    void updateTargetUids(Collection<Integer> uids);
    void stop();
}
