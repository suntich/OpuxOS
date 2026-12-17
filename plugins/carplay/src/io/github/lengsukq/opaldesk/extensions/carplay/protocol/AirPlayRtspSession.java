package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Serial request channel over a caller-selected connected socket. No implicit trust or reconnect. */
public final class AirPlayRtspSession implements AutoCloseable {
    private final Socket socket;
    private final InputStream wireIn;
    private final OutputStream wireOut;
    private final RtspMessageReader parser = new RtspMessageReader();
    private final AtomicBoolean closed = new AtomicBoolean();
    private AirPlayControlRecords.Reader reader;
    private AirPlayControlRecords.Writer writer;
    private InputStream clearIn;
    private int nextSequence = 1;
    private boolean attempted;
    private boolean setupAttempted;
    private boolean eventsClaimed;
    synchronized byte[][] claimEventKeys() throws IOException, GeneralSecurityException {
        if (closed.get() || sessionKeys == null || eventsClaimed) throw new IOException("Verified event lane required");
        eventsClaimed = true;
        return new byte[][]{sessionKeys.eventKey(true), sessionKeys.eventKey(false)};
    }

    public synchronized AirPlayPairVerify.TrustedPeer setupWithCode(AirPlayPairVerify.Identity identity,byte[] publicKey,AirPlayPairSetup.CodeProvider provider)
            throws IOException,GeneralSecurityException {
        if(closed.get()||attempted||setupAttempted)throw new IOException("setup unavailable");
        setupAttempted=true;
        try {
            return AirPlayPairSetup.setupWithCode(identity,publicKey,provider,body ->
                    exchange("POST","/pair-setup",Map.of("Content-Type","application/octet-stream"),body,false).body());
        } catch(IOException|GeneralSecurityException|RuntimeException e){close();throw e;}
    }
    private AirPlayPairVerify.Keys sessionKeys;
    private final Set<Long> streamIds = new HashSet<>();

    public AirPlayRtspSession(Socket socket, int readTimeoutMs) throws IOException {
        this.socket = Objects.requireNonNull(socket);
        if (!socket.isConnected() || socket.isClosed() || readTimeoutMs < 1 || readTimeoutMs > 30000)
            throw new IllegalArgumentException("connected socket and bounded timeout required");
        socket.setSoTimeout(readTimeoutMs);
        wireIn = new BufferedInputStream(socket.getInputStream(), 4096);
        wireOut = socket.getOutputStream();
    }

    public java.net.InetAddress peerAddress() { return socket.getInetAddress(); }
    public int peerPort() { return socket.getPort(); }
    public java.net.InetAddress localAddress() { return socket.getLocalAddress(); }
    /** Derive once per stream; caller cannot obtain the raw pair-verify shared secret. */
    public synchronized byte[] claimStreamKey(long connectionId) throws IOException,GeneralSecurityException {
        if(closed.get()||sessionKeys==null||connectionId<=0||streamIds.size()>=16||!streamIds.add(connectionId))
            throw new IOException("verified unused stream identity required");
        return sessionKeys.streamKey(connectionId);
    }

    /** Explicit first pairing. Caller must decide whether to retain the returned verified identity. */
    public synchronized AirPlayPairVerify.TrustedPeer setup(AirPlayPairVerify.Identity identity,byte[] publicKey,char[] userCode)
            throws IOException,GeneralSecurityException {
        if(closed.get()||attempted||setupAttempted)throw new IOException("setup unavailable");
        setupAttempted=true;
        try {
            return AirPlayPairSetup.setup(identity,publicKey,userCode,body ->
                    exchange("POST","/pair-setup",Map.of("Content-Type","application/octet-stream"),body,false).body());
        } catch(IOException|GeneralSecurityException|RuntimeException e){close();throw e;}
    }

