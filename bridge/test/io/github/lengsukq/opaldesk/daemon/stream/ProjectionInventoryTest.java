package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources.VideoProfile;
import io.github.lengsukq.opaldesk.daemon.sink.EncoderInventory;
import io.github.lengsukq.opaldesk.extensions.moonlight.GameStreamStreamConfig.Limits;
import io.github.lengsukq.opaldesk.extensions.moonlight.SdpParser;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProjectionInventoryTest {
    @Test public void parserBoundsDoNotAdvertiseAnImpossibleCombination() {
        var caps = new ProjectionEncoderCapabilities((mime,w,h,fps,kbps) ->
                mime.equals(EncoderInventory.AVC) && ((w==1920 && h==1080 && fps<=120)
                        || (w==3840 && h==2160 && fps<=30)) && kbps<=40000);
        assertTrue(caps.available());
        assertEquals(3840, caps.maxWidth());
        assertEquals(30, caps.fpsAtMaxSize());
        assertEquals(120, caps.maxFps());
        assertTrue(caps.supports(new VideoProfile(1920,1080,120,30000,VideoProfile.H264)));
        assertFalse(caps.supports(new VideoProfile(3840,2160,120,30000,VideoProfile.H264)));
        assertFalse(caps.supports(new VideoProfile(1920,1080,60,41000,VideoProfile.H264)));
        assertFalse(caps.supports(new VideoProfile(1920,1080,60,30000,VideoProfile.AV1)));
    }

    @Test public void lowerResolutionHighRateIsNotClippedByDisplaySamples() {
        var hardware = new ProjectionEncoderCapabilities((mime,w,h,fps,kbps) ->
                mime.equals(EncoderInventory.AVC) && ((w == 1280 && h == 720 && fps <= 30)
                        || (w == 960 && h == 540 && fps <= 60)
                        || (w == 854 && h == 480 && fps <= 100)));
        var limits = Limits.negotiation(hardware.maxBitrateKbps(), hardware.hevc());
        assertEquals(30, hardware.fpsAtMaxSize());
        String request = "a=x-nv-video[0].clientViewportWd:960\r\n"
                + "a=x-nv-video[0].clientViewportHt:540\r\n"
                + "a=x-nv-video[0].maxFPS:60\r\n"
                + "a=x-nv-video[0].packetSize:1392\r\n"
                + "a=x-nv-vqos[0].bw.maximumBitrateKbps:15000\r\n"
                + "a=x-ss-general.encryptionEnabled:7\r\n";
        assertTrue(hardware.supports(SdpParser.parse(request, limits).profile()));
        String custom = request.replace(":960", ":854").replace(":540", ":480").replace(":60", ":100");
        assertTrue(hardware.supports(SdpParser.parse(custom, limits).profile()));
        assertFalse(hardware.supports(SdpParser.parse(request.replace(":60", ":90"), limits).profile()));
        assertThrows(IllegalArgumentException.class,
                () -> SdpParser.parse(request.replace(":60", ":121"), limits));
    }

    @Test public void noInvented1080p60OrImplicitCodecFallback() {
        var caps = new ProjectionEncoderCapabilities((mime,w,h,fps,kbps) ->
                mime.equals(EncoderInventory.AVC) && w==1280 && h==720 && fps==30);
        assertEquals(1280,caps.maxWidth());
        assertEquals(30,caps.maxFps());
        assertFalse(caps.hevc());
        assertFalse(caps.supports(new VideoProfile(1280,720,30,15000,VideoProfile.HEVC)));
        assertFalse(caps.supports(new VideoProfile(1280,720,30,90000,VideoProfile.H264)));
    }
}
