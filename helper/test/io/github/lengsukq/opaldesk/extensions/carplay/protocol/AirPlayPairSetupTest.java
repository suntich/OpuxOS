package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.IOException;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;
import static io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlayPairVerify.*;
import static io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlaySrpClient.*;

public final class AirPlayPairSetupTest {
    private static final byte[] LOCAL=ascii("test-controller"),REMOTE=ascii("test-accessory");
    private static final char[] CODE={'2','7','1','8'};
    private static final class Receiver implements Transport {
        final KeyPair identity; final byte[] salt=new byte[16];
        BigInteger verifier,b,B; byte[] session; int exchanges; boolean invalidProof,invalidSignature;
        Receiver()throws Exception{identity=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();new SecureRandom().nextBytes(salt);}
        @Override public byte[] exchange(byte[] request)throws IOException {
            try {
                exchanges++;var msg=decode(request);int state=required(msg,STATE,1,1)[0];
                if(state==1){
                    verifier=G.modPow(integer(hash(salt,hash(USER,ascii(":"),ascii(new String(CODE))))),N);
                    b=new BigInteger(256,new SecureRandom()).add(BigInteger.ONE);BigInteger k=integer(hash(pad(N),pad(G)));
                    B=k.multiply(verifier).add(G.modPow(b,N)).mod(N);
                    return tlv(Map.of(STATE,new byte[]{2},2,salt,PUBLIC_KEY,pad(B)));
                }
                if(state==3){
                    byte[] A=required(msg,PUBLIC_KEY,384,384);BigInteger u=integer(hash(A,pad(B)));
                    session=hash(unsigned(integer(A).multiply(verifier.modPow(u,N)).mod(N).modPow(b,N)));
                    byte[] h=hash(unsigned(N)),g=hash(unsigned(G));for(int i=0;i<h.length;i++)h[i]^=g[i];
                    byte[] expected=hash(h,hash(USER),salt,A,pad(B),session);
                    if(!MessageDigest.isEqual(expected,required(msg,4,64,64)))return tlv(Map.of(STATE,new byte[]{4},ERROR,new byte[]{2}));
                    byte[] proof=hash(A,expected,session);if(invalidProof)proof[0]^=1;
                    return tlv(Map.of(STATE,new byte[]{4},4,proof));
                }
                if(state!=5)throw new IOException("unexpected setup state");
                byte[] enc=derive(session,"Pair-Setup-Encrypt-Salt","Pair-Setup-Encrypt-Info");
                var inner=decode(aead(false,enc,nonce("PS-Msg05"),required(msg,ENCRYPTED,16,8192),new byte[0]));
                byte[] id=required(inner,IDENTIFIER,1,255),pk=required(inner,PUBLIC_KEY,32,32);
                assertArrayEquals(LOCAL,id);Signature check=Signature.getInstance("Ed25519");check.initVerify(edPublic(pk));
                check.update(concat(derive(session,"Pair-Setup-Controller-Sign-Salt","Pair-Setup-Controller-Sign-Info"),id,pk));assertTrue(check.verify(required(inner,SIGNATURE,64,64)));
                byte[] pub=edRaw(identity.getPublic());Signature signer=Signature.getInstance("Ed25519");signer.initSign(identity.getPrivate());
                signer.update(concat(derive(session,"Pair-Setup-Accessory-Sign-Salt","Pair-Setup-Accessory-Sign-Info"),REMOTE,pub));byte[] signature=signer.sign();if(invalidSignature)signature[0]^=1;
                return tlv(Map.of(STATE,new byte[]{6},ENCRYPTED,aead(true,enc,nonce("PS-Msg06"),tlv(Map.of(IDENTIFIER,REMOTE,PUBLIC_KEY,pub,SIGNATURE,signature)),new byte[0])));
            }catch(GeneralSecurityException e){throw new IOException(e);}
        }
    }
    @Test public void labEntryPairsAndVerifiesOnOneSocketBeforeReturningKeys() throws Exception {
        exerciseSocketPairing(false);
    }

    @Test public void phoneConnectorUsesAndroidCompatibleSeedAndVerifiesBeforePersisting() throws Exception {
        exerciseSocketPairing(true);
    }

