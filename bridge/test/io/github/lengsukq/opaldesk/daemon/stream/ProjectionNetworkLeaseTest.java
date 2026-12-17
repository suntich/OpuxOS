package io.github.lengsukq.opaldesk.daemon.stream;

import java.io.IOException;
import java.net.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionNetworkLeaseTest {
    @Test public void actualBoundTcpUdpSocketsAndRevocation() throws Exception {
        var loop=InetAddress.getLoopbackAddress();var available=new AtomicBoolean(true);
        try(var lease=new ProjectionNetworkLease(loop,available::get,new ProjectionNetworkLease.SocketBinder(){
            public Socket tcp(){return new Socket();}
            public void bindUdp(DatagramSocket socket){}
        });var server=new ServerSocket(0,1,loop);var receiver=new DatagramSocket(0,loop)){
            var tcp=lease.openTcp();var udp=lease.openUdp();
            assertEquals(loop,tcp.getLocalAddress());assertEquals(loop,udp.getLocalAddress());
            tcp.connect(new InetSocketAddress(loop,server.getLocalPort()),1000);
            try(var incoming=server.accept()){tcp.getOutputStream().write(42);incoming.setSoTimeout(1000);assertEquals(42,incoming.getInputStream().read());}
            udp.send(new DatagramPacket(new byte[]{23},1,loop,receiver.getLocalPort()));
            var packet=new DatagramPacket(new byte[8],8);receiver.setSoTimeout(1000);receiver.receive(packet);assertEquals(23,packet.getData()[0]);
            available.set(false);assertFalse(lease.isAvailable());assertThrows(IOException.class,lease::openTcp);assertThrows(IOException.class,lease::openUdp);
            lease.close();assertTrue(tcp.isClosed());assertTrue(udp.isClosed());assertThrows(IOException.class,lease::openTcp);
        }
    }
}
