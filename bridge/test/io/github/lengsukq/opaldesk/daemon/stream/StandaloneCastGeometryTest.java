package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil;
import org.junit.Test;

import static org.junit.Assert.*;

public class StandaloneCastGeometryTest {
    private static final StandaloneCastGeometry REQUESTED = new StandaloneCastGeometry(848, 1680, 280);
    private static final StandaloneCastGeometry EFFECTIVE = new StandaloneCastGeometry(1088, 2160, 359);

    private static OpalCastProtocol.ResizeConfig config(int w, int h, int dpi, int fps, int bitrate) {
        return new OpalCastProtocol.ResizeConfig(w, h, dpi, fps, bitrate,
                OpalCastProtocol.DISPLAY_MODE_UNCHANGED, 0xFF);
    }

    @Test public void fpsBitrateAndCodecRecoveryKeepAndroidGeometryUnlessExplicitlyChanged() {
        assertNull(StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 0, 3000, 0)));
        assertNull(StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 0, 0, 5000)));
        assertNull(StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 0, 6000, 8000)));
    }

    @Test public void dpiOnlyAndPartialUpdatesReuseReceiverDimensionsNotSupersampledPixels() {
        assertEquals(new StandaloneCastGeometry(848, 1680, 200),
                StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(0, 0, 200, 0, 0)));
        assertEquals(new StandaloneCastGeometry(800, 1680, 0),
                StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(800, 0, 0, 0, 0)));
        assertEquals(new StandaloneCastGeometry(912, 1520, 300),
                StandaloneCastGeometry.resizeRequest(REQUESTED, EFFECTIVE, config(912, 1520, 300, 0, 0)));
    }

    @Test public void lowResolutionRecoveryPreservesApproximateLogicalShortEdge() {
        assertSame(EFFECTIVE, EFFECTIVE.limitedForRecovery(2160));
        StandaloneCastGeometry recovery = EFFECTIVE.limitedForRecovery(1920);
        assertEquals(1920, recovery.height);
        assertEquals(0, recovery.width % 8);
        assertEquals(EFFECTIVE.width * 160f / EFFECTIVE.dpi, recovery.width * 160f / recovery.dpi, 1f);
    }

    @Test public void supersamplingPreservesActualLogicalReceiverWidthWithoutChangingAspect() {
        int[] spec = DisplayGeometryUtil.resolveStandaloneStreamSpec(848, 1680, 323, 1440, 3200, 560, 100);
        assertEquals(420f, spec[0] * 160f / spec[2], 3f);
        assertEquals(832f, spec[1] * 160f / spec[2], 5f);
    }

    @Test public void completeWireRangeIsHonoredAndZeroStillDelegatesToOldHostAuto() {
        int[] low = DisplayGeometryUtil.resolveStandaloneStreamSpec(2560, 1440, 106, 800, 1280, 160, 100);
        int[] high = DisplayGeometryUtil.resolveStandaloneStreamSpec(1080, 1920, 600, 1440, 3200, 560, 100);
        int[] scale = DisplayGeometryUtil.resolveStandaloneStreamSpec(1080, 1920, 320, 800, 1280, 160, 75);
        int[] legacy = DisplayGeometryUtil.resolveStandaloneStreamSpec(1080, 1920, 0, 800, 1280, 160, 100);
        assertEquals(106, low[2]);
        assertEquals(600, high[2]);
        assertEquals(240, scale[2]);
        assertEquals(DisplayGeometryUtil.computeStandaloneAppDpi(1080, 1920, 800, 1280, 160, 100), legacy[2]);
    }
}
