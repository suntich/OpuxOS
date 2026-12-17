package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import android.view.InputEvent;
import android.view.MotionEvent;
import java.util.Collection;
import java.util.function.Consumer;

/** Host-issued exclusive projection capability. Protocol implementations own negotiation,
 * packetization, network transport and input decoding. Existing frame callbacks preserve buffer ownership.
 * No protocol identifier, packet size, encryption or FEC settings enter this interface. */
public interface ProjectionResources extends AutoCloseable {
    final class VideoProfile {
        public static final int H264=0, HEVC=1, AV1=2;
        public final int width,height,fps,bitrateKbps,codec;
        public VideoProfile(int width,int height,int fps,int bitrateKbps,int codec){
            if(width<320||width>4096||height<240||height>4096||(width&1)!=0||(height&1)!=0||fps<1||fps>120
                    ||bitrateKbps<500||bitrateKbps>100000||codec<0||codec>AV1)throw new IllegalArgumentException("Invalid projection video profile");
            this.width=width;this.height=height;this.fps=fps;this.bitrateKbps=bitrateKbps;this.codec=codec;
        }
    }
    class Geometry {
        public final int displayId,width,height,dpi,fps;
        public Geometry(int displayId,int width,int height,int dpi,int fps){this.displayId=displayId;this.width=width;this.height=height;this.dpi=dpi;this.fps=fps;}
    }
    interface PcmCapture {
        boolean start(boolean splitByUid,Collection<Integer> uids);
        boolean isActive();
        boolean isSplitPolicyActive();
        void updateTargetUids(Collection<Integer> uids);
        void stop();
    }
    /**
     * Optional for generic connectors, required by Moonlight API 4. Only the host
     * owns and refreshes UID grants; the plugin starts capture with startGranted().
     */
    interface RoutedPcmCapture extends PcmCapture {
        boolean startGranted();
    }
    interface PcmListener {
        void onPcm(byte[] pcm,int length);
        void onAudioStateChanged(boolean active);
        default void onCaptureTimestamp(long framePosition,long nanoTime) {}
    }
    final class VideoFormat {
        public final int codec,width,height,dpi,rotation,fpsX100,displayMode;
        public final byte[] csdAnnexB;
        public VideoFormat(int codec,int width,int height,byte[] csdAnnexB){this(codec,width,height,0,0,0,0,csdAnnexB);}
        public VideoFormat(int codec,int width,int height,int dpi,int rotation,int fpsX100,int displayMode,byte[] csdAnnexB){
            this.codec=codec;this.width=width;this.height=height;this.dpi=dpi;this.rotation=rotation;this.fpsX100=fpsX100;
            this.displayMode=displayMode;this.csdAnnexB=csdAnnexB;
        }
    }
    interface VideoListener {
        void onVideoConfig(VideoFormat config,long timestampUs);
        /** Use only [0, length). Return the original buffer exactly once via a non-null release callback,
         * including on rejection, send failure and shutdown. A null callback requires no return. */
        void onVideoFrame(byte[] data,int length,boolean keyFrame,boolean configInline,long timestampUs,Consumer<byte[]> release);
        void onEncoderError(String reason);
        default void onEncoderRuntimeError(String reason){onEncoderError(reason);}
        default void onFirstVideoFrame(){}
    }
    boolean prepare(VideoProfile profile,VideoListener listener);
    Geometry geometry();
    boolean isReady();
    int displayId(); int width(); int height();
    int currentBitrate(); void reduceBitrate(); void recoverBitrate(); void requestIdr();
    PcmCapture createPcmCapture(PcmListener listener);
    boolean injectInput(InputEvent event);
    boolean injectMotion(MotionEvent event);
    boolean injectKey(int action,int keyCode,int metaState,boolean held);
    boolean injectKey(int action,int keyCode,int metaState,boolean held,int repeat);
    boolean commitText(String text);
    @Override void close();
}
