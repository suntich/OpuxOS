package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.DisplaySink;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/**
 * Thread-safe multi-session registry for {@link RemoteStreamServer}: tracks 1 desktop session,
 * up to {@link RemoteStreamServer#MAX_STANDALONE_SESSIONS} standalone app pop-outs, and up to
 * {@link RemoteStreamServer#MAX_COMPANION_SESSIONS} companion sessions.
 */
final class RemoteSessionRegistry {
    enum Admission {
        ACCEPTED(""),
        PROJECTION_BUSY("Another projection is in use"),
        CONNECTING("Session is already connecting"),
        SUPERSEDED("A newer session already owns this slot"),
        USB_BUSY("USB receiver unavailable"),
        COMPANION_FULL("Maximum " + RemoteStreamServer.MAX_COMPANION_SESSIONS + " companion sessions active"),
        STANDALONE_FULL("Maximum " + RemoteStreamServer.MAX_STANDALONE_SESSIONS + " standalone app sessions active");

        final String message;

        Admission(String message) {
            this.message = message;
        }
    }

    static final class RegistrationOutcome {
        final Admission admission;
        final ClientSession replacedSession;

        RegistrationOutcome(Admission admission, ClientSession replacedSession) {
            this.admission = admission;
            this.replacedSession = replacedSession;
        }
    }

    private final AtomicInteger nextSessionId = new AtomicInteger(0);
    private final Object sessionLock = new Object();
    private volatile ClientSession desktopSession;
    private final LinkedHashMap<Integer, ClientSession> standaloneSessions = new LinkedHashMap<>();
    private final LinkedHashMap<Integer, ClientSession> companionSessions = new LinkedHashMap<>();
    private final ConcurrentHashMap<Integer, ClientSession> allSessions = new ConcurrentHashMap<>();
    // All transitions use the same lock as OpalCast registration. Retain ownership until
    // disconnect cleanup and any asynchronous display construction have both returned.
    private final java.util.Set<Integer> cleanupPending = new java.util.HashSet<>();
    private final java.util.Set<Integer> setupPending = new java.util.HashSet<>();
    private final LinkedHashMap<Integer, String> standaloneCleanup = new LinkedHashMap<>();
    // Reserve a logical slot during AUTH_RESULT without publishing a half-open session.
    private final LinkedHashMap<ClientSession, RegistrationOutcome> reservations = new LinkedHashMap<>();
    private long projectionGeneration;
    private long projectionLease;

    long acquireProjectionLease() {
        synchronized (sessionLock) {
            // allSessions also contains read-only PING/LIST_APPS subscribers. Only
            // real sessions (including replaced ones still cleaning up) own resources.
            if (projectionLease != 0 || desktopSession != null
                    || !standaloneSessions.isEmpty() || !companionSessions.isEmpty()
                    || !cleanupPending.isEmpty() || !setupPending.isEmpty()
                    || projectionGeneration == Long.MAX_VALUE) return 0;
            for (ClientSession pending : reservations.keySet()) {
                if (!isCatalog(pending)) return 0;
            }
            return projectionLease = ++projectionGeneration;
        }
    }

    boolean releaseProjectionLease(long lease) {
        synchronized (sessionLock) {
            if (lease == 0 || projectionLease != lease) return false;
            projectionLease = 0;
            return true;
        }
    }

    boolean beginOpalCastSetup(int sessionId) {
        synchronized (sessionLock) {
            ClientSession s = allSessions.get(sessionId);
            return projectionLease == 0 && s != null && !s.isClosed()
                    && !OpalCastProtocol.SESSION_ROLE_APP_CATALOG.equalsIgnoreCase(s.sessionRole)
                    && setupPending.add(sessionId);
        }
    }

    void finishOpalCastSetup(int sessionId) {
        synchronized (sessionLock) { setupPending.remove(sessionId); }
    }

    void finishTransportCleanup(int sessionId) {
        synchronized (sessionLock) {
            cleanupPending.remove(sessionId);
            if (standaloneCleanup.remove(sessionId) != null) sessionLock.notifyAll();
        }
    }

