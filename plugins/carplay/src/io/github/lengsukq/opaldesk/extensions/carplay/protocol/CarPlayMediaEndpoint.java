package io.github.lengsukq.opaldesk.extensions.carplay.protocol;

import java.util.List;

/** CarPlay-internal media adapter. The host alone admits an authenticated, authorized projection.
 * Callbacks borrow arrays only until return and must not block on network I/O.
 */
public interface CarPlayMediaEndpoint extends AutoCloseable {
    interface Sink {
        boolean video(byte[] annexB, int length, boolean keyFrame, long timestampUs, byte[] csdAnnexB);
        boolean pcm(byte[] samples, int length);
        void ended();
    }
    final class Profile {
        private final int width,height,fps,bitrateKbps;
        public Profile(int width,int height,int fps,int bitrateKbps) {
            if(width<320 || height<240 || width>4096 || height>4096 || (width&1)!=0 || (height&1)!=0
                || (long)width*height>1920L*1080L || fps<1 || fps>30 || bitrateKbps<500 || bitrateKbps>12000)
                throw new IllegalArgumentException("unsupported CarPlay encoder profile");
            this.width=width;this.height=height;this.fps=fps;this.bitrateKbps=bitrateKbps;
        }
        public int width(){return width;} public int height(){return height;}
        public int fps(){return fps;} public int bitrateKbps(){return bitrateKbps;}
    }
    /** Full snapshot of active touchscreen contacts; normalized coordinates, stable slot IDs 0..1. */
    final class Contact {
        private final int slot;private final float x,y;
        public Contact(int slot,float x,float y) {
            if(slot<0||slot>1||!Float.isFinite(x)||!Float.isFinite(y)||x<0||x>1||y<0||y>1)
                throw new IllegalArgumentException("invalid touch contact");
            this.slot=slot;this.x=x;this.y=y;
        }
        public int slot(){return slot;}public float x(){return x;}public float y(){return y;}
        @Override public boolean equals(Object o){if(!(o instanceof Contact))return false;Contact c=(Contact)o;return slot==c.slot&&Float.compare(x,c.x)==0&&Float.compare(y,c.y)==0;}
        @Override public int hashCode(){return java.util.Objects.hash(slot,x,y);}
    }
    boolean prepare(Profile profile,Sink sink);
    /** Start delivery after media negotiation; no early encoder callback escapes. */
    boolean activate();
    /** Host restricts capture to its approved app UIDs; format is 48k stereo s16le only. */
    boolean startPcm();
    boolean requestIdr();
    boolean touch(List<Contact> contacts);
    void cancelTouch();
    @Override void close();
}
