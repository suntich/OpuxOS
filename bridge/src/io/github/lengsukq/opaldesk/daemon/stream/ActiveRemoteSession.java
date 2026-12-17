package io.github.lengsukq.opaldesk.daemon.stream;

import android.hardware.display.VirtualDisplay;
import android.view.Display;
import io.github.lengsukq.opaldesk.daemon.input.InputBindingEngine;
import io.github.lengsukq.opaldesk.daemon.sink.RemoteStreamSink;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

final class ActiveRemoteSession {
    final int sessionId;
    final int sinkType;
    final boolean standalone;
    final boolean companion;
    final String appPackage;
    final String appActivity;
    final int appUserId;
    final String clientPlatform;
    final Object lock = new Object();
    final Object mediaTransitionLock = new Object();
    final Object inputStateLock = new Object();
    final SessionMediaQueue mediaQueue = new SessionMediaQueue();
    final InputBindingEngine.HeldState bindingHeldState =
            new InputBindingEngine.HeldState();

    volatile int width = 1920;
    volatile int height = 1080;
    volatile int dpi = 220;
    volatile int initialWidth = 1920;
    volatile int initialHeight = 1080;
    volatile int initialDpi = 220;
    // Receiver request space, not the encoder/VirtualDisplay's supersampled geometry.
    volatile StandaloneCastGeometry standaloneRequest;
    volatile int dexWidth = 1920;
    volatile int dexHeight = 1080;
    volatile int dexDpi = 220;
    volatile int dexRequestedBitrateKbps = 0;
    volatile int displayMode = OpalCastProtocol.DISPLAY_MODE_DEX;
    volatile int mirrorSourceWidth = 1080;
    volatile int mirrorSourceHeight = 1920;
    volatile int mirrorSourceDpi = 420;
    volatile int mirrorRotation = 0;
    volatile String mirrorTargetUniqueId = "";
    volatile float fps = 60f;
    volatile float requestedNativeFps = 60f;
    volatile int bitrateKbps = 12_000;
    volatile int codecPref = RemoteStreamSink.CODEC_PREF_AUTO_HEVC;
    volatile int displayId = -1;
    volatile String vdUniqueId = "";
    volatile boolean vdTrusted = false;
    volatile VirtualDisplay vd;
    volatile RemoteStreamSink sink;
    volatile FileTransferReceiver fileReceiver;
    volatile long mouseDownTimeMs = 0L;
    volatile long touchDownTimeMs = 0L;
    volatile int mouseButtons = 0;
    // One synthesized mouse stream per display. An active drag owns it until release.
    int mouseOwner = 0;
    io.github.lengsukq.opaldesk.daemon.input.RemoteInputHitMap directMouseHit;
    boolean directMouseCancelled;
    final io.github.lengsukq.opaldesk.daemon.input.RemoteTouchSequence directTouch =
            new io.github.lengsukq.opaldesk.daemon.input.RemoteTouchSequence();
    long airMouseOwnerToken = 0L;
    volatile float lastMouseX = 0f;
    volatile float lastMouseY = 0f;
    volatile int mouseTargetDisplayId = -1;
    volatile String mouseTargetUniqueId = "";
    volatile int mouseTargetWidth = 0;
    volatile int mouseTargetHeight = 0;
    volatile int touchTargetDisplayId = -1;
    volatile String touchTargetUniqueId = "";
    volatile int touchTargetWidth = 0;
    volatile int touchTargetHeight = 0;
    final Map<Integer, HeldKeyTarget> heldKeys = new LinkedHashMap<>();
    final Map<Integer, float[]> activeTouchPointers = new LinkedHashMap<>();
    // Accessed under inputStateLock. No new touch sequence until the old target accepts CANCEL.
    boolean touchCancelPending;
    volatile int lastKeyMetaState = 0;
    final AtomicInteger lastImeShowSeq = new AtomicInteger(-1);
    final AtomicLong imeProbeGen = new AtomicLong(0L);
    volatile String lastPushedFullscreenTitle = "";
    volatile boolean audioRequested = false;
    volatile boolean closed = false;
    // Closing the transport and releasing its resources are separate transitions.
    private boolean resourceCleanupClaimed = false;
    private long geometryGeneration = 0;
    private int geometryTransitionDepth = 0;
    private io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot inputGeometry;
    volatile boolean setupComplete = false;
    int encoderRecoveryAttempts = 0;

    ActiveRemoteSession(
            int sessionId, int sinkType, boolean standalone, boolean companion,
            String pkg, String cls, int appUserId, String clientPlatform) {
        this.sessionId = sessionId;
        this.sinkType = sinkType;
        this.standalone = standalone;
        this.companion = companion;
        this.appPackage = pkg != null ? pkg : "";
        this.appActivity = cls != null ? cls : "";
        this.appUserId = Math.max(0, appUserId);
        this.clientPlatform = clientPlatform != null ? clientPlatform : "";
    }

    boolean isMirror() { return !standalone && !companion && displayMode == OpalCastProtocol.DISPLAY_MODE_MIRROR; }
    boolean isDesktopOn(int id) {
        return id > 0 && !closed && !standalone && !companion
                && displayMode == OpalCastProtocol.DISPLAY_MODE_DEX && displayId == id;
    }

    void beginGeometryTransition() {
        synchronized (inputStateLock) {
            synchronized (lock) {
                geometryTransitionDepth++;
                inputGeometry = null;
            }
        }
    }

    void endGeometryTransition() {
        synchronized (lock) {
            if (geometryTransitionDepth > 0) geometryTransitionDepth--;
        }
    }

    io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot readInputGeometry() {
        synchronized (lock) {
            if (closed || companion || geometryTransitionDepth != 0 || (sink != null && !sink.isActive())) return null;
            int id = inputTargetDisplayId();
            if (id < 0) return null;
            String uid = inputTargetUniqueId();
            int tw = inputTargetWidth(), th = inputTargetHeight();
            int rot = isMirror() ? mirrorRotation : 0;
            if (inputGeometry == null || !inputGeometry.matches(id, uid, width, height, tw, th, dpi, rot, fps)) {
                inputGeometry = new io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot(
                        ++geometryGeneration, id, uid, width, height, tw, th, dpi, rot, fps);
            }
            return inputGeometry;
        }
    }

    boolean isInputGeometryCurrent(io.github.lengsukq.opaldesk.input.DisplayGeometrySnapshot snapshot) {
        return snapshot != null && snapshot == readInputGeometry();
    }
    boolean claimResourceCleanup() {
        synchronized (lock) {
            closed = true;
            if (resourceCleanupClaimed) return false;
            resourceCleanupClaimed = true;
            return true;
        }
    }

    HeldKeyTarget getHeldKeyTarget(int keyCode) {
        synchronized (inputStateLock) {
            return heldKeys.get(keyCode);
        }
    }

    void rememberHeldKeyTarget(HeldKeyTarget target) {
        synchronized (inputStateLock) {
            if (!closed) heldKeys.putIfAbsent(target.keyCode, target);
        }
    }

    void forgetHeldKeyTarget(int keyCode) {
        synchronized (inputStateLock) {
            heldKeys.remove(keyCode);
        }
    }
    int inputTargetDisplayId() { return isMirror() ? Display.DEFAULT_DISPLAY : displayId; }
    String inputTargetUniqueId() { return isMirror() ? mirrorTargetUniqueId : vdUniqueId; }
    int inputTargetWidth() { return isMirror() ? Math.max(2, mirrorSourceWidth) : Math.max(2, width); }
    int inputTargetHeight() { return isMirror() ? Math.max(2, mirrorSourceHeight) : Math.max(2, height); }
}
