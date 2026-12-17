package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

/** SRP-6a, 3072-bit group, SHA-512. Explicit user-supplied setup code only. */
final class AirPlaySrpClient implements AutoCloseable {
    static final BigInteger N=new BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74"+
            "020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F1437"+
            "4FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED"+
            "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF05"+
            "98DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB"+
            "9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B"+
            "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183"+
            "995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D04507A33A"+
            "85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7AB"+
            "F5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D8"+
            "7602733EC86A64521F2B18177B200CBBE117577A615D6C770988C0BAD946E208"+
            "E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",16);
    static final BigInteger G=BigInteger.valueOf(5);
    static final byte[] USER=AirPlayPairVerify.ascii("Pair-Setup");
    static final int SIZE=384;
    private final byte[] publicA, proof, key;
    private boolean authenticated, closed;

    AirPlaySrpClient(byte[] salt, byte[] publicB, char[] code) throws GeneralSecurityException {
        if(salt==null||salt.length<16||salt.length>64||publicB==null||publicB.length<1||publicB.length>SIZE
                ||code==null||code.length<4||code.length>16)throw new GeneralSecurityException("invalid setup parameters");
        byte[] password=new byte[code.length];
        try {
            for(int i=0;i<code.length;i++) { if(code[i]<'0'||code[i]>'9')throw new GeneralSecurityException("invalid setup code"); password[i]=(byte)code[i]; }
            BigInteger b=integer(publicB); if(b.signum()==0||b.compareTo(N)>=0)throw new GeneralSecurityException("invalid SRP public key");
            BigInteger k=integer(hash(pad(N),pad(G)));
            BigInteger x=integer(hash(salt,hash(USER,new byte[]{':'},password)));
            BigInteger base=b.subtract(k.multiply(G.modPow(x,N))).mod(N);
            if(base.signum()==0)throw new GeneralSecurityException("invalid SRP base");
            SecureRandom random=new SecureRandom(); BigInteger a;
            do {a=new BigInteger(256,random);}while(a.signum()==0);
            publicA=pad(G.modPow(a,N));
            BigInteger u=integer(hash(publicA,pad(b))); if(u.signum()==0)throw new GeneralSecurityException("invalid SRP scrambling value");
            BigInteger secret=base.modPow(a.add(u.multiply(x)),N);if(secret.signum()==0)throw new GeneralSecurityException("invalid SRP shared secret");
            key=hash(unsigned(secret));
            byte[] h=hash(unsigned(N)), g=hash(unsigned(G));for(int i=0;i<h.length;i++)h[i]^=g[i];
            proof=hash(h,hash(USER),salt,publicA,pad(b),key);
        } finally {Arrays.fill(password,(byte)0);}
    }
    byte[] publicA(){return publicA.clone();}
    byte[] proof(){return proof.clone();}
    byte[] verify(byte[] serverProof)throws GeneralSecurityException {
        if(closed||authenticated||serverProof==null||!MessageDigest.isEqual(hash(publicA,proof,key),serverProof)){
            close();throw new GeneralSecurityException("SRP server proof rejected");
        }
        authenticated=true;return key.clone();
    }
    @Override public void close(){closed=true;Arrays.fill(key,(byte)0);Arrays.fill(proof,(byte)0);}
    static BigInteger integer(byte[] b){return new BigInteger(1,b);}
    static byte[] unsigned(BigInteger b){byte[] out=b.toByteArray();return out.length>1&&out[0]==0?Arrays.copyOfRange(out,1,out.length):out;}
    static byte[] pad(BigInteger b){byte[] raw=unsigned(b);if(raw.length>SIZE)throw new IllegalArgumentException("SRP integer oversized");byte[] out=new byte[SIZE];System.arraycopy(raw,0,out,SIZE-raw.length,raw.length);return out;}
    static byte[] hash(byte[]... values)throws GeneralSecurityException{MessageDigest digest=MessageDigest.getInstance("SHA-512");for(byte[] v:values)digest.update(v);return digest.digest();}
}
