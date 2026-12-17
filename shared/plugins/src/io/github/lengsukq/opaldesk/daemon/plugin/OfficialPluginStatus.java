package io.github.lengsukq.opaldesk.daemon.plugin;

import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;

/** Keyed status, not an authority for activation. A newer host may report unknown IDs. */
public final class OfficialPluginStatus {
    public static final int FORMAT = 0x4f505301; // OPS1
    public static final int CHANNEL_CAPABILITY = 0x43484e31; // CHN1
    public static final int MAX_BYTES = 1024;
    private static final int MAX_ENTRIES = 16;
    public static final OfficialPluginStatus ABSENT = new OfficialPluginStatus(0, false, false, false);

    public final long version;
    public final boolean supported, bundled, restartRequired, beta;
    private static final int BETA_FLAG = 0x08;

    public OfficialPluginStatus(long version, boolean supported, boolean bundled, boolean restartRequired) {
        this(version, supported, bundled, restartRequired, false);
    }

    public OfficialPluginStatus(long version, boolean supported, boolean bundled, boolean restartRequired, boolean beta) {
        if (beta && (version <= 0 || bundled)) throw new IllegalArgumentException("Invalid installed beta status");
        if (version < -3 || version > 999999999L) throw new IllegalArgumentException("Invalid plugin version");
        this.version = version;
        this.supported = supported;
        this.bundled = bundled;
        this.restartRequired = restartRequired;
        this.beta = beta;
    }

    public static byte[] encode(Map<Id, OfficialPluginStatus> states) {
        return encode(states, true);
    }

    public static byte[] encode(Map<Id, OfficialPluginStatus> states, boolean includeChannel) {
        if (states.size() > MAX_ENTRIES) throw new IllegalArgumentException("Excessive plugin count");
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        try {
            out.writeByte(states.size());
            for (var item : states.entrySet()) {
                var state = item.getValue();
                out.writeUTF(item.getKey().value);
                out.writeByte((state.supported ? 1 : 0) | (state.bundled ? 2 : 0) | (state.restartRequired ? 4 : 0)
                        | (includeChannel && state.beta ? BETA_FLAG : 0));
                out.writeLong(state.version);
            }
        } catch (IOException impossible) { throw new AssertionError(impossible); }
        if (bytes.size() > MAX_BYTES) throw new IllegalArgumentException("Excessive plugin status");
        return bytes.toByteArray();
    }

    public static Map<Id, OfficialPluginStatus> decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length > MAX_BYTES) throw new IOException("Invalid plugin status size");
        var in = new DataInputStream(new ByteArrayInputStream(bytes));
        int count = in.readUnsignedByte();
        if (count > MAX_ENTRIES) throw new IOException("Excessive plugin count");
        var seen = new HashSet<String>();
        var states = new EnumMap<Id, OfficialPluginStatus>(Id.class);
        for (int i = 0; i < count; i++) {
            String key = in.readUTF();
            int flags = in.readUnsignedByte();
            long version = in.readLong();
            if (!key.matches("[a-z][a-z0-9]{0,31}") || !seen.add(key) || flags > 15
                    || ((flags & BETA_FLAG) != 0 && (version <= 0 || (flags & 2) != 0))
                    || version < -3 || version > 999999999L) throw new IOException("Invalid plugin status");
            Id id = Id.fromValue(key);
            if (id != null) states.put(id, new OfficialPluginStatus(version,
                    (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0, (flags & BETA_FLAG) != 0));
        }
        if (in.available() != 0) throw new IOException("Trailing plugin status data");
        return Collections.unmodifiableMap(states);
    }
}
