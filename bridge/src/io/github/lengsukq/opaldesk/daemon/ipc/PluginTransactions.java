package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;
import android.os.RemoteException;

final class PluginTransactions {
    private PluginTransactions() {}

    static boolean dispatch(BridgeBinderService self, int code, Parcel data, Parcel reply) throws RemoteException {
        switch (code) {
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_SETTINGS: {
                String id = data.readString();
                long version = data.readLong();
                try {
                    var snapshot = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.settingsSnapshot(id, version);
                    var settings = snapshot.schema;
                    var values = snapshot.values;
                    if (reply != null) {
                        reply.writeInt(settings.options.size());
                        for (var option : settings.options) {
                            reply.writeString(option.id);
                            reply.writeString(option.kind.name());
                            reply.writeString(option.titleZh);
                            reply.writeString(option.titleEn);
                            reply.writeString(option.descriptionZh);
                            reply.writeString(option.descriptionEn);
                            reply.writeString(values.getOrDefault(option.id, ""));
                            reply.writeInt(option.min);
                            reply.writeInt(option.max);
                            reply.writeInt(option.step);
                            reply.writeInt(option.choices.size());
                            for (var choice : option.choices) {
                                reply.writeString(choice.value);
                                reply.writeString(choice.titleZh);
                                reply.writeString(choice.titleEn);
                            }
                        }
                    }
                } catch (Exception | LinkageError e) { if (reply != null) reply.writeInt(-1); }
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_SETTING_CHANGE: {
                String id = data.readString();
                long version = data.readLong();
                String option = data.readString();
                String value = data.readString();
                String result = "invalid_setting";
                try {
                    if (id != null && option != null && value != null && value.length() <= 256) {
                        io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.changeSetting(id, version, option, value);
                        result = "";
                    }
                } catch (Exception | LinkageError e) { System.err.println("OPALDESK_PLUGIN_SETTING_REJECTED " + e.getClass().getSimpleName()); }
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_EXPORT_IPV6: {
                byte[] bytes = null;
                try {
                    if (data.dataAvail() == 8)
                        bytes = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.exportIpv6(data.readLong());
                } catch (Exception | LinkageError ignored) {}
                if (reply != null) reply.writeByteArray(bytes);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_VERIFY_MANIFEST: {
                long version = -1;
                try {
                    String id = data.readString();
                    if (data.dataAvail() <= 2052) {
                        byte[] header = data.createByteArray();
                        version = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.verifyReleaseManifest(id, header);
                    }
                } catch (Exception e) {
                    System.err.println("OPALDESK_PLUGIN_MANIFEST_REJECTED " + e.getClass().getSimpleName());
                }
                if (reply != null) reply.writeLong(version);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_STATE: {
                if (reply != null) OfficialPluginTransactions.writeState(data, reply);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_INSTALL: {
                String result = "invalid_package";
                String pluginId = data.readString();
                byte[] expectedHeader = data.createByteArray();
                long maximumBytes = io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.maxPackageBytes(pluginId);
                // Only the already authenticated helper may submit a bounded, read-only regular file.
                try (android.os.ParcelFileDescriptor descriptor = data.readFileDescriptor()) {
                    if (descriptor != null) {
                        java.io.FileDescriptor fd = descriptor.getFileDescriptor();
                        android.system.StructStat stat = android.system.Os.fstat(fd);
                        int mode = android.system.Os.fcntlInt(fd, android.system.OsConstants.F_GETFL, 0);
                        if (android.system.OsConstants.S_ISREG(stat.st_mode)
                                && (mode & android.system.OsConstants.O_ACCMODE) == android.system.OsConstants.O_RDONLY
                                && stat.st_size > 0 && stat.st_size <= maximumBytes) {
                            android.system.Os.lseek(fd, 0, android.system.OsConstants.SEEK_SET);
                            try (java.io.InputStream input = new android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
                                io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginRuntime.verifyReleaseManifest(pluginId, expectedHeader);
                                byte[] actualHeader = io.github.lengsukq.opaldesk.daemon.util.BoundedInput.readUpTo(input, expectedHeader.length);
                                if (!java.security.MessageDigest.isEqual(expectedHeader, actualHeader)) {
                                    if (reply != null) reply.writeString("release_changed");
                                    return true;
                                }
                                java.io.InputStream verifiedSource = new java.io.SequenceInputStream(
                                        new java.io.ByteArrayInputStream(actualHeader), input);
                                result = OfficialPluginTransactions.install(pluginId, verifiedSource, self.remoteBridge);
                            }
                        }
                    }
                } catch (IllegalStateException e) { result = "disable_required".equals(e.getMessage()) ? "disable_required" : "restart_required"; }
                catch (Exception e) { System.err.println("OPALDESK_PLUGIN_INSTALL_REJECTED " + e.getClass().getSimpleName()); }
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_OFFICIAL_PLUGIN_UNINSTALL: {
                String result = "unavailable";
                String pluginId = data.readString();
                try {
                    result = OfficialPluginTransactions.uninstall(pluginId, self.remoteBridge);
                } catch (IllegalStateException e) { result = "restart_required"; }
                catch (Exception e) { System.err.println("OPALDESK_PLUGIN_REMOVE_FAILED " + e.getClass().getSimpleName()); }
                if (reply != null) reply.writeString(result);
                return true;
            }
            case BridgeProtocol.TX_GET_GAMESTREAM_STATE: {
                if (reply != null) reply.writeString(self.remoteBridge == null ? "{}" : self.remoteBridge.gameStreamStateJson());
                return true;
            }
            case BridgeProtocol.TX_GAMESTREAM_COMMAND: {
                int op = data.readInt();
                String id = data.readString();
                String pin = data.readString();
                String result = self.remoteBridge == null ? "unavailable" : self.remoteBridge.gameStreamCommand(op, id, pin);
                if (reply != null) reply.writeString(result);
                return true;
            }
            default:
                throw new IllegalArgumentException("Unhandled transaction " + code);
        }
    }

}
