package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.platform.AndroidServices;
import io.github.lengsukq.opaldesk.daemon.security.SelfSignedCertGenerator;
import io.github.lengsukq.opaldesk.daemon.stream.gamestream.GameStreamNativeLibrary;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import io.github.lengsukq.opaldesk.daemon.util.DaemonStorage;
import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import io.github.lengsukq.opaldesk.daemon.plugin.PluginCodeRuntime;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightControlPlane;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightSession;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightDiscovery;
import java.util.LinkedHashSet;
import java.util.function.Supplier;

/** Explicitly enabled, private-LAN-only GameStream host. No listener when disabled. */
final class GameStreamHost implements MoonlightControlPlane.DesktopBackend, AutoCloseable {
    private final AndroidServices services;
    private final DaemonConfig config;
    private final Supplier<ProjectionResources> reserve;
    private final Runnable changed;
    private final ProjectionSessions sessions;
    private MoonlightSession current(){return sessions.get("moonlight",MoonlightSession.class);}
    private final LinkedHashSet<String> usedKeys=new LinkedHashSet<>();
    private MoonlightControlPlane server;
    private MoonlightDiscovery discovery;
    private java.util.concurrent.ScheduledExecutorService networkWatch;
    private Inet4Address bind;
    private volatile ProjectionEncoderCapabilities capabilities;
    private boolean permanentlyClosed;
    private boolean disabling;
    private volatile boolean enabled;

    GameStreamHost(AndroidServices services, DaemonConfig config,
            Supplier<ProjectionResources> reserve,Runnable changed,ProjectionSessions sessions){
        this.services=services;this.config=config;this.reserve=reserve;this.changed=changed;this.sessions=sessions;
    }

    synchronized boolean enable(Inet4Address address,int prefix) throws Exception {
        if(permanentlyClosed||disabling||!address.isSiteLocalAddress())return false;
        if(enabled)return address.equals(bind);
        if(sessions.active()||!GameStreamNativeLibrary.load())return false;
        capabilities=ProjectionEncoderCapabilities.detect();
        if(!capabilities.available())return false;
        MoonlightControlPlane candidate=null;
        try{
            candidate=PluginCodeRuntime.moonlight().controlPlane(address,prefix,
                    new File(DaemonStorage.CONFIG,"gamestream_identity.p12"),
                    new File(DaemonStorage.CONFIG,"gamestream_pins"),this);
            bind=address;server=candidate;enabled=true;
            candidate.start();
            discovery=PluginCodeRuntime.moonlight().discovery(services.context,address);
            discovery.start();
            networkWatch=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{
                Thread t=new Thread(r,"OpalGameStreamLanWatch");t.setDaemon(true);return t;
            });
            final java.util.concurrent.ScheduledExecutorService watch = networkWatch;
            networkWatch.scheduleWithFixedDelay(()->{
                synchronized(this){if(!enabled || networkWatch != watch)return;}
                boolean lanOk;
                try {
                    lanOk = GameStreamLanDiscovery.isLocalLanAddressWithRetry(address, prefix);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if(!lanOk) {System.err.println("OPALDESK_GAMESTREAM_LAN_LOST");disable(watch);return;}
                synchronized(this){if(enabled && networkWatch == watch && discovery!=null)discovery.start();}
            },2,2,java.util.concurrent.TimeUnit.SECONDS);
            return true;
        }catch(Exception|LinkageError failure){
            enabled=false;server=null;bind=null;
            if(discovery!=null){discovery.close();discovery=null;}
            if(networkWatch!=null){networkWatch.shutdownNow();networkWatch=null;}
            if(candidate!=null)candidate.close();
            throw failure;
        }
    }

