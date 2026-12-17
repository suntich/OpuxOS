package io.github.lengsukq.opaldesk.extensions.moonlight;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightControlPlane;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.MoonlightDiscovery;
import java.net.Inet4Address;

/** LAN-only mDNS registration. */
final class LanDiscovery implements MoonlightDiscovery {
    private final Context context;
    private final Inet4Address address;
    private NsdManager manager;
    private NsdManager.RegistrationListener listener;
    private volatile boolean registered;
    private volatile boolean closed;
    private long retryAfterMs;
    private long registrationDeadlineMs;
    private Network registeredNetwork;
    private void abandonRegistration() {
        NsdManager.RegistrationListener old=listener;
        listener=null;
        registered=false;
        registrationDeadlineMs=0;
        registeredNetwork=null;
        if(manager!=null&&old!=null)try{manager.unregisterService(old);}catch(RuntimeException ignored){}
    }

    LanDiscovery(Context context,Inet4Address address){this.context=context;this.address=address;}
    public boolean isRegistered(){return registered&&!closed;}

    public synchronized void start(){
        long now=android.os.SystemClock.elapsedRealtime();
        if(closed)return;
        if(listener!=null&&registered&&now<retryAfterMs)return;
        if(listener!=null&&!registered&&now<registrationDeadlineMs)return;
        if(listener==null&&now<retryAfterMs)return;
        retryAfterMs=now+15_000L;
        try{
            // Restrict discovery to the same Wi-Fi/Ethernet network as the listening socket.
            ConnectivityManager cm=context.getSystemService(ConnectivityManager.class);
            Network selected=null;
            if(cm!=null)for(Network n:cm.getAllNetworks()){
                var caps=cm.getNetworkCapabilities(n);
                var link=cm.getLinkProperties(n);
                if(caps==null||link==null||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        ||(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))continue;
                for(var a:link.getLinkAddresses())if(address.equals(a.getAddress()))selected=n;
                if(selected!=null)break;
            }
            if(listener!=null){
                if(registered&&selected!=null&&selected.equals(registeredNetwork))return;
                System.err.println(registered?"OPALDESK_GAMESTREAM_NSD_NETWORK_CHANGED":"OPALDESK_GAMESTREAM_NSD_CALLBACK_TIMEOUT");
                abandonRegistration();
            }
            if(selected==null||Build.VERSION.SDK_INT<33){
                System.err.println("OPALDESK_GAMESTREAM_NSD_UNAVAILABLE reason=no_matching_network_or_api");
                return;
            }
            manager=context.getSystemService(NsdManager.class);
            if(manager==null){
                System.err.println("OPALDESK_GAMESTREAM_NSD_UNAVAILABLE reason=no_manager");
                return;
            }
            NsdServiceInfo info=new NsdServiceInfo();
            info.setServiceName("OpalDesk-"+Build.MODEL);
            info.setServiceType("_nvstream._tcp.");
            info.setPort(MoonlightControlPlane.HTTP_PORT);
            info.setNetwork(selected);
            registrationDeadlineMs=now+12_000L;
            registeredNetwork=selected;
            listener=new NsdManager.RegistrationListener(){
                public void onServiceRegistered(NsdServiceInfo service){
                    synchronized(LanDiscovery.this){
                        if(listener!=this||closed)return;
                        registered=true;
                        System.out.println("OPALDESK_GAMESTREAM_NSD_REGISTERED");
                    }
                }
                public void onRegistrationFailed(NsdServiceInfo service,int error){
                    synchronized(LanDiscovery.this){
                        if(listener!=this)return;
                        registered=false;listener=null;registrationDeadlineMs=0;registeredNetwork=null;
                        System.err.println("OPALDESK_GAMESTREAM_NSD_REGISTRATION_FAILED code="+error);
                    }
                }
                public void onServiceUnregistered(NsdServiceInfo service){
                    synchronized(LanDiscovery.this){
                        if(listener!=this)return;
                        registered=false;listener=null;registeredNetwork=null;
                    }
                }
                public void onUnregistrationFailed(NsdServiceInfo service,int error){
                    synchronized(LanDiscovery.this){
                        if(listener!=this)return;
                        registered=false;
                        System.err.println("OPALDESK_GAMESTREAM_NSD_UNREGISTRATION_FAILED code="+error);
                    }
                }
            };
            try {
                manager.registerService(info,NsdManager.PROTOCOL_DNS_SD,listener);
            } catch(RuntimeException|LinkageError failure) {
                abandonRegistration();
                System.err.println("OPALDESK_GAMESTREAM_NSD_REGISTER_FAILED "+failure.getClass().getSimpleName());
            }
        }catch(RuntimeException failure){
            abandonRegistration();
            System.err.println("OPALDESK_GAMESTREAM_NSD_UNAVAILABLE "+failure.getClass().getSimpleName());
        }
    }

    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        abandonRegistration();
        manager=null;
    }
}
