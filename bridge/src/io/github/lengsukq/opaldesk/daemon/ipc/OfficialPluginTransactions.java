package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginStatus;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id;
import io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge;
import io.github.lengsukq.opaldesk.daemon.stream.gamestream.GameStreamNativeLibrary;
import java.io.InputStream;
import java.util.EnumMap;

/** Helper authorization, FD bounds and signed-header matching stay in the Binder dispatcher.
 * Native restart, IPv6 disable-before-update and local lab restrictions remain host policy. */
final class OfficialPluginTransactions {
    private OfficialPluginTransactions() {}

    private static OfficialPluginStatus status(Id id) {
        return OfficialPluginRuntime.status(id,
                id == Id.MOONLIGHT && GameStreamNativeLibrary.requiresRestartForChange());
    }

    static void projection(int code, Parcel data, Parcel reply, OpalCastCompositorBridge remote) {
        ParcelFileDescriptor media = null, control = null, reader = null;
        try {
            Id id = Id.fromValue(data.readString());
            long version = data.readLong();
            if (id == null || id.connector == null || version <= 0 || remote == null)
                throw new IllegalArgumentException();
            if (code == BridgeProtocol.TX_PROJECTION_CONNECTOR) {
                byte[] bytes = OfficialPluginRuntime.exportConnector(id, version);
                var pipe = ParcelFileDescriptor.createPipe();
                reader = pipe[0];
                new Thread(() -> {
                    try (var out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                        out.write(bytes);
                    } catch (java.io.IOException ignored) {}
                }, "Projection-package").start();
                reply.writeInt(bytes.length);
                reply.writeFileDescriptor(reader.getFileDescriptor());
                return;
            }
            int width = data.readInt(), height = data.readInt(), fps = data.readInt();
            media = data.readFileDescriptor();
            control = data.readFileDescriptor();
            if (media != null && control != null && data.dataAvail() == 0
                    && isSocket(media)
                    && isSocket(control)
                    && remote.startProjection(id, version, width, height, fps, media, control)) {
                media = control = null;
                reply.writeInt(1);
                return;
            }
        } catch (Exception | LinkageError failure) {
            System.err.println("OPALDESK_PROJECTION_REJECTED " + failure.getClass().getSimpleName());
        } finally {
            close(media);
            close(control);
            close(reader);
        }
        reply.writeInt(0);
    }

    private static boolean isSocket(ParcelFileDescriptor fd) throws android.system.ErrnoException {
        return android.system.OsConstants.S_ISSOCK(android.system.Os.fstat(fd.getFileDescriptor()).st_mode);
    }

    private static void close(ParcelFileDescriptor fd) {
        if (fd != null) try { fd.close(); } catch (java.io.IOException ignored) {}
    }

    static void writeState(Parcel data, Parcel reply) {
        int bytes = data.dataAvail();
        if ((bytes == 4 || bytes == 8) && data.readInt() == OfficialPluginStatus.FORMAT) {
            boolean includeChannel = bytes == 8 && data.readInt() == OfficialPluginStatus.CHANNEL_CAPABILITY;
            var states = new EnumMap<Id, OfficialPluginStatus>(Id.class);
            for (Id id : Id.values()) states.put(id, status(id));
            reply.writeInt(OfficialPluginStatus.FORMAT);
            reply.writeByteArray(OfficialPluginStatus.encode(states, includeChannel));
            return;
        }
        // Previous Helper sends an empty request. Freeze this layout; add new IDs only to OPS1.
        var moon = status(Id.MOONLIGHT);
        var ipv6 = status(Id.IPV6);
        var lab = status(Id.CARPLAY);
        reply.writeInt(moon.supported ? 1 : 0);
        reply.writeLong(moon.version);
        reply.writeInt(moon.restartRequired ? 1 : 0);
        reply.writeInt(ipv6.supported ? 1 : 0);
        reply.writeLong(ipv6.version);
        reply.writeInt(moon.bundled ? 1 : 0);
        reply.writeInt(ipv6.bundled ? 1 : 0);
        reply.writeInt(lab.supported ? 1 : 0);
        reply.writeLong(lab.version);
    }

    static String install(String value, InputStream verifiedSource, OpalCastCompositorBridge remote) throws Exception {
        Id id = Id.fromValue(value);
        if (id == null) return "invalid_package";
        switch (id) {
            case MOONLIGHT: GameStreamNativeLibrary.installOfficial(verifiedSource); break;
            case IPV6:
                if (remote == null) return "invalid_package";
                remote.installPublicIpv6Plugin(verifiedSource);
                break;
            case ICCOA: case CARPLAY: case AIRPLAY: OfficialPluginRuntime.installProjection(id, verifiedSource); break;
            default: return "invalid_package";
        }
        return "";
    }

    static String uninstall(String value, OpalCastCompositorBridge remote) throws Exception {
        Id id = Id.fromValue(value);
        if (id == null) return "unavailable";
        switch (id) {
            case MOONLIGHT: GameStreamNativeLibrary.uninstallOfficial(); break;
            case IPV6:
                if (remote == null) return "unavailable";
                remote.uninstallPublicIpv6Plugin();
                break;
            case ICCOA: case CARPLAY: case AIRPLAY: OfficialPluginRuntime.uninstallProjection(id); break;
            default: return "unavailable";
        }
        return "";
    }
}
