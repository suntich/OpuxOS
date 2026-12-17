package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Bounded RTSP control/event message framing, independent of transport encryption and pairing. */
public final class RtspMessageReader {
    private static final int MAX_HEADER=16*1024, MAX_BODY=1024*1024;
    public record Message(String firstLine, Map<String,String> headers, byte[] body) {
        public Message { headers=Map.copyOf(headers); body=body.clone(); }
        @Override public byte[] body() { return body.clone(); }
    }

    /** Supply a buffered (or decrypted) stream and set deadlines in the transport layer. */
    public Message read(InputStream in) throws IOException {
        ByteArrayOutputStream head=new ByteArrayOutputStream(512); int suffix=0;
        while (true) {
            int b=in.read(); if(b<0) throw new EOFException("truncated RTSP header");
            head.write(b); suffix=(suffix<<8)|b;
            if (head.size()>MAX_HEADER+4) throw new IOException("RTSP header too large");
            if (suffix==0x0d0a0d0a) break;
        }
        byte[] bytes=head.toByteArray();
        String[] lines=new String(bytes,0,bytes.length-4,StandardCharsets.ISO_8859_1).split("\r\n",-1);
        if (lines.length==0 || lines[0].isBlank() || !printable(lines[0])) throw new IOException("invalid RTSP start line");
        Map<String,String> headers=new LinkedHashMap<>(); int bodySize=0;
        for(int i=1;i<lines.length;i++) {
            String line=lines[i]; int colon=line.indexOf(':');
            if(colon<=0) throw new IOException("invalid RTSP header");
            String key=line.substring(0,colon).toLowerCase(Locale.ROOT);
            if(!key.matches("[a-z0-9!#$%&'*+.^_`|~-]+")) throw new IOException("invalid header name");
            String raw=line.substring(colon+1);
            if(!printable(raw)) throw new IOException("invalid header value");
            String value=raw.trim();
            if(key.equals("transfer-encoding")) throw new IOException("unsupported transfer encoding");
            if(key.equals("content-length")) {
                if(!value.matches("[0-9]{1,10}")) throw new IOException("invalid content length");
                long n=Long.parseLong(value); if(n>MAX_BODY) throw new IOException("RTSP body too large");
                if(headers.containsKey(key)&&n!=bodySize) throw new IOException("conflicting content length");
                bodySize=(int)n;
            } else if(headers.containsKey(key)) throw new IOException("duplicate RTSP header");
            headers.put(key,value);
        }
        byte[] body=new byte[bodySize]; int offset=0;
        while(offset<bodySize) {
            int n=in.read(body,offset,bodySize-offset);
            if(n<0) throw new EOFException("truncated RTSP body");
            if(n==0) throw new IOException("stream made no progress");
            offset+=n;
        }
        return new Message(lines[0],headers,body);
    }
    private static boolean printable(String value) {
        return value.chars().allMatch(c -> c=='\t'||(c>=32&&c!=127));
    }
}