    boolean isEnabled(){return enabled;}
    boolean isPlaying(){var session=current();return session!=null&&session.isPlaying();}
    org.json.JSONObject stats() throws org.json.JSONException {
        var session=current();return session==null?new org.json.JSONObject():session.stats();
    }
    synchronized String bindAddress(){return bind==null?"":bind.getHostAddress();}
    synchronized boolean discovered(){return discovery!=null&&discovery.isRegistered();}
    @Override public boolean active(){return current()!=null;}
    @Override public boolean hevc(){var c=capabilities;return c!=null&&c.hevc();}
    @Override public int hevcPixels(){var c=capabilities;return c==null?0:c.hevcPixels();}
    ProjectionEncoderCapabilities capabilities(){return capabilities;}
    synchronized MoonlightControlPlane.Request pending(){return server==null?null:server.pending();}
    synchronized boolean approve(String requestId,String pin)throws Exception{
        return enabled&&server!=null&&server.approve(requestId,pin);
    }
    synchronized boolean reject(String requestId){return server!=null&&server.reject(requestId);}
    synchronized java.util.Set<String> pins(){return server==null?java.util.Collections.emptySet():server.pins();}

    @Override public synchronized String launch(String peer,String fingerprint,byte[] key,int keyId)throws Exception{
        if(!enabled||sessions.active()||server==null||!server.pins().contains(fingerprint))return null;
        InetAddress ip=InetAddress.getByName(peer);
        if(!(ip instanceof Inet4Address)||!ip.isSiteLocalAddress())return null;
        // Refuse nonce reuse for the lifetime of this daemon, including canceled launches.
        String digest=SelfSignedCertGenerator.sha256Hex(key);
        if(usedKeys.contains(digest)||usedKeys.size()>=4096)return null;
        var extension=PluginCodeRuntime.moonlight();
        try{
            String url=sessions.launch("moonlight",()->{
                var desktop=reserve.get();
                if(desktop!=null)usedKeys.add(digest);
                return desktop;
            },desktop->extension.createProjectionSession(fingerprint,desktop,services.context,bind,(Inet4Address)ip,
                    key,keyId,config.getCastAudioBitrate(),capabilities,this::ended),MoonlightSession::open);
            if(url!=null)changed.run();
            return url;
        }catch(Exception|LinkageError failure){
            return null;
        }
    }

    private void ended(MoonlightSession session){
        if(sessions.ended("moonlight",session))changed.run();
    }
    @Override public String resume(String peer,String fingerprint,byte[] key,int keyId)throws Exception{
        var old=current();
        if(old!=null){
            if(!old.fingerprint().equals(fingerprint))return null;
            // Reject a replay before disrupting the current desktop.
            synchronized(this){
                if(!enabled||server==null||!server.pins().contains(fingerprint)
                        ||usedKeys.contains(SelfSignedCertGenerator.sha256Hex(key)))return null;
            }
            old.close();
            if(!old.awaitDrained(3000))return null;
        }
        // Re-negotiate a fresh transport and key. Desktop preservation requires a separate
        // display/transport lifetime and is deliberately not claimed by this fallback.
        return launch(peer,fingerprint,key,keyId);
    }
    @Override public boolean cancel(String fingerprint){
        var session=current();
        if(session==null)return true;
        if(!session.fingerprint().equals(fingerprint))return false;
        session.close();return session.awaitDrained(3000);
    }
    boolean disconnect(){var session=current();if(session==null)return true;session.close();return session.awaitDrained(3000);}
    boolean revoke(String fingerprint)throws Exception{
        synchronized(this){if(server==null||!server.revoke(fingerprint))return false;}
        cancel(fingerprint);return true;
    }
    void disable(){ disable(null); }
    private void disable(java.util.concurrent.ScheduledExecutorService expectedWatch){
        MoonlightControlPlane old;
        MoonlightDiscovery oldDiscovery;
        java.util.concurrent.ScheduledExecutorService oldWatch;
        synchronized(this){
            if(disabling || (expectedWatch != null && networkWatch != expectedWatch))return;
            disabling=true;
            enabled=false;old=server;server=null;bind=null;
            oldDiscovery=discovery;discovery=null;oldWatch=networkWatch;networkWatch=null;
        }
        try{
            if(oldWatch!=null)oldWatch.shutdown();
            if(oldDiscovery!=null)oldDiscovery.close();
            if(old!=null)old.close();
            disconnect();
        }finally{
            synchronized(this){disabling=false;}
            changed.run();
        }
    }
    @Override public void close(){
        synchronized(this){permanentlyClosed=true;}
        disable();
    }
}
