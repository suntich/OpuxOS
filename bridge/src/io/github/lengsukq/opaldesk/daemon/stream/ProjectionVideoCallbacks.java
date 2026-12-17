package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.VideoCodec;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import io.github.lengsukq.opaldesk.daemon.sink.RemoteStreamSink;
import java.util.Objects;
import java.util.function.Consumer;

/** Shared encoder callback boundary for built-in and independently loaded projection protocols.
 * Configuration mapping happens only on format changes. Frames keep the original pooled buffer,
 * valid byte count, timestamp and release callback. */
final class ProjectionVideoCallbacks {
    private ProjectionVideoCallbacks(){}
    static int profileCodec(VideoCodec codec){
        switch(codec){
            case H264:return ProjectionResources.VideoProfile.H264;
            case HEVC:return ProjectionResources.VideoProfile.HEVC;
            case AV1:return ProjectionResources.VideoProfile.AV1;
            default:throw new IllegalArgumentException("Unsupported encoder format");
        }
    }
    static int codecToWire(int codec){
        switch(codec){
            case ProjectionResources.VideoProfile.H264:return OpalCastProtocol.VIDEO_CODEC_H264;
            case ProjectionResources.VideoProfile.HEVC:return OpalCastProtocol.VIDEO_CODEC_HEVC;
            case ProjectionResources.VideoProfile.AV1:return OpalCastProtocol.VIDEO_CODEC_AV1;
            default:throw new IllegalArgumentException("Unsupported projection codec");
        }
    }
    static OpalCastProtocol.VideoConfig wireFormat(ProjectionResources.VideoFormat cfg){
        return new OpalCastProtocol.VideoConfig(codecToWire(cfg.codec),cfg.width,cfg.height,cfg.dpi,cfg.rotation,cfg.fpsX100,cfg.displayMode,cfg.csdAnnexB);
    }
    static int flags(boolean key,boolean inline){
        return (key?OpalCastProtocol.FLAG_VIDEO_KEYFRAME:0)|(inline?OpalCastProtocol.FLAG_VIDEO_CONFIG_INLINE:0);
    }
    static RemoteStreamSink.FrameListener adapt(ProjectionResources.VideoListener listener){
        Objects.requireNonNull(listener);
        return new RemoteStreamSink.FrameListener(){
            public void onVideoConfig(VideoCodec codec, int width, int height, int dpi, int rotation,
                    int fpsX100, int displayMode, byte[] csd, long ts) {
                listener.onVideoConfig(new ProjectionResources.VideoFormat(profileCodec(codec),
                        width, height, dpi, rotation, fpsX100, displayMode, csd), ts);
            }
            public void onVideoFrame(byte[] data, int length, boolean key, boolean inline,
                    long ts, Consumer<byte[]> release) {
                listener.onVideoFrame(data, length, key, inline, ts, release);
            }
            public void onEncoderError(String reason){listener.onEncoderError(reason);}
            public void onEncoderRuntimeError(String reason){listener.onEncoderRuntimeError(reason);}
            public void onFirstVideoFrame(){listener.onFirstVideoFrame();}
        };
    }
}
