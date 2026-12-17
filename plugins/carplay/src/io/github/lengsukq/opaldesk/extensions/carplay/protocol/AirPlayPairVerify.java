package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import com.mcarplay.app.airplay.AirPlayCrypto;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** AirPlay pair-verify for a previously authenticated/provisioned peer. Never establishes first-use trust. */
public final class AirPlayPairVerify {
    static final int IDENTIFIER=1, PUBLIC_KEY=3, ENCRYPTED=5, STATE=6, ERROR=7, SIGNATURE=10;
    private static final byte[] X25519_PREFIX={0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x6e,0x03,0x21,0};
    private static final byte[] ED25519_PREFIX={0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x70,0x03,0x21,0};
    private static final int MAX_TLV=8192;
    private AirPlayPairVerify() {}

    @FunctionalInterface public interface Transport { byte[] exchange(byte[] request) throws IOException; }
    public record Identity(byte[] id, PrivateKey signingKey) {
        public Identity { requireId(id); java.util.Objects.requireNonNull(signingKey); id=id.clone(); }
        @Override public byte[] id() { return id.clone(); }
    }
    public record TrustedPeer(byte[] id, byte[] publicKey) {
        public TrustedPeer { requireId(id); if(publicKey==null||publicKey.length!=32) throw new IllegalArgumentException("pinned key required"); id=id.clone(); publicKey=publicKey.clone(); }
        @Override public byte[] id() { return id.clone(); }
        @Override public byte[] publicKey() { return publicKey.clone(); }
    }
    public static final class Keys {
        private final byte[] write, read, sharedSecret;
        private boolean destroyed;
        private Keys(byte[] write, byte[] read, byte[] sharedSecret) {
            this.write=write;this.read=read;this.sharedSecret=sharedSecret.clone();
        }
        public synchronized byte[] write() { check();return write.clone(); }
        public synchronized byte[] read() { check();return read.clone(); }
        synchronized byte[] eventKey(boolean input) throws GeneralSecurityException {
            check();
            return derive(sharedSecret, "Events-Salt", input ? "Events-Write-Encryption-Key" : "Events-Read-Encryption-Key");
        }
        synchronized byte[] streamKey(long connectionId) throws GeneralSecurityException {
            check();if(connectionId<=0)throw new GeneralSecurityException("invalid stream connection ID");
            return derive(sharedSecret,"DataStream-Salt"+connectionId,"DataStream-Output-Encryption-Key");
        }
        private void check(){if(destroyed)throw new IllegalStateException("session keys destroyed");}
        public synchronized void destroy() {destroyed=true;Arrays.fill(write,(byte)0);Arrays.fill(read,(byte)0);Arrays.fill(sharedSecret,(byte)0);}
    }

