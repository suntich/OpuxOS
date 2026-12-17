package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Plugin-local adapter for an ALREADY RESERVED exclusive desktop. Not an admission API.
 * The host grants the desktop lease after peer authentication and owns the audio UID scope.
 */
public final class CarPlayHostMedia implements CarPlayMediaEndpoint, ProjectionResources.VideoListener {
    private final ProjectionResources desktop;
    private final BooleanSupplier authorized;
    private final List<Integer> audioUids;
    private final boolean useHostGrant;
    private final Executor lifecycle;
    private final AtomicBoolean revoked=new AtomicBoolean(),cleanupStarted=new AtomicBoolean();
    private final CarPlayTouchState touchState=new CarPlayTouchState();
    private volatile Sink sink;
    private volatile Profile profile;
    private volatile boolean prepared,active;
    private volatile byte[] csd;
    private ProjectionResources.PcmCapture audio;
    private long downTime;
    public CarPlayHostMedia(ProjectionResources desktop,BooleanSupplier authorized,
            Collection<Integer> audioUids,Executor lifecycle){
        this(desktop,authorized,audioUids,lifecycle,false);
    }
    CarPlayHostMedia(ProjectionResources desktop,BooleanSupplier authorized,Collection<Integer> audioUids,
                     Executor lifecycle,boolean useHostGrant){
        this.useHostGrant=useHostGrant;
        this.desktop=Objects.requireNonNull(desktop);
        this.authorized=Objects.requireNonNull(authorized);this.lifecycle=Objects.requireNonNull(lifecycle);
        this.audioUids=List.copyOf(audioUids);
        if(this.audioUids.size()>64||this.audioUids.stream().anyMatch(uid->uid<10000))throw new IllegalArgumentException("invalid audio UID scope");
    }
    private boolean permitted(){if(revoked.get())return false;try{return authorized.getAsBoolean();}catch(RuntimeException e){return false;}}
    @Override public synchronized boolean prepare(Profile p,Sink target){
        if(!permitted()||profile!=null)return false;
        profile=Objects.requireNonNull(p);sink=Objects.requireNonNull(target);
        try{
            // Reuse the host encoder and ownership, not the Moonlight network protocol.
            var config=new ProjectionResources.VideoProfile(p.width(),p.height(),p.fps(),p.bitrateKbps(),ProjectionResources.VideoProfile.H264);
            prepared=desktop.prepare(config,this)&&desktop.isReady()&&permitted();
            if(!prepared)fail();return prepared;
        }catch(RuntimeException|LinkageError e){fail();return false;}
    }
    @Override public synchronized boolean activate(){
        if(!prepared||!permitted()||!desktop.isReady())return false;
        active=true;desktop.requestIdr();return true;
    }
    @Override public boolean requestIdr(){if(!active||!permitted())return false;desktop.requestIdr();return true;}
    @Override public void onVideoConfig(ProjectionResources.VideoFormat config,long timestampUs){
        var p=profile;
        if(p==null||revoked.get())return;
        if(config==null||config.codec!=ProjectionResources.VideoProfile.H264||config.width!=p.width()||config.height!=p.height()
                ||(config.csdAnnexB!=null && config.csdAnnexB.length>65536)){fail();return;}
        csd=config.csdAnnexB==null?null:config.csdAnnexB.clone();
    }
    @Override public void onVideoFrame(byte[] data,int length,boolean keyFrame,boolean configInline,long timestampUs,Consumer<byte[]> release){
        try{forward(data,length,keyFrame,configInline,timestampUs);}finally{if(release!=null&&data!=null)release.accept(data);}
    }
    private void forward(byte[] data,int length,boolean key,boolean configInline,long timestampUs){
        if(!active||revoked.get())return;
        if(!permitted()){fail();return;}
        if(data==null||length<=0||length>data.length||length>4*1024*1024||timestampUs<0)return;
        var config=csd;var target=sink;
        if(target==null)return;
        try{target.video(data,length,key,timestampUs,key&&!configInline&&config!=null?config.clone():null);}catch(RuntimeException|LinkageError e){fail();}
    }
    @Override public void onEncoderError(String reason){fail();}
    @Override public synchronized boolean startPcm(){
        if(!active||!permitted()||(!useHostGrant && audioUids.isEmpty())||audio!=null)return false;
        var capture=desktop.createPcmCapture(new ProjectionResources.PcmListener(){
            public void onPcm(byte[] pcm,int length){
                if(!active||revoked.get())return;
                if(!permitted()){fail();return;}
                try{sink.pcm(pcm,length);}catch(RuntimeException|LinkageError e){fail();}
            }
            public void onAudioStateChanged(boolean state){if(!state&&!useHostGrant&&active&&!revoked.get())fail();}
        });
        audio=capture;
        // Raw PCM mode refuses the all-device fallback when split policy creation fails.
        boolean started = useHostGrant ? capture instanceof ProjectionResources.RoutedPcmCapture &&
                ((ProjectionResources.RoutedPcmCapture)capture).startGranted() : capture.start(true,audioUids);
        if(!started||!capture.isSplitPolicyActive()||!permitted()){capture.stop();audio=null;return false;}
        return true;
    }
    @Override public synchronized boolean touch(List<Contact> contacts){
        if(!active||!permitted()||!desktop.isReady()){cancelTouch();return false;}
        try{for(var edge:touchState.update(contacts))if(!permitted()||!emit(edge)){fail();return false;}return true;}
        catch(RuntimeException e){fail();return false;}
    }
    private boolean emit(CarPlayTouchState.Edge edge){
        if(edge==null)return true;
        var points=edge.points();int n=points.size();var props=new MotionEvent.PointerProperties[n];var coords=new MotionEvent.PointerCoords[n];
        long now=SystemClock.uptimeMillis();if(edge.action()==MotionEvent.ACTION_DOWN)downTime=now;
        for(int i=0;i<n;i++){var c=points.get(i);props[i]=new MotionEvent.PointerProperties();props[i].id=c.slot();props[i].toolType=MotionEvent.TOOL_TYPE_FINGER;
            coords[i]=new MotionEvent.PointerCoords();coords[i].x=c.x()*(desktop.width()-1);coords[i].y=c.y()*(desktop.height()-1);coords[i].pressure=1;coords[i].size=1;}
        var event=MotionEvent.obtain(downTime,now,edge.action(),n,props,coords,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        try{return desktop.injectMotion(event);}finally{event.recycle();}
    }
    @Override public synchronized void cancelTouch(){try{emit(touchState.cancel());}finally{downTime=0;}}
    private void fail(){
        if(!revoked.compareAndSet(false,true))return;
        // Encoder/capture threads cannot join themselves. The host's lifecycle worker owns cleanup.
        lifecycle.execute(()->{var target=sink;if(target!=null)target.ended();else close();});
    }
    @Override public synchronized void close(){
        revoked.set(true);active=false;if(!cleanupStarted.compareAndSet(false,true))return;
        try{cancelTouch();}finally{
            try{if(audio!=null)audio.stop();}finally{
                try{if(sink!=null)sink.ended();}finally{desktop.close();csd=null;sink=null;}
            }
        }
    }
}
