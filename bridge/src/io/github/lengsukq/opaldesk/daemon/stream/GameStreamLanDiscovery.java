package io.github.lengsukq.opaldesk.daemon.stream;

import android.content.Context;
import io.github.lengsukq.opaldesk.net.NetworkAddressPolicy;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.InterfaceAddress;
import java.util.Enumeration;

/** LAN-only discovery; failure leaves explicit IP connection available. */
final class GameStreamLanDiscovery {
    private static volatile Endpoint lastGood;

    static final class Endpoint {
        final Inet4Address address;
        final int prefix;
        Endpoint(Inet4Address address,int prefix){this.address=address;this.prefix=prefix;}
    }

    static synchronized Endpoint selectEndpoint(Context context) throws Exception {
        Endpoint found=activePhysicalEndpoint(context);
        if(found==null)try { found = scan(); } catch (Exception transientFailure) { found = null; }
        if (found != null) {
            lastGood = found;
            return found;
        }
        // Enumeration can miss Wi-Fi briefly during roaming/CPU spikes; reuse a verified address.
        if (lastGood != null && isLocalLanAddress(lastGood.address, lastGood.prefix)) return lastGood;
        lastGood = null;
        return null;
    }

    private static Endpoint activePhysicalEndpoint(Context context) {
        if(context==null)return null;
        try{
            ConnectivityManager manager=context.getSystemService(ConnectivityManager.class);
            if(manager==null)return null;
            var network=manager.getActiveNetwork();
            if(network==null)return null;
            var caps=manager.getNetworkCapabilities(network);
            var link=manager.getLinkProperties(network);
            if(caps==null||link==null||caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    ||(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))return null;
            for(var a:link.getLinkAddresses()){
                if(a.getAddress() instanceof Inet4Address&&a.getAddress().isSiteLocalAddress()
                        &&a.getPrefixLength()>=8&&a.getPrefixLength()<=32
                        &&isLocalLanAddress((Inet4Address)a.getAddress(),a.getPrefixLength()))
                    return new Endpoint((Inet4Address)a.getAddress(),a.getPrefixLength());
            }
        }catch(RuntimeException ignored){}
        return null;
    }

    private static Endpoint scan() throws Exception {
        Endpoint ethernet=null;
        Enumeration<NetworkInterface> nics=NetworkInterface.getNetworkInterfaces();
        while(nics!=null&&nics.hasMoreElements()){
            NetworkInterface nic=nics.nextElement();
            if(!nic.isUp()||nic.isLoopback()||nic.isVirtual())continue;
            String name=nic.getName();
            if (!NetworkAddressPolicy.isDiscoveryInterface(name)) continue;
            boolean wlan = NetworkAddressPolicy.isDiscoveryWifi(name);
            for(InterfaceAddress entry:nic.getInterfaceAddresses()){
                if(!(entry.getAddress() instanceof Inet4Address)||!entry.getAddress().isSiteLocalAddress()
                        ||entry.getNetworkPrefixLength()<8||entry.getNetworkPrefixLength()>32)continue;
                Endpoint endpoint=new Endpoint((Inet4Address)entry.getAddress(),entry.getNetworkPrefixLength());
                if(wlan)return endpoint;
                if(ethernet==null)ethernet=endpoint;
            }
        }
        return ethernet;
    }

    static boolean isLocalLanAddressWithRetry(Inet4Address addr,int prefix) throws InterruptedException {
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                if (isLocalLanAddress(addr, prefix)) return true;
            } catch (RuntimeException ignored) {
            }
            if (attempt < 3) Thread.sleep(200);
        }
        return false;
    }

    static boolean isLocalLanAddress(Inet4Address addr,int prefix){
        try{
            NetworkInterface nic=NetworkInterface.getByInetAddress(addr);
            if(nic==null||!nic.isUp()||nic.isLoopback()||nic.isVirtual())return false;
            String name=nic.getName();
            if (!NetworkAddressPolicy.isDiscoveryInterface(name)) return false;
            for(InterfaceAddress entry:nic.getInterfaceAddresses())
                if(addr.equals(entry.getAddress())&&prefix==entry.getNetworkPrefixLength())return true;
        }catch(Exception ignored){}
        return false;
    }

}
