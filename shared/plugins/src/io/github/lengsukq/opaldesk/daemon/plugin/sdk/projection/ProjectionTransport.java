package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** Revocable TCP capability for a single peer and an explicitly selected interface.
 * The application UID that requested the Android Network creates the sockets. */
public final class ProjectionTransport implements Closeable {
    public interface Factory { Socket create() throws IOException; }
    public interface Listener { Socket accept() throws IOException; }
    private final Factory factory;
    private final InetAddress local, peer;
    private final List<Closeable> resources = new ArrayList<>();
    private boolean closed;

    public ProjectionTransport(InetAddress local, InetAddress peer, Factory factory) {
        if (local.isAnyLocalAddress() || local.isMulticastAddress() || peer.isAnyLocalAddress()
                || peer.isMulticastAddress() || local.equals(peer)) throw new IllegalArgumentException("Invalid peer");
        this.local = local;
        this.peer = peer;
        this.factory = factory;
    }

    public InetAddress local() { return local; }
    public InetAddress peer() { return peer; }
    public String localAddress() { return local.getHostAddress(); }

    private synchronized <T extends Closeable> T own(T socket) throws IOException {
        resources.removeIf(item -> item instanceof Socket && ((Socket) item).isClosed());
        if (closed || resources.size() >= 32) {
            socket.close();
            throw new IOException("Projection transport unavailable");
        }
        resources.add(socket);
        return socket;
    }

    public Socket connect(int port) throws IOException {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid port");
        Socket socket = own(factory.create());
        try {
            socket.bind(new InetSocketAddress(local, 0));
            socket.connect(new InetSocketAddress(peer, port), 8000);
            socket.setSoTimeout(15000);
            socket.setTcpNoDelay(true);
            return socket;
        } catch (IOException | RuntimeException failure) {
            socket.close();
            throw failure;
        }
    }

    public Listener listen(int port) throws IOException {
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid port");
        ServerSocket server = own(new ServerSocket());
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(local, port), 2);
        return () -> {
            while (true) {
                Socket socket = server.accept();
                if (peer.equals(socket.getInetAddress())) {
                    own(socket);
                    socket.setTcpNoDelay(true);
                    return socket;
                }
                socket.close();
            }
        };
    }

    @Override public synchronized void close() {
        closed = true;
        for (Closeable socket : resources) try { socket.close(); } catch (IOException ignored) {}
        resources.clear();
    }
}
