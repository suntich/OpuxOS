package io.github.lengsukq.opaldesk.daemon.stream;

import android.net.Network;
import android.net.ConnectivityManager;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionNetwork;
import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Sockets scoped to one host-approved link. No routing changes, no discovery or protocol knowledge. */
final class ProjectionNetworkLease implements ProjectionNetwork {
    interface SocketBinder {
        Socket tcp() throws IOException;
        void bindUdp(DatagramSocket socket) throws IOException;
    }
    private final InetAddress local;
    private final BooleanSupplier available;
    private final SocketBinder binder;
    private final List<Closeable> sockets=new ArrayList<>();
    private boolean closed;
    ProjectionNetworkLease(InetAddress local,BooleanSupplier available,SocketBinder binder){
        this.local=Objects.requireNonNull(local);this.available=Objects.requireNonNull(available);this.binder=Objects.requireNonNull(binder);
        if(local.isAnyLocalAddress()||local.isMulticastAddress())throw new IllegalArgumentException("explicit local address required");
    }
    /** Called by a host coordinator only after the user selected the actual network. */
    static ProjectionNetworkLease selected(ConnectivityManager manager,Network network,InetAddress local){
        Objects.requireNonNull(manager);Objects.requireNonNull(network);
        BooleanSupplier valid=()->{
            var properties=manager.getLinkProperties(network);
            return properties!=null&&properties.getLinkAddresses().stream().anyMatch(a->a.getAddress().equals(local));
        };
        return new ProjectionNetworkLease(local,valid,new SocketBinder(){
            public Socket tcp() throws IOException {return network.getSocketFactory().createSocket();}
            public void bindUdp(DatagramSocket socket) throws IOException {network.bindSocket(socket);}
        });
    }
    @Override public InetAddress localAddress(){return local;}
    @Override public synchronized boolean isAvailable(){
        if(closed)return false;
        try{return available.getAsBoolean();}catch(RuntimeException failure){return false;}
    }
    private void checkOpen() throws IOException {
        sockets.removeIf(s->s instanceof Socket?((Socket)s).isClosed():((DatagramSocket)s).isClosed());
        if(!isAvailable()||sockets.size()>=32)throw new IOException("projection network lease unavailable");
    }
    @Override public synchronized Socket openTcp() throws IOException {
        checkOpen();Socket socket=binder.tcp();boolean ok=false;
        try{
            if(socket.isConnected())throw new IOException("expected unconnected network socket");
            socket.bind(new InetSocketAddress(local,0));
            if(!isAvailable())throw new IOException("projection network lost");
            sockets.add(socket);ok=true;return socket;
        }finally{if(!ok)socket.close();}
    }
    @Override public synchronized DatagramSocket openUdp() throws IOException {
        checkOpen();DatagramSocket socket=new DatagramSocket(null);boolean ok=false;
        try{
            binder.bindUdp(socket);socket.bind(new InetSocketAddress(local,0));
            if(!isAvailable())throw new IOException("projection network lost");
            sockets.add(socket);ok=true;return socket;
        }finally{if(!ok)socket.close();}
    }
    @Override public synchronized void close(){
        if(closed)return;closed=true;
        for(Closeable socket:sockets)try{socket.close();}catch(IOException ignored){}
        sockets.clear();
    }
}
