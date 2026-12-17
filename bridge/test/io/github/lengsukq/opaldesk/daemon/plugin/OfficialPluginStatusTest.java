package io.github.lengsukq.opaldesk.daemon.plugin;

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import org.junit.Test;
import static org.junit.Assert.*;

public class OfficialPluginStatusTest {
    private static byte[] frame(String... keys) throws Exception {
        var buf = new ByteArrayOutputStream();
        var out = new DataOutputStream(buf);
        out.writeByte(keys.length);
        for (String key : keys) {
            out.writeUTF(key);
            out.writeByte(1);
            out.writeLong(123);
        }
        return buf.toByteArray();
    }

    @Test public void identityNotPositionAndNegativeStatusSurvives() throws Exception {
        var input = new LinkedHashMap<Id, OfficialPluginStatus>();
        input.put(Id.CARPLAY, new OfficialPluginStatus(-2, true, false, false));
        input.put(Id.MOONLIGHT, new OfficialPluginStatus(42, true, true, true));
        var states = OfficialPluginStatus.decode(OfficialPluginStatus.encode(input));
        assertEquals(-2, states.get(Id.CARPLAY).version);
        assertFalse(states.get(Id.CARPLAY).bundled);
        assertTrue(states.get(Id.MOONLIGHT).restartRequired);
        assertEquals(42, states.get(Id.MOONLIGHT).version);
        assertNull(states.get(Id.IPV6));
        assertEquals(123, OfficialPluginStatus.decode(frame("future", "ipv6")).get(Id.IPV6).version);
    }

    @Test public void rejectMalformedOrAmbiguousStatus() throws Exception {
        byte[] ok = frame("ipv6");
        byte[] flags = ok.clone();
        flags[flags.length - 9] = 16;
        byte[] bundledBeta = ok.clone();
        bundledBeta[bundledBeta.length - 9] = 11;
        byte[] absentBeta = ok.clone();
        absentBeta[absentBeta.length - 9] = 9;
        absentBeta[absentBeta.length - 1] = 0;
        byte[] invalidVersion = ok.clone();
        invalidVersion[invalidVersion.length - 8] = 100;
        for (byte[] bad : new byte[][] {null, new byte[0], new byte[]{17},
                new byte[OfficialPluginStatus.MAX_BYTES + 1], frame("ipv6", "ipv6"),
                frame("../other"), frame("future", "future"), flags, bundledBeta, absentBeta, invalidVersion,
                Arrays.copyOf(ok, ok.length - 1), Arrays.copyOf(ok, ok.length + 1)}) {
            try {
                OfficialPluginStatus.decode(bad);
                fail("Malformed status accepted");
            } catch (IOException expected) { /* reject whole snapshot */ }
        }
    }

    @Test public void installedBetaUsesPreviouslyUnusedBitWithoutChangingRecordLength() throws Exception {
        byte[] legacy = frame("ipv6");
        var beta = new OfficialPluginStatus(123, true, false, false, true);
        byte[] signedChannelStatus = OfficialPluginStatus.encode(java.util.Map.of(Id.IPV6, beta));
        assertEquals(legacy.length, signedChannelStatus.length);
        assertEquals(legacy[legacy.length - 9] | 8, signedChannelStatus[signedChannelStatus.length - 9]);
        assertTrue(OfficialPluginStatus.decode(signedChannelStatus).get(Id.IPV6).beta);
        assertFalse(OfficialPluginStatus.decode(legacy).get(Id.IPV6).beta);
        assertArrayEquals(legacy, OfficialPluginStatus.encode(java.util.Map.of(Id.IPV6, beta), false));
    }

    @Test public void localOnlyStaysOutsideNormalPolicy() {
        assertTrue(Id.CARPLAY.localOnly);
        assertFalse(Id.IPV6.localOnly);
        assertFalse(Id.MOONLIGHT.localOnly);
        assertFalse(OfficialPluginVerifier.supportsApi(Id.CARPLAY, 1));
        assertTrue(OfficialPluginVerifier.supportsApi(Id.MOONLIGHT, 4));
        assertFalse(OfficialPluginVerifier.supportsApi(Id.IPV6, 2));
        assertNull(Id.CARPLAY.nativeLibrary);
        assertEquals(256 * 1024, Id.IPV6.maxDownloadBytes);
    }
}
