package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.*;
import java.net.*;
import java.security.KeyPairGenerator;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlayPairVerify.*;

public final class AirPlayRtspSessionTest {
    private static byte[] response(String seq, byte[] body) {
        return concat(ascii("RTSP/1.0 200 OK\r\nCSeq: "+seq+"\r\nContent-Length: "+body.length+"\r\n\r\n"),body);
    }
    @Test public void realSocketPairVerifyThenEncryptedRequest() throws Exception { exercise(false); }
    @Test public void wrongEncryptedCseqTerminatesSession() throws Exception { exercise(true); }
    private void exercise(boolean badSequence) throws Exception {
        var key=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var peer=new AirPlayPairVerifyTest.Peer(key);
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(5000);
            Future<?> task=worker.submit(()->{
                try(Socket s=server.accept()) {
                    s.setSoTimeout(5000);var in=new BufferedInputStream(s.getInputStream());var out=s.getOutputStream();var parser=new RtspMessageReader();
                    for(int i=1;i<=2;i++){
                        var msg=parser.read(in);assertEquals("POST /pair-verify RTSP/1.0",msg.firstLine());assertEquals(""+i,msg.headers().get("cseq"));
                        out.write(response(""+i,peer.exchange(msg.body())));out.flush();
                    }
                    try(var read=new AirPlayControlRecords.Reader(derive(peer.secret,"Control-Salt","Control-Write-Encryption-Key"));
                        var write=new AirPlayControlRecords.Writer(derive(peer.secret,"Control-Salt","Control-Read-Encryption-Key"))) {
                        var msg=parser.read(new ByteArrayInputStream(read.read(in)));assertEquals("OPTIONS * RTSP/1.0",msg.firstLine());
                        assertEquals("3",msg.headers().get("cseq"));
                        write.write(out,response(badSequence?"9":"3",ascii("verified")));
                    }
                }
                return null;
            });
            try(Socket socket=new Socket(InetAddress.getLoopbackAddress(),server.getLocalPort());var client=new AirPlayRtspSession(socket,5000)) {
                assertThrows(IOException.class,()->client.request("OPTIONS","*",Map.of(),new byte[0]));
                client.verify(new Identity(ascii("test-controller"),key.getPrivate()),peer.trust());
                if(badSequence){assertThrows(IOException.class,()->client.request("OPTIONS","*",Map.of(),new byte[0]));assertTrue(socket.isClosed());}
                else assertArrayEquals(ascii("verified"),client.request("OPTIONS","*",Map.of(),new byte[0]).body());
            }
            task.get(8,TimeUnit.SECONDS);
        } finally {worker.shutdownNow();}
    }
}
