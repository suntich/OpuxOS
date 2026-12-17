package io.github.lengsukq.opaldesk.daemon;

import io.github.lengsukq.opaldesk.daemon.stream.OpalCastProtocol;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.Assert.*;

public class OpalCastWireContractTest {
    @Test public void sharedFrameBytesEncodeAndDecodeExactly() throws Exception {
        Path fixture = Path.of("shared/opalcast/test-vectors/frames.tsv");
        if (!Files.isRegularFile(fixture)) fixture = Path.of("..").resolve(fixture);
        int count = 0;
        for (String line : Files.readAllLines(fixture)) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] v = line.split("\t");
            assertEquals(6, v.length);
            int type = OpalCastProtocol.class.getField("TYPE_" + v[0]).getInt(null);
            assertEquals(Integer.parseInt(v[1]), type);
            int flags = Integer.parseInt(v[2]);
            long timestamp = Long.parseLong(v[3]);
            byte[] payload = v[4].equals("-") ? new byte[0] : Base64.getDecoder().decode(v[4]);
            byte[] golden = Base64.getDecoder().decode(v[5]);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OpalCastProtocol.writeFrame(out, type, flags, timestamp, payload, 0, payload.length);
            assertArrayEquals(v[0], golden, out.toByteArray());
            ByteArrayInputStream input = new ByteArrayInputStream(golden);
            OpalCastProtocol.Frame frame = OpalCastProtocol.readFrame(input);
            assertNotNull(v[0], frame);
            assertEquals(type, frame.type);
            assertEquals(flags, frame.flags);
            assertEquals(timestamp, frame.timestampUs);
            assertArrayEquals(payload, frame.payload);
            assertNull(OpalCastProtocol.readFrame(input));
            ++count;
        }
        assertTrue(count > 0);
    }

    @Test public void rejectPartialFramesAndOversizeBeforeAllocation() throws Exception {
        byte[] bytes = new byte[OpalCastProtocol.HEADER_SIZE + 1];
        OpalCastProtocol.encodeHeader(bytes, 255, 255, 1, Long.MAX_VALUE);
        for (int n = 1; n < bytes.length; n++) {
            var truncated = new ByteArrayInputStream(bytes, 0, n);
            assertThrows(java.io.IOException.class, () -> OpalCastProtocol.readFrame(truncated));
        }
        var unknown = OpalCastProtocol.readFrame(new ByteArrayInputStream(bytes));
        assertEquals(255, unknown.type);
        assertEquals(255, unknown.flags);
        assertEquals(Long.MAX_VALUE, unknown.timestampUs);
        java.nio.ByteBuffer.wrap(bytes).putInt(6, OpalCastProtocol.MAX_PAYLOAD_LEN + 1);
        assertThrows(OpalCastProtocol.ProtocolException.class,
                () -> OpalCastProtocol.readFrame(new ByteArrayInputStream(bytes)));
    }
}