    public static Keys verify(Identity local, TrustedPeer peer, Transport transport) throws IOException, GeneralSecurityException {
        java.util.Objects.requireNonNull(local); java.util.Objects.requireNonNull(peer); java.util.Objects.requireNonNull(transport);
        var ephemeral=AirPlayCrypto.INSTANCE.x25519Generate();
        byte[] localEphemeral=ephemeral.getPublicKey();
        byte[] shared=null, encryption=null;
        try {
            Map<Integer,byte[]> m2=response(transport.exchange(tlv(Map.of(STATE,new byte[]{1},PUBLIC_KEY,localEphemeral))),2);
            byte[] remoteEphemeral=required(m2,PUBLIC_KEY,32,32);
            try { shared=AirPlayCrypto.INSTANCE.x25519Shared(ephemeral.getPrivateKey(),remoteEphemeral); }
            catch(IllegalStateException e){ throw new GeneralSecurityException("invalid key agreement",e); }
            encryption=derive(shared,"Pair-Verify-Encrypt-Salt","Pair-Verify-Encrypt-Info");
            Map<Integer,byte[]> inner=decode(aead(false,encryption,nonce("PV-Msg02"),required(m2,ENCRYPTED,16,MAX_TLV),new byte[0]));
            byte[] receiverId=required(inner,IDENTIFIER,1,255), proof=required(inner,SIGNATURE,64,64);
            if(!java.security.MessageDigest.isEqual(peer.id,receiverId)) throw new GeneralSecurityException("peer identity mismatch");
            if(!valid(peer.publicKey,concat(remoteEphemeral,receiverId,localEphemeral),proof))
                throw new GeneralSecurityException("peer signature rejected");
            byte[] proof3=sign(local.signingKey,concat(localEphemeral,local.id,remoteEphemeral));
            byte[] box=aead(true,encryption,nonce("PV-Msg03"),tlv(Map.of(IDENTIFIER,local.id,SIGNATURE,proof3)),new byte[0]);
            response(transport.exchange(tlv(Map.of(STATE,new byte[]{3},ENCRYPTED,box))),4);
            return new Keys(derive(shared,"Control-Salt","Control-Write-Encryption-Key"),derive(shared,"Control-Salt","Control-Read-Encryption-Key"),shared);
        } finally {
            Arrays.fill(ephemeral.getPrivateKey(),(byte)0);
            if(shared!=null) Arrays.fill(shared,(byte)0); if(encryption!=null) Arrays.fill(encryption,(byte)0);
        }
    }
    /** Lightweight API for Android builds without an Ed25519 JCA provider. */
    static final class Seed implements PrivateKey {
        private final byte[] key;
        Seed(byte[] key){ if(key.length!=32) throw new IllegalArgumentException(); this.key=key; }
        public String getAlgorithm(){ return "Ed25519"; }
        public String getFormat(){ return null; }
        public byte[] getEncoded(){ return null; }
    }
    static boolean valid(byte[] key, byte[] message, byte[] signature) {
        return key.length==32 && signature.length==64 && AirPlayCrypto.INSTANCE.ed25519Verify(key,message,signature);
    }
    static byte[] sign(PrivateKey key,byte[] message) throws GeneralSecurityException {
        if (key instanceof Seed) return AirPlayCrypto.INSTANCE.ed25519Sign(((Seed)key).key,message);
        Signature signer=Signature.getInstance("Ed25519");
        signer.initSign(key); signer.update(message); return signer.sign();
    }
    private static void requireId(byte[] id) { if(id==null||id.length<1||id.length>255) throw new IllegalArgumentException("identity required"); }
    static byte[] raw(PublicKey key, byte[] prefix) throws GeneralSecurityException {
        byte[] encoded=key.getEncoded();
        if(encoded==null||encoded.length!=prefix.length+32||!Arrays.equals(encoded,0,prefix.length,prefix,0,prefix.length)) throw new GeneralSecurityException("unexpected public key encoding");
        return Arrays.copyOfRange(encoded,prefix.length,encoded.length);
    }
    static byte[] xRaw(PublicKey k) throws GeneralSecurityException { return raw(k,X25519_PREFIX); }
    static byte[] edRaw(PublicKey k) throws GeneralSecurityException { return raw(k,ED25519_PREFIX); }
    static PublicKey edPublic(byte[] raw) throws GeneralSecurityException { return key(raw,ED25519_PREFIX,"Ed25519"); }
    private static PublicKey key(byte[] raw, byte[] prefix,String algo) throws GeneralSecurityException {
        if(raw.length!=32) throw new GeneralSecurityException("invalid key length");
        return KeyFactory.getInstance(algo).generatePublic(new X509EncodedKeySpec(concat(prefix,raw)));
    }
    static byte[] shared(PrivateKey local, byte[] peer) throws GeneralSecurityException {
        KeyAgreement agreement=KeyAgreement.getInstance("X25519"); agreement.init(local); agreement.doPhase(key(peer,X25519_PREFIX,"X25519"),true);
        byte[] secret=agreement.generateSecret(); int nonzero=0; for(byte b:secret) nonzero|=b;
        if(nonzero==0) { Arrays.fill(secret,(byte)0); throw new GeneralSecurityException("invalid shared secret"); }
        return secret;
    }
    static byte[] derive(byte[] secret,String salt,String info) throws GeneralSecurityException {
        Mac mac=Mac.getInstance("HmacSHA512"); mac.init(new SecretKeySpec(ascii(salt),"HmacSHA512")); byte[] prk=mac.doFinal(secret);
        try { mac.init(new SecretKeySpec(prk,"HmacSHA512")); mac.update(ascii(info)); mac.update((byte)1); return Arrays.copyOf(mac.doFinal(),32); }
        finally { Arrays.fill(prk,(byte)0); }
    }
    static byte[] aead(boolean encrypt,byte[] key,byte[] nonce,byte[] data,byte[] aad) throws GeneralSecurityException {
        Cipher cipher=Cipher.getInstance("ChaCha20-Poly1305"); cipher.init(encrypt?Cipher.ENCRYPT_MODE:Cipher.DECRYPT_MODE,new SecretKeySpec(key,"ChaCha20"),new IvParameterSpec(nonce));
        cipher.updateAAD(aad); return cipher.doFinal(data);
    }
    static byte[] nonce(String label) { byte[] b=ascii(label); if(b.length!=8) throw new IllegalArgumentException("nonce label"); return concat(new byte[4],b); }
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    static byte[] concat(byte[]... parts) { ByteArrayOutputStream out=new ByteArrayOutputStream(); for(byte[] p:parts)out.write(p,0,p.length); return out.toByteArray(); }
    static byte[] tlv(Map<Integer,byte[]> fields) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        // State precedes other fields; avoid provider-dependent Map iteration order on the wire.
        var ordered=new java.util.ArrayList<>(fields.entrySet());
        ordered.sort(java.util.Comparator.comparingInt(e -> e.getKey()==STATE ? -1 : e.getKey()));
        for(var field:ordered) {
            int type=field.getKey(); byte[] value=field.getValue();
            if(type<0||type>=255||value.length>MAX_TLV) throw new IOException("invalid TLV field");
            int offset=0; do { int n=Math.min(255,value.length-offset); out.write(type);out.write(n);out.write(value,offset,n);offset+=n; }while(offset<value.length);
            if(out.size()>MAX_TLV) throw new IOException("TLV message too large");
        }
        return out.toByteArray();
    }
    static Map<Integer,byte[]> decode(byte[] bytes) throws IOException {
        if(bytes==null||bytes.length>MAX_TLV)throw new IOException("TLV message too large");
        Map<Integer,byte[]> fields=new LinkedHashMap<>(); int previous=-1,previousLength=0;
        for(int i=0;i<bytes.length;) {
            if(bytes.length-i<2) throw new IOException("truncated TLV header");
            int type=bytes[i++]&255,n=bytes[i++]&255;
            if(type==255||n>bytes.length-i)throw new IOException("invalid TLV field");
            byte[] chunk=Arrays.copyOfRange(bytes,i,i+n); i+=n;
            if(fields.containsKey(type)) {
                if(previous!=type||previousLength!=255||n==0)throw new IOException("duplicate TLV field");
                chunk=concat(fields.get(type),chunk);
            }
            fields.put(type,chunk);previous=type;previousLength=n;
        }
        return fields;
    }
    static byte[] required(Map<Integer,byte[]> map,int type,int min,int max) throws IOException {
        byte[] value=map.get(type);if(value==null||value.length<min||value.length>max)throw new IOException("missing/invalid pairing field");return value;
    }
    private static Map<Integer,byte[]> response(byte[] body,int expected) throws IOException {
        var map=decode(body);if(map.containsKey(ERROR)||required(map,STATE,1,1)[0]!=(byte)expected)throw new IOException("pairing rejected");return map;
    }
}