    private void exerciseSocketPairing(boolean phonePath) throws Exception {
        var entry = new io.github.lengsukq.opaldesk.extensions.carplay.CarPlayExtensionImpl();
        var phone = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var setup = new Receiver();
        var verify = new AirPlayPairVerifyTest.Peer(phone, setup.identity);
        var address = java.net.InetAddress.getLoopbackAddress();
        var network = new io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionNetwork() {
            public java.net.InetAddress localAddress() { return java.net.InetAddress.getLoopbackAddress(); }
            public boolean isAvailable() { return true; }
            public java.net.Socket openTcp() {
                return new java.net.Socket() {
                    @Override public void connect(java.net.SocketAddress target, int timeout) throws IOException {
                        super.connect(new java.net.InetSocketAddress(address,
                                ((java.net.InetSocketAddress)target).getPort()), timeout);
                    }
                };
            }
            public java.net.DatagramSocket openUdp() { throw new AssertionError(); }
            public void close() { throw new AssertionError(); }
        };
        var peer = java.net.InetAddress.getByName("192.0.2.10");
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var server = new java.net.ServerSocket(0, 1, address)) {
            server.setSoTimeout(5000);
            var receiver = executor.submit(() -> {
                try (var socket = server.accept()) {
                    socket.setSoTimeout(5000);
                    var parser = new RtspMessageReader();
                    for (int n = 1; n <= 5; n++) {
                        var message = parser.read(socket.getInputStream());
                        assertEquals(n <= 3 ? "POST /pair-setup RTSP/1.0" : "POST /pair-verify RTSP/1.0",
                                message.firstLine());
                        byte[] body = (n <= 3 ? (Transport)setup : verify).exchange(message.body());
                        socket.getOutputStream().write(concat(ascii("RTSP/1.0 200 OK\r\nCSeq: " + n +
                                "\r\nContent-Length: " + body.length + "\r\n\r\n"), body));
                    }
                }
                return true;
            });
            var code = CODE.clone();
            TrustedPeer trusted;
            if (phonePath) {
                var encoded = phone.getPrivate().getEncoded();
                var seed = java.util.Arrays.copyOfRange(encoded,encoded.length-32,encoded.length);
                var identity = new AirPlayCredentials(seed,null);
                try(var socket = new java.net.Socket(address,server.getLocalPort());
                    var channel = new AirPlayRtspSession(socket,5000)) {
                    var saved = identity.verify(channel,new String(LOCAL,java.nio.charset.StandardCharsets.US_ASCII),code,() -> true);
                    trusted = AirPlayCredentials.Companion.load(saved).getPeer();
                    assertArrayEquals(new byte[32],seed);
                }
            } else {
                trusted = entry.pair(network, peer, server.getLocalPort(), LOCAL, phone.getPrivate(),
                        edRaw(phone.getPublic()), code, () -> true);
            }
            assertArrayEquals(new char[CODE.length], code);
            assertArrayEquals(REMOTE, trusted.id());
            assertArrayEquals(edRaw(setup.identity.getPublic()), trusted.publicKey());
            assertTrue(receiver.get(5, java.util.concurrent.TimeUnit.SECONDS));
            var denied = CODE.clone();
            assertThrows(IllegalStateException.class, () -> entry.pair(network, peer, server.getLocalPort(),
                    LOCAL, phone.getPrivate(), edRaw(phone.getPublic()), denied, () -> false));
            assertArrayEquals(new char[CODE.length], denied);
        } finally { executor.shutdownNow(); }
    }

    @Test public void firstPairingReturnsOnlyMutuallyVerifiedIdentity()throws Exception{
        KeyPair local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();Receiver remote=new Receiver();
        var trusted=AirPlayPairSetup.setup(new Identity(LOCAL,local.getPrivate()),edRaw(local.getPublic()),CODE,remote);
        assertArrayEquals(REMOTE,trusted.id());assertArrayEquals(edRaw(remote.identity.getPublic()),trusted.publicKey());assertEquals(3,remote.exchanges);
    }
    @Test public void deferredCodeIsRequestedAfterM1AndCleared()throws Exception{
        var local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();var remote=new Receiver();var code=CODE.clone();
        var trusted=AirPlayPairSetup.setupWithCode(new Identity(LOCAL,local.getPrivate()),edRaw(local.getPublic()),()->{
            assertEquals(1,remote.exchanges);return code;
        },remote);
        assertArrayEquals(REMOTE,trusted.id());assertEquals(3,remote.exchanges);assertArrayEquals(new char[code.length],code);
    }
    @Test public void cancelledCodeNeverSendsProof()throws Exception{
        var local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();var remote=new Receiver();
        assertThrows(IOException.class,()->AirPlayPairSetup.setupWithCode(new Identity(LOCAL,local.getPrivate()),edRaw(local.getPublic()),()->{
            throw new IOException("cancelled");
        },remote));assertEquals(1,remote.exchanges);
    }
    @Test public void rejectsIncorrectCodeAndProofWithoutRetry()throws Exception{
        KeyPair local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();var id=new Identity(LOCAL,local.getPrivate());byte[] key=edRaw(local.getPublic());
        Receiver a=new Receiver();assertThrows(IOException.class,()->AirPlayPairSetup.setup(id,key,new char[]{'1','2','3','4'},a));assertEquals(2,a.exchanges);
        Receiver b=new Receiver();b.invalidProof=true;assertThrows(GeneralSecurityException.class,()->AirPlayPairSetup.setup(id,key,CODE,b));assertEquals(2,b.exchanges);
        Receiver c=new Receiver();c.invalidSignature=true;assertThrows(GeneralSecurityException.class,()->AirPlayPairSetup.setup(id,key,CODE,c));assertEquals(3,c.exchanges);
    }
    @Test public void rejectsDegeneratePublicKeyAndEmptyCode()throws Exception{
        assertThrows(GeneralSecurityException.class,()->new AirPlaySrpClient(new byte[16],new byte[384],CODE));
        KeyPair local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();Receiver remote=new Receiver();
        assertThrows(GeneralSecurityException.class,()->AirPlayPairSetup.setup(new Identity(LOCAL,local.getPrivate()),edRaw(local.getPublic()),new char[0],remote));assertEquals(0,remote.exchanges);
    }
}
