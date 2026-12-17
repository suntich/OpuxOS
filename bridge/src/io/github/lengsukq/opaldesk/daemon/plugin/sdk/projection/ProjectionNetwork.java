package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;

/** Host-selected network capability, never a process-wide network switch. The protocol owns wire traffic. */
public interface ProjectionNetwork extends AutoCloseable {
    InetAddress localAddress();
    boolean isAvailable();
    /** New unconnected socket, already bound to the selected network/address. */
    Socket openTcp() throws IOException;
    /** New UDP socket bound to the selected address, with an ephemeral local port. */
    DatagramSocket openUdp() throws IOException;
    @Override void close();
}
