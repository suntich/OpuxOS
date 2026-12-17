package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayMediaEndpoint.Contact;
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayMediaEndpoint.Profile;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class CarPlayTouchStateTest {
    private Contact c(int id,float x){return new Contact(id,x,0.5f);}
    @Test public void nativeEdgesPreserveStableSlots(){
        var state=new CarPlayTouchState();var a=c(0,.1f);var b=c(1,.9f);
        assertEquals(0,state.update(List.of(a)).get(0).action());
        var second=state.update(List.of(b,a)).get(0);assertEquals(5|(1<<8),second.action());assertEquals(List.of(a,b),second.points());
        var moved=c(0,.2f);assertEquals(2,state.update(List.of(b,moved)).get(0).action());
        var up=state.update(List.of(b)).get(0);assertEquals(6,up.action());assertEquals(List.of(moved,b),up.points());
        assertEquals(1,state.update(List.of()).get(0).action());assertNull(state.cancel());
    }
    @Test public void simultaneousContactsAndCancellation(){
        var state=new CarPlayTouchState();var a=c(0,.1f);var b=c(1,.9f);
        var edges=state.update(List.of(a,b));assertEquals(2,edges.size());assertEquals(0,edges.get(0).action());assertEquals(261,edges.get(1).action());
        var cancel=state.cancel();assertEquals(3,cancel.action());assertEquals(List.of(a,b),cancel.points());assertNull(state.cancel());
        assertEquals(0,state.update(List.of(b)).get(0).action());
    }
    @Test public void invalidSnapshotDoesNotMutateActiveContacts(){
        var state=new CarPlayTouchState();var a=c(0,.1f);state.update(List.of(a));
        assertThrows(IllegalArgumentException.class,()->state.update(List.of(a,a)));
        assertEquals(List.of(a),state.cancel().points());
        assertThrows(IllegalArgumentException.class,()->c(0,Float.NaN));assertThrows(IllegalArgumentException.class,()->c(2,.1f));
    }
    @Test public void negotiatedProfileHasHostBounds(){
        assertEquals(1280,new Profile(1280,720,30,6000).width());
        assertThrows(IllegalArgumentException.class,()->new Profile(1921,1080,30,6000));
        assertThrows(IllegalArgumentException.class,()->new Profile(3840,2160,30,6000));
        assertThrows(IllegalArgumentException.class,()->new Profile(1280,720,60,6000));
    }
}
