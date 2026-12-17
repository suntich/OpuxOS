package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.input.MouseCrossing;
import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseEventSynthesizer.BoundMouse;
import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseEventSynthesizer.CandidateDevice;

/**
 * Held only while the selected mouse is away from the manual destination.
 * All access is serialized by the physical router's lock. A transfer changes exactly one
 * existing descriptor association, never a port, keyboard, input mode or top-focused display.
 */
final class MouseCrossingLease {
    private final ExternalMouseRouter router;
    private BoundMouse fallback;
    private int deviceId;
    private int external;

    MouseCrossingLease(ExternalMouseRouter router) { this.router = router; }

    boolean owns(int id, String descriptor) {
        return fallback != null && deviceId == id && fallback.descriptor.equals(descriptor);
    }

    boolean canRetain(CandidateDevice candidate, int manualTarget) {
        if (fallback == null || !fallback.descriptor.equals(candidate.descriptor)) return false;
        if (fallback.targetDisplayId == manualTarget && router.crossingAllowed(external)
                && eligible(candidate) && router.boundByKey.containsKey(candidate.descriptor)) return true;
        forget();
        return false;
    }

    void forgetIfMissing(String key) {
        if (fallback != null && fallback.descriptor.equals(key)) forget();
    }

    void forget() {
        fallback = null;
        external = deviceId = -1;
    }

    private static boolean eligible(CandidateDevice candidate) {
        return candidate != null && candidate.isMouse && !candidate.isWindowKbd
                && !candidate.absoluteTouch && !candidate.absolutePen
                && MouseCrossing.dedicated(candidate.name, candidate.sources, candidate.keyboardType,
                        false, candidate.isExternal);
    }

    int request(int display, int id, String key, int source, boolean castActive) {
        if (fallback != null && !owns(id, key)) return -1;
        if (source == MouseCrossing.CLEAR) {
            restore();
            return -1;
        }
        try {
            if (!castActive && router.crossingAllowed(display)
                    && router.synthesizer.onlyWiredMonitor(display)) {
                int result = route(display, id, key, source);
                if (result >= 0) return result;
            }
        } catch (RuntimeException ignored) {
            // The input device/display can disappear between discovery and binding.
        }
        restore();
        return -1;
    }

    private int route(int display, int id, String key, int source) {
        ExternalMouseEventSynthesizer binder = router.synthesizer;
        BoundMouse current = router.boundByKey.get(key);
        if (current == null || !current.isMouse || current.bindKind != 1 || !key.equals(current.descriptor)
                || router.protectedDescriptor.test(key) || !binder.supportsDescriptorAssociation()
                || (current.targetDisplayId != 0 && current.targetDisplayId != display)
                || (fallback != null && external != display)
                || !eligible(binder.scanCandidateDevices().candidatesByKey.get(key))) return -1;
        if (current.displayUniqueId == null || !current.displayUniqueId.equals(binder.getDisplayUniqueId(current.targetDisplayId))
                || !binder.confirmsMouse(id, key, current.targetDisplayId)) return -1;
        if (source == MouseCrossing.VERIFY) {
            if (fallback != null && current.targetDisplayId == fallback.targetDisplayId) forget();
            return current.targetDisplayId;
        }
        if (source != current.targetDisplayId) return -1;

        int target = source == 0 ? display : 0;
        String uid = binder.getDisplayUniqueId(target);
        // AOSP adds/replaces by descriptor. Do not remove first: failure must keep the original route.
        if (uid == null || uid.isEmpty() || uid.equals(current.displayUniqueId)
                || binder.bindSingle(key, null, uid, -1) != 1) return -1;
        router.boundByKey.put(key, new BoundMouse(key, current.location, 1, target, uid, true));
        if (fallback == null) {
            fallback = current;
            external = display;
            deviceId = id;
        }
        return target;
    }

    void restore() {
        if (fallback == null) return;
        BoundMouse original = fallback;
        forget();
        String key = original.descriptor;
        BoundMouse current = router.boundByKey.get(key);
        if (current == null || current.bindKind != 1) return;
        if (router.protectedDescriptor.test(key) || router.globalRoutingActive.getAsBoolean()) return;
        if (original.displayUniqueId.equals(router.synthesizer.getDisplayUniqueId(original.targetDisplayId))
                && router.synthesizer.bindSingle(key, null, original.displayUniqueId, -1) == 1) {
            router.boundByKey.put(key, original);
        } else {
            router.synthesizer.unbindSingle(current);
            router.boundByKey.remove(key);
        }
    }
}
