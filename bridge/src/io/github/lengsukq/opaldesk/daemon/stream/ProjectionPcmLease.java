package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.audio.AudioCaptureControl;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources.RoutedPcmCapture;
import java.util.Collection;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** A lease is bounded both by the admission policy and the current host grant.
 * Permission checks and UID selection occur on start / window changes, never per sample. */
final class ProjectionPcmLease implements RoutedPcmCapture {
    private final AudioCaptureControl delegate;
    private final BooleanSupplier deviceAudioAllowed;
    private final Supplier<? extends Collection<Integer>> allowedUids;
    private boolean revoked, started, fullDevice;
    private Collection<Integer> requested = List.of();

    ProjectionPcmLease(AudioCaptureControl delegate, BooleanSupplier deviceAudioAllowed,
                       Supplier<? extends Collection<Integer>> allowedUids) {
        this.delegate = Objects.requireNonNull(delegate);
        this.deviceAudioAllowed = Objects.requireNonNull(deviceAudioAllowed);
        this.allowedUids = Objects.requireNonNull(allowedUids);
    }

    private Collection<Integer> permitted() {
        // AudioStreamCapturer normalizes an empty split set to its silent placeholder UID.
        var result = new HashSet<>(allowedUids.get());
        if (!fullDevice) result.retainAll(requested);
        return result;
    }

    @Override public boolean startGranted() { return start(false, null); }

    @Override public synchronized boolean start(boolean split, Collection<Integer> uids) {
        if (revoked) return false;
        try {
            fullDevice = !split;
            requested = split && uids != null ? List.copyOf(uids) : List.of();
            boolean restrict = split || !deviceAudioAllowed.getAsBoolean();
            started = delegate.start(restrict, restrict ? permitted() : null);
            if (!started || (restrict && !delegate.isSplitPolicyActive())) stop();
            return started;
        } catch (RuntimeException failure) {
            stop();
            return false;
        }
    }

    @Override public synchronized boolean isActive() { return !revoked && delegate.isActive(); }
    @Override public synchronized boolean isSplitPolicyActive() { return !revoked && delegate.isSplitPolicyActive(); }

    @Override public synchronized void updateTargetUids(Collection<Integer> uids) {
        if (revoked || !started) return;
        try {
            fullDevice = false;
            requested = uids == null ? List.of() : List.copyOf(uids);
            refreshScope();
        } catch (RuntimeException failure) { stop(); }
    }

    synchronized void refreshScope() {
        if (revoked || !started) return;
        try {
            if (fullDevice && deviceAudioAllowed.getAsBoolean()) {
                // Only a full-device request admitted with that authority may resume it
                // after the user explicitly switches back from split mode.
                if (delegate.isSplitPolicyActive() && !delegate.start(false, null)) stop();
                return;
            }
            var allowed = permitted();
            if (delegate.isSplitPolicyActive()) delegate.updateTargetUids(allowed);
            else if (!delegate.start(true, allowed)) { stop(); return; }
            if (!delegate.isSplitPolicyActive()) stop();
        } catch (RuntimeException failure) { stop(); }
    }

    @Override public synchronized void stop() {
        if (revoked) return;
        started = fullDevice = false;
        requested = List.of();
        delegate.stop();
    }

    synchronized void revoke() {
        if (revoked) return;
        revoked = true;
        started = false;
        requested = List.of();
        delegate.stop();
    }
}
