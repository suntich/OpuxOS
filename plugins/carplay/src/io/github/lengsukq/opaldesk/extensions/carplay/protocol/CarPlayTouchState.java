package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import io.github.lengsukq.opaldesk.extensions.carplay.protocol.CarPlayMediaEndpoint.Contact;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Convert complete HID contact snapshots to native Android touch edges. No Android dependencies. */
final class CarPlayTouchState {
    static final int DOWN=0,UP=1,MOVE=2,CANCEL=3,POINTER_DOWN=5,POINTER_UP=6;
    static final class Edge {
        private final int action;private final List<Contact> points;
        Edge(int action,List<Contact> points){this.action=action;this.points=points;}
        int action(){return action;}List<Contact> points(){return points;}
    }
    private final LinkedHashMap<Integer,Contact> active=new LinkedHashMap<>();
    List<Edge> update(List<Contact> snapshot) {
        if(snapshot==null||snapshot.size()>2)throw new IllegalArgumentException("invalid contact snapshot");
        var next=new LinkedHashMap<Integer,Contact>();
        for(Contact c:snapshot)if(c==null||next.put(c.slot(),c)!=null)throw new IllegalArgumentException("duplicate contact");
        var events=new ArrayList<Edge>();
        // Update retained coordinates before producing edges; removed pointers retain their last position.
        for(var entry:next.entrySet())if(active.containsKey(entry.getKey()))active.put(entry.getKey(),entry.getValue());
        for(int slot:new ArrayList<>(active.keySet()))if(!next.containsKey(slot)){
            var points=List.copyOf(active.values());int index=new ArrayList<>(active.keySet()).indexOf(slot);
            events.add(new Edge(points.size()==1?UP:POINTER_UP|(index<<8),points));active.remove(slot);
        }
        for(var entry:next.entrySet())if(!active.containsKey(entry.getKey())){
            int index=active.size();active.put(entry.getKey(),entry.getValue());
            events.add(new Edge(index==0?DOWN:POINTER_DOWN|(index<<8),List.copyOf(active.values())));
        }
        if(events.isEmpty()&&!active.isEmpty())events.add(new Edge(MOVE,List.copyOf(active.values())));
        return List.copyOf(events);
    }
    Edge cancel(){if(active.isEmpty())return null;var e=new Edge(CANCEL,List.copyOf(active.values()));active.clear();return e;}
}
