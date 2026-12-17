package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** Authenticated AirPlay control records. Use fresh directional keys per verified connection. */
public final class AirPlayControlRecords {
    private AirPlayControlRecords() {}
    private static final int WRITE_LIMIT=1024, READ_LIMIT=1422, TAG=16;
    private static byte[] nonce(long counter) {
        byte[] n=new byte[12];for(int i=0;i<8;i++)n[4+i]=(byte)(counter >>> (8*i));return n;
    }
    private static byte[] copyKey(byte[] key) {
        if(key==null||key.length!=32)throw new IllegalArgumentException("invalid control key");return key.clone();
    }
    /** One writer per direction. Failure makes this instance unusable; close the connection. */
    public static final class Writer implements AutoCloseable {
        private final byte[] key; private long counter; private boolean closed;
        public Writer(byte[] key){this.key=copyKey(key);}
        public synchronized void write(OutputStream stream,byte[] plaintext)throws IOException {
            if(closed)throw new IOException("control writer closed");
            try {
                for(int offset=0;offset<plaintext.length;) {
                    if(counter==Long.MAX_VALUE)throw new IOException("control nonce exhausted");
                    int size=Math.min(WRITE_LIMIT,plaintext.length-offset);
                    byte[] header={(byte)size,(byte)(size>>>8)};
                    byte[] box=AirPlayPairVerify.aead(true,key,nonce(counter++),Arrays.copyOfRange(plaintext,offset,offset+size),header);
                    stream.write(header);stream.write(box);offset+=size;
                }
                stream.flush();
            }catch(GeneralSecurityException|IOException|RuntimeException e){close();throw new IOException("control write failed",e);}
        }
        @Override public synchronized void close(){closed=true;Arrays.fill(key,(byte)0);}
    }
    /** Reads exactly one record; EOF at a record boundary returns null. */
    public static final class Reader implements AutoCloseable {
        private final byte[] key; private long counter;private boolean closed;
        public Reader(byte[] key){this.key=copyKey(key);}
        public synchronized byte[] read(InputStream stream)throws IOException {
            if(closed)throw new IOException("control reader closed");
            try {
                int a=stream.read();if(a<0){close();return null;}
                int b=stream.read();if(b<0)throw new EOFException("truncated control header");
                int length=a|(b<<8);if(length<1||length>READ_LIMIT||counter==Long.MAX_VALUE)throw new IOException("invalid control record length/counter");
                byte[] box=new byte[length+TAG];int off=0;
                while(off<box.length){int n=stream.read(box,off,box.length-off);if(n<=0)throw new EOFException("truncated control record");off+=n;}
                byte[] plaintext=AirPlayPairVerify.aead(false,key,nonce(counter++),box,new byte[]{(byte)a,(byte)b});
                return plaintext;
            }catch(GeneralSecurityException|IOException|RuntimeException e){close();throw new IOException("control read failed",e);}
        }
        @Override public synchronized void close(){closed=true;Arrays.fill(key,(byte)0);}
    }
}