    /** A replacement cannot move/relaunch an app while its previous display is being torn down. */
    boolean awaitStandalonePredecessor(ClientSession current, long timeoutMs) {
        if (!OpalCastProtocol.SESSION_ROLE_STANDALONE_APP.equalsIgnoreCase(current.sessionRole)) return true;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        synchronized (sessionLock) {
            while (!current.isClosed() && standaloneSessions.get(current.sessionId) == current) {
                if (!hasOlderStandaloneLocked(current)) return true;
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) return false;
                try {
                    TimeUnit.NANOSECONDS.timedWait(sessionLock, remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
            return false;
        }
    }

    private boolean hasOlderStandaloneLocked(ClientSession current) {
        for (var entry : standaloneCleanup.entrySet()) {
            if (entry.getKey() < current.sessionId && current.appKey.equals(entry.getValue())) return true;
        }
        return false;
    }

    int nextSessionId() {
        return nextSessionId.incrementAndGet();
    }

    ClientSession getSession(int sessionId) {
        return allSessions.get(sessionId);
    }

    ClientSession getDesktopSession() {
        return desktopSession;
    }

    boolean isActiveSessionPermanent() {
        ClientSession d = desktopSession;
        if (d != null && !d.isClosed()) {
            return d.permanentTrust;
        }
        synchronized (sessionLock) {
            for (ClientSession s : standaloneSessions.values()) {
                if (s != null && !s.isClosed()) return s.permanentTrust;
            }
        }
        return false;
    }

    boolean hasDesktopSession() {
        ClientSession s = desktopSession;
        return s != null && !s.isClosed();
    }

    boolean hasDesktopTransport(java.io.Closeable transport) {
        ClientSession s = desktopSession;
        return s != null && !s.isClosed() && s.usesTransport(transport);
    }

    boolean hasActiveSession() {
        if (hasDesktopSession()) return true;
        synchronized (sessionLock) {
            for (ClientSession s : standaloneSessions.values()) {
                if (s != null && !s.isClosed()) return true;
            }
        }
        return false;
    }

    boolean hasCompanionSession() {
        synchronized (sessionLock) {
            for (ClientSession s : companionSessions.values()) {
                if (s != null && !s.isClosed()) return true;
            }
        }
        return false;
    }

    int getCompanionSessionCount() {
        synchronized (sessionLock) {
            int count = 0;
            for (ClientSession s : companionSessions.values()) {
                if (s != null && !s.isClosed()) count++;
            }
            return count;
        }
    }

    int getStandaloneSessionCount() {
        synchronized (sessionLock) {
            int count = 0;
            for (ClientSession s : standaloneSessions.values()) {
                if (s != null && !s.isClosed()) count++;
            }
            return count;
        }
    }

    List<Integer> getDesktopAndCompanionSessionIds() {
        List<Integer> ids = new ArrayList<>(3);
        ClientSession d = desktopSession;
        if (d != null && !d.isClosed()) {
            ids.add(d.sessionId);
        }
        synchronized (sessionLock) {
            for (ClientSession s : companionSessions.values()) {
                if (s != null && !s.isClosed()) {
                    ids.add(s.sessionId);
                }
            }
        }
        return ids;
    }

    List<Integer> getCompanionEventSubscriberSessionIds() {
        List<Integer> ids = new ArrayList<>(3);
        ClientSession d = desktopSession;
        if (d != null && !d.isClosed() && d.isCompanionEventsSubscribed()) {
            ids.add(d.sessionId);
        }
        synchronized (sessionLock) {
            for (ClientSession s : companionSessions.values()) {
                if (s != null && !s.isClosed() && s.isCompanionEventsSubscribed()) {
                    ids.add(s.sessionId);
                }
            }
        }
        return ids;
    }

    boolean markSessionCompanionEventsSubscribed(int sessionId) {
        ClientSession s = allSessions.get(sessionId);
        if (s == null || s.isClosed()) return false;
        boolean wasSubscribed = s.isCompanionEventsSubscribed();
        s.setCompanionEventsSubscribed(true);
        return !wasSubscribed;
    }

    int getActiveSinkType() {
        ClientSession d = desktopSession;
        if (d != null && !d.isClosed()) {
            return d.sinkType;
        }
        synchronized (sessionLock) {
            for (ClientSession s : standaloneSessions.values()) {
                if (s != null && !s.isClosed()) return s.sinkType;
            }
        }
        return DisplaySink.SINK_NONE;
    }

    String getActivePeerName() {
        ClientSession d = desktopSession;
        if (d != null && !d.isClosed() && d.clientName != null) {
            return d.clientName;
        }
        synchronized (sessionLock) {
            for (ClientSession s : standaloneSessions.values()) {
                if (s != null && !s.isClosed() && s.clientName != null) return s.clientName;
            }
        }
        return "";
    }

    Admission preflight(ClientSession current) {
        synchronized (sessionLock) {
            return evaluateLocked(current).admission;
        }
    }

    private static boolean isCatalog(ClientSession session) {
        return OpalCastProtocol.SESSION_ROLE_APP_CATALOG.equalsIgnoreCase(session.sessionRole);
    }

    private boolean sameSlot(LinkedHashMap<Integer, ClientSession> group, ClientSession a, ClientSession b) {
        if (group == null) return true;
        if (group == standaloneSessions) return a.appKey.equals(b.appKey);
        return a.clientId != null && !a.clientId.isEmpty() && a.clientId.equals(b.clientId);
    }

    private static boolean isReverseUsb(ClientSession session) {
        return session.sinkType == DisplaySink.SINK_REMOTE_USB && !session.isAdbLocalSocket;
    }

    private static RegistrationOutcome replacing(ClientSession current, ClientSession previous) {
        // IDs precede UDP setup and AUTH_RESULT, so slow handshakes may arrive out of order.
        if (previous != null && current.sessionId <= previous.sessionId) {
            return new RegistrationOutcome(Admission.SUPERSEDED, null);
        }
        return new RegistrationOutcome(Admission.ACCEPTED, previous);
    }

    private RegistrationOutcome evaluateLocked(ClientSession current) {
        if (isCatalog(current)) return new RegistrationOutcome(Admission.ACCEPTED, null);
        if (projectionLease != 0) return new RegistrationOutcome(Admission.PROJECTION_BUSY, null);
        LinkedHashMap<Integer, ClientSession> group = groupFor(current);
        boolean usbReverse = group == null && isReverseUsb(current);
        if (usbReverse && hasActiveSession()) return new RegistrationOutcome(Admission.USB_BUSY, null);
        int occupied = group == null ? 0 : group.size();
        for (var entry : reservations.entrySet()) {
            ClientSession pending = entry.getKey();
            if (isCatalog(pending)) continue;
            var pendingGroup = groupFor(pending);
            // Reserve reverse USB startup in either arrival order, not just when USB is last.
            if ((usbReverse && pendingGroup != companionSessions)
                    || (pendingGroup == null && isReverseUsb(pending) && group != companionSessions)) {
                return new RegistrationOutcome(Admission.USB_BUSY, null);
            }
            if (pendingGroup != group) continue;
            if (sameSlot(group, current, pending)) return new RegistrationOutcome(Admission.CONNECTING, null);
            // A reconnect consumes its predecessor's slot even if that transport exits mid-write.
            ClientSession previous = entry.getValue().replacedSession;
            if (previous == null || !group.containsKey(previous.sessionId)) occupied++;
        }
        if (group == null) return replacing(current, desktopSession);
        for (ClientSession existing : group.values()) {
            if (sameSlot(group, current, existing)) return replacing(current, existing);
        }
        if (group == companionSessions) {
            return new RegistrationOutcome(occupied >= RemoteStreamServer.MAX_COMPANION_SESSIONS
                    ? Admission.COMPANION_FULL : Admission.ACCEPTED, null);
        }
        return new RegistrationOutcome(occupied >= RemoteStreamServer.MAX_STANDALONE_SESSIONS
                ? Admission.STANDALONE_FULL : Admission.ACCEPTED, null);
    }

    RegistrationOutcome reserveSession(ClientSession current) {
        synchronized (sessionLock) {
            RegistrationOutcome result = evaluateLocked(current);
            if (result.admission == Admission.ACCEPTED) reservations.put(current, result);
            return result;
        }
    }

    boolean commitSession(ClientSession current) {
        synchronized (sessionLock) {
            RegistrationOutcome result = reservations.remove(current);
            if (result == null || current.isClosed()) return false;
            if (!isCatalog(current)) {
                LinkedHashMap<Integer, ClientSession> group = groupFor(current);
                if (group == null) {
                    desktopSession = current;
                } else {
                    ClientSession previous = result.replacedSession;
                    if (previous != null) group.remove(previous.sessionId, previous);
                    group.put(current.sessionId, current);
                    if (group == standaloneSessions) {
                        standaloneCleanup.put(current.sessionId, current.appKey);
                        sessionLock.notifyAll();
                    }
                }
                cleanupPending.add(current.sessionId);
            }
            allSessions.put(current.sessionId, current);
            return true;
        }
    }

    void cancelReservation(ClientSession current) {
        synchronized (sessionLock) { reservations.remove(current); }
    }

    RegistrationOutcome registerSession(ClientSession current) {
        RegistrationOutcome result = reserveSession(current);
        if (result.admission == Admission.ACCEPTED) commitSession(current);
        return result;
    }

    private LinkedHashMap<Integer, ClientSession> groupFor(ClientSession current) {
        if (OpalCastProtocol.SESSION_ROLE_COMPANION.equalsIgnoreCase(current.sessionRole)) return companionSessions;
        if (OpalCastProtocol.SESSION_ROLE_STANDALONE_APP.equalsIgnoreCase(current.sessionRole)) return standaloneSessions;
        return null;
    }

    void unregisterSession(ClientSession current) {
        synchronized (sessionLock) {
            allSessions.remove(current.sessionId, current);
            LinkedHashMap<Integer, ClientSession> group = groupFor(current);
            if (group != null) group.remove(current.sessionId, current);
            if (desktopSession == current) desktopSession = null;
        }
    }

    void disconnectSession(int sessionId, String reason) {
        ClientSession target = allSessions.get(sessionId);
        if (target != null) {
            target.close(reason);
        }
    }

    private List<ClientSession> transports() {
        synchronized (sessionLock) {
            List<ClientSession> result = new ArrayList<>(allSessions.values());
            result.addAll(reservations.keySet());
            return result;
        }
    }

    void disconnectAll(String reason) {
        List<ClientSession> toClose = transports();
        for (ClientSession s : toClose) {
            if (s != null) s.close(reason);
        }
    }

    void disconnectMatching(Predicate<ClientSession> pred, String reason) {
        List<ClientSession> toClose = new ArrayList<>();
        for (ClientSession s : transports()) {
            if (s != null && pred.test(s)) {
                toClose.add(s);
            }
        }
        for (ClientSession s : toClose) {
            s.close(reason);
        }
    }
}
