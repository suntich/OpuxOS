package io.github.lengsukq.opaldesk.daemon.util;

import org.junit.Test;
import static org.junit.Assert.*;

public class DeviceHardwareSamplerTest {
    @Test public void unitsAndMissingMetrics() {
        assertEquals(2800, DeviceHardwareSampler.khzToMhz(2800000));
        assertEquals(680, DeviceHardwareSampler.hzToMhz(680000000));
        assertEquals(-1, DeviceHardwareSampler.hzToMhz(-1));
        assertEquals(42.5, DeviceHardwareSampler.milliCelsius(42500), 0.01);
        assertTrue(Double.isNaN(DeviceHardwareSampler.milliCelsius(Long.MIN_VALUE)));
        assertTrue(Double.isNaN(DeviceHardwareSampler.milliCelsius(999999)));
    }
}
