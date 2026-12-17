package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Arrays;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;
import static io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlayPairVerify.*;

public final class AirPlayPairVerifyTest {
    private static final byte[] LOCAL=ascii("test-controller"), PEER=ascii("test-accessory");
    /** In-memory peer performs the other half of the cryptographic exchange with fresh test identities. */
    static final class Peer implements Transport {
        final KeyPair signing,localSigning; byte[] secret,localEphemeral,remoteEphemeral; int round;
        boolean rejectFinal,wrongSignature,wrongId; byte[] firstResponse;
        Peer(KeyPair localSigning)throws Exception{this(localSigning,KeyPairGenerator.getInstance("Ed25519").generateKeyPair());}
        Peer(KeyPair localSigning,KeyPair signing){this.localSigning=localSigning;this.signing=signing;}
        TrustedPeer trust()throws Exception{return new TrustedPeer(PEER,edRaw(signing.getPublic()));}
        @Override public byte[] exchange(byte[] req)throws IOException {
            try {
                var fields=decode(req);int state=required(fields,STATE,1,1)[0];round++;
                if(state==1&&round==1){
                    var eph=KeyPairGenerator.getInstance("X25519").generateKeyPair();localEphemeral=required(fields,PUBLIC_KEY,32,32);remoteEphemeral=xRaw(eph.getPublic());secret=shared(eph.getPrivate(),localEphemeral);
                    byte[] id=wrongId?ascii("different"):PEER;
                    Signature sig=Signature.getInstance("Ed25519");sig.initSign(wrongSignature?localSigning.getPrivate():signing.getPrivate());sig.update(concat(remoteEphemeral,id,localEphemeral));
                    byte[] key=derive(secret,"Pair-Verify-Encrypt-Salt","Pair-Verify-Encrypt-Info");
                    byte[] encrypted=aead(true,key,nonce("PV-Msg02"),tlv(Map.of(IDENTIFIER,id,SIGNATURE,sig.sign())),new byte[0]);
                    firstResponse=tlv(Map.of(STATE,new byte[]{2},PUBLIC_KEY,remoteEphemeral,ENCRYPTED,encrypted));return firstResponse;
                }
                if(state!=3||round!=2)throw new IOException("unexpected state");
                var inner=decode(aead(false,derive(secret,"Pair-Verify-Encrypt-Salt","Pair-Verify-Encrypt-Info"),nonce("PV-Msg03"),required(fields,ENCRYPTED,16,8192),new byte[0]));
                assertArrayEquals(LOCAL,required(inner,IDENTIFIER,1,255));Signature sig=Signature.getInstance("Ed25519");sig.initVerify(localSigning.getPublic());sig.update(concat(localEphemeral,LOCAL,remoteEphemeral));assertTrue(sig.verify(required(inner,SIGNATURE,64,64)));
                return rejectFinal?tlv(Map.of(STATE,new byte[]{4},ERROR,new byte[]{2})):tlv(Map.of(STATE,new byte[]{4}));
            }catch(GeneralSecurityException e){throw new IOException(e);}
        }
    }
    @Test public void mutualSignatureExchangeDerivesMatchingDirectionalKeys()throws Exception{
        KeyPair local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();Peer peer=new Peer(local);
        Keys result=verify(new Identity(LOCAL,local.getPrivate()),peer.trust(),peer);
        assertEquals(2,peer.round);assertArrayEquals(derive(peer.secret,"Control-Salt","Control-Write-Encryption-Key"),result.write());
        assertArrayEquals(derive(peer.secret,"Control-Salt","Control-Read-Encryption-Key"),result.read());assertFalse(Arrays.equals(result.write(),result.read()));
        assertArrayEquals(derive(peer.secret,"DataStream-Salt42","DataStream-Output-Encryption-Key"),result.streamKey(42));
        assertFalse(Arrays.equals(result.streamKey(42),result.streamKey(43)));result.destroy();
        assertThrows(IllegalStateException.class,()->result.streamKey(42));
    }
    @Test public void rejectWrongKeyAndWrongIdentityBeforeSendingProof()throws Exception{
        KeyPair local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();Identity identity=new Identity(LOCAL,local.getPrivate());
        Peer a=new Peer(local);a.wrongSignature=true;assertThrows(GeneralSecurityException.class,()->verify(identity,a.trust(),a));assertEquals(1,a.round);
        Peer b=new Peer(local);b.wrongId=true;assertThrows(GeneralSecurityException.class,()->verify(identity,b.trust(),b));assertEquals(1,b.round);
        assertThrows(IllegalArgumentException.class,()->new TrustedPeer(PEER,new byte[0]));
    }
    @Test public void rejectFinalErrorAndReplayOfPreviousEphemeralResponse()throws Exception{
        KeyPair local=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();Identity identity=new Identity(LOCAL,local.getPrivate());
        Peer peer=new Peer(local);peer.rejectFinal=true;assertThrows(IOException.class,()->verify(identity,peer.trust(),peer));
        assertThrows(GeneralSecurityException.class,()->verify(identity,peer.trust(),ignored->peer.firstResponse));
    }
    @Test public void tlvRejectsAmbiguousDuplicateAndTruncation()throws Exception{
        byte[] b=new byte[512];assertArrayEquals(b,decode(tlv(Map.of(ENCRYPTED,b))).get(ENCRYPTED));
        assertThrows(IOException.class,()->decode(new byte[]{6,1,2,6,1,4}));assertThrows(IOException.class,()->decode(new byte[]{6,2,1}));
        assertThrows(IOException.class,()->decode(new byte[8193]));
    }
    @Test public void encryptedControlRecordsRoundTripAndRejectReplayTamper()throws Exception{
        byte[] key=new byte[32];new java.security.SecureRandom().nextBytes(key);byte[] message=new byte[2500];new java.util.Random(7).nextBytes(message);
        var out=new ByteArrayOutputStream();try(var w=new AirPlayControlRecords.Writer(key)){w.write(out,message);}
        byte[] wire=out.toByteArray();try(var r=new AirPlayControlRecords.Reader(key)){
            var in=new ByteArrayInputStream(wire);assertArrayEquals(message,concat(r.read(in),r.read(in),r.read(in)));assertNull(r.read(in));
        }
        try(var r=new AirPlayControlRecords.Reader(key)){
            assertNotNull(r.read(new ByteArrayInputStream(wire)));assertThrows(IOException.class,()->r.read(new ByteArrayInputStream(wire)));
            assertThrows(IOException.class,()->r.read(new ByteArrayInputStream(wire)));
        }
        wire[10]^=1;try(var r=new AirPlayControlRecords.Reader(key)){assertThrows(IOException.class,()->r.read(new ByteArrayInputStream(wire)));}
    }
}
