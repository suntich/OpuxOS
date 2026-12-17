package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionSessionsTest {
    static final class Session implements ProjectionSession {
        boolean closed,drained,failClose;int updates;
        public boolean isPlaying(){return !closed;}
        public ProjectionResources.Geometry projectionGeometry(){return closed?null:new ProjectionResources.Geometry(9,1280,720,160,30);}
        public boolean awaitDrained(long millis){return drained;}
        public void syncAudioUids(){updates++;}
        public void close(){if (failClose) throw new IllegalStateException("close"); closed=true;}
    }
    @Test public void constructionFailureReleasesReservationButStartFailureDrainsSession() throws Exception {
        var registry=new ProjectionSessions();
        var releases=new java.util.concurrent.atomic.AtomicInteger();
        AutoCloseable resource=()->releases.incrementAndGet();
        assertThrows(java.io.IOException.class,()->registry.launch("first",()->resource,r->{throw new java.io.IOException("factory");},s->"ok"));
        assertEquals(1,releases.get());assertFalse(registry.active());
        var session=new Session();
        assertThrows(java.io.IOException.class,()->registry.launch("second",()->resource,r->session,s->{throw new java.io.IOException("open");}));
        assertTrue(session.closed);assertTrue(registry.active());assertEquals(1,releases.get());
        assertNull(registry.launch("third",()->{throw new AssertionError("busy must not reserve");},r->new Session(),s->"ok"));
        assertFalse(registry.disconnect(1));session.drained=true;assertTrue(registry.disconnect(1));
        var next=new Session();
        assertEquals("ready",registry.launch("third",()->resource,r->next,s->"ready"));
        assertSame(next,registry.get("third",Session.class));
    }
    @Test public void aSessionThatEndsInsideOpenCannotAdvertiseSuccess() {
        var registry = new ProjectionSessions();
        var session = new Session();
        assertThrows(IllegalStateException.class, () -> registry.launch("one", () -> (AutoCloseable) () -> {},
                resource -> session, current -> {
                    assertTrue(registry.ended("one", current));
                    return "stale";
                }));
        assertTrue(session.closed);
        assertFalse(registry.active());
    }
    @Test public void sessionsAreProtocolNeutralAndStaleCallbacksCannotDetachReplacement(){
        var registry=new ProjectionSessions();var one=new Session();var two=new Session();
        assertTrue(registry.attach("moonlight",one));assertFalse(registry.attach("carplay",two));
        assertNull(registry.get("carplay",Session.class));assertEquals(9,registry.displayId());registry.syncAudioUids();assertEquals(1,one.updates);
        assertFalse(registry.disconnect(1));assertTrue(registry.active());assertFalse(registry.attach("carplay",two));
        one.drained=true;assertTrue(registry.disconnect(1));assertTrue(registry.attach("carplay",two));
        assertFalse(registry.ended("moonlight",one));assertFalse(registry.ended("carplay",one));assertSame(two,registry.get("carplay",Session.class));
        assertTrue(registry.ended("carplay",two));assertFalse(registry.active());
    }

    @Test public void closeFailureRetainsOwnerUntilSuccessfulRetry() {
        var registry = new ProjectionSessions();
        var session = new Session();
        assertTrue(registry.attach("car", session));
        session.failClose = true;
        assertFalse(registry.disconnect(1));
        assertFalse(registry.attach("next", new Session()));
        session.failClose = false;
        session.drained = true;
        assertTrue(registry.disconnect(1));
        assertFalse(registry.active());
    }
}