    /** Verify a previously provisioned identity before any session or media request can be sent. */
    public synchronized void verify(AirPlayPairVerify.Identity identity, AirPlayPairVerify.TrustedPeer peer)
            throws IOException, GeneralSecurityException {
        if (closed.get() || attempted) throw new IOException("verification unavailable");
        attempted = true;
        try {
            var keys = AirPlayPairVerify.verify(identity, peer, body ->
                    exchange("POST", "/pair-verify", Map.of("Content-Type", "application/octet-stream"), body, false).body());
            sessionKeys = keys;
            byte[] read = keys.read(), write = keys.write();
            try {
                reader = new AirPlayControlRecords.Reader(read);
                writer = new AirPlayControlRecords.Writer(write);
                clearIn = new InputStream() {
                    private byte[] record = new byte[0]; private int offset;
                    private boolean ensure() throws IOException {
                        if (record == null) return false;
                        if (offset < record.length) return true;
                        record = reader.read(wireIn); offset = 0;
                        return record != null;
                    }
                    @Override public int read() throws IOException { return ensure() ? record[offset++] & 255 : -1; }
                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        Objects.checkFromIndexSize(off,len,b.length); if (len==0) return 0;
                        if (!ensure()) return -1;
                        int count=Math.min(len,record.length-offset); System.arraycopy(record,offset,b,off,count);offset+=count;return count;
                    }
                };
            } finally { Arrays.fill(read,(byte)0);Arrays.fill(write,(byte)0); }
        } catch (IOException | GeneralSecurityException | RuntimeException e) { close(); throw e; }
    }

    public synchronized RtspMessageReader.Message request(String method,String target,Map<String,String> headers,byte[] body) throws IOException {
        if (closed.get() || writer==null || reader==null) throw new IOException("verified connection required");
        try { return exchange(method,target,headers,body,true); }
        catch (IOException | RuntimeException e) { close(); throw e; }
    }

    private RtspMessageReader.Message exchange(String method,String target,Map<String,String> headers,byte[] body,boolean encrypted) throws IOException {
        if (closed.get() || nextSequence==Integer.MAX_VALUE) throw new IOException("session closed or sequence exhausted");
        if (method==null || !method.matches("[A-Z_]{1,32}") || target==null || target.length()>2048 || !target.matches("[!-~]+")
                || body==null || body.length>1024*1024 || headers==null || headers.size()>32) throw new IOException("invalid RTSP request");
        int sequence=nextSequence++;
        StringBuilder h=new StringBuilder(method).append(' ').append(target).append(" RTSP/1.0\r\nCSeq: ").append(sequence)
                .append("\r\nContent-Length: ").append(body.length).append("\r\n");
        Set<String> names=new HashSet<>();
        for(var entry:headers.entrySet()) {
            String name=entry.getKey(),value=entry.getValue();
            if(name==null||!name.matches("[A-Za-z0-9-]{1,64}")||value==null||value.length()>2048||!value.matches("[ -~]*"))throw new IOException("invalid RTSP header");
            String lower=name.toLowerCase(Locale.ROOT);
            if(!names.add(lower)||Set.of("cseq","content-length","transfer-encoding").contains(lower))throw new IOException("reserved/duplicate header");
            h.append(name).append(": ").append(value).append("\r\n");
        }
        h.append("\r\n"); if(h.length()>16384)throw new IOException("request header too large");
        byte[] packet=AirPlayPairVerify.concat(h.toString().getBytes(StandardCharsets.US_ASCII),body);
        if(encrypted)writer.write(wireOut,packet);else{wireOut.write(packet);wireOut.flush();}
        var response=parser.read(encrypted?clearIn:wireIn);
        if(!Integer.toString(sequence).equals(response.headers().get("cseq")))throw new IOException("unexpected RTSP sequence");
        if(!response.firstLine().matches("RTSP/1\\.0 2[0-9]{2}( [ -~]*)?"))throw new IOException("RTSP request rejected");
        return response;
    }

    /** Close the socket first, so cancellation can interrupt blocking I/O even while a request holds the lock. */
    @Override public void close() {
        if(!closed.compareAndSet(false,true))return;
        try{socket.close();}catch(IOException ignored){}
        synchronized(this){if(reader!=null)reader.close();if(writer!=null)writer.close();if(sessionKeys!=null)sessionKeys.destroy();streamIds.clear();}
    }
}
