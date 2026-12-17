package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.sink.VideoCodec;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionVideoCallbacksTest {
    @Test public void codecMetadataAndPooledFramesRoundTripWithoutCopy() {
        for (VideoCodec codec : VideoCodec.values()) {
            int wireCodec = codec == VideoCodec.H264 ? OpalCastProtocol.VIDEO_CODEC_H264
                    : codec == VideoCodec.HEVC ? OpalCastProtocol.VIDEO_CODEC_HEVC : OpalCastProtocol.VIDEO_CODEC_AV1;
            byte[] csd={1,2,3},buffer=new byte[128];
            var original=new OpalCastProtocol.VideoConfig(wireCodec,1920,1080,240,1,5994,1,csd);
            var released=new AtomicInteger();var configs=new AtomicInteger();var frames=new AtomicInteger();
            Consumer<byte[]> release=data->{assertSame(buffer,data);released.incrementAndGet();};
            var adapter=ProjectionVideoCallbacks.adapt(new ProjectionResources.VideoListener(){
                public void onVideoConfig(ProjectionResources.VideoFormat format,long pts){
                    assertEquals(99,pts);assertSame(csd,format.csdAnnexB);
                    assertArrayEquals(OpalCastProtocol.encodeVideoConfig(original),
                            OpalCastProtocol.encodeVideoConfig(ProjectionVideoCallbacks.wireFormat(format)));
                    configs.incrementAndGet();
                }
                public void onVideoFrame(byte[] data,int length,boolean key,boolean inline,long pts,Consumer<byte[]> done){
                    assertSame(buffer,data);assertEquals(23,length);assertEquals(100,pts);
                    assertTrue(key);assertTrue(inline);assertSame(release,done);
                    assertEquals(3,ProjectionVideoCallbacks.flags(key,inline));done.accept(data);frames.incrementAndGet();
                }
                public void onEncoderError(String reason){fail(reason);}
            });
            adapter.onVideoConfig(codec,1920,1080,240,1,5994,1,csd,99);
            adapter.onVideoFrame(buffer,23,true,true,100,release);
            assertEquals(1,configs.get());assertEquals(1,frames.get());assertEquals(1,released.get());
        }
    }
    @Test public void rejectUnknownCodecInsteadOfSilentlyReportingHevc(){
        assertThrows(IllegalArgumentException.class,()->ProjectionVideoCallbacks.codecToWire(99));
    }
}
