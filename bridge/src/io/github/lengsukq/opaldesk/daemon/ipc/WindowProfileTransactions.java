package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.Parcel;

import io.github.lengsukq.opaldesk.daemon.config.DaemonConfig;
import io.github.lengsukq.opaldesk.daemon.config.WindowProfileStore;
import io.github.lengsukq.opaldesk.daemon.compositor.CompositorEngine;

/** Window profile persistence and the matching compositor reapply, after Binder admission. */
final class WindowProfileTransactions {
    private final DaemonConfig config;
    private final CompositorEngine compositor;

    WindowProfileTransactions(DaemonConfig config, CompositorEngine compositor) {
        this.config = config;
        this.compositor = compositor;
    }

    boolean dispatch(int code, Parcel data, Parcel reply) {
        switch (code) {
            case BridgeProtocol.TX_SET_ADVANCED_DPI_CONFIG: {
                int globalCustomDpi = data.readInt();
                boolean replaceAppDpis = data.readInt() != 0;
                String appDpisRaw = data.readString();
                config.setGlobalCustomDpi(globalCustomDpi);
                if (replaceAppDpis) {
                    config.replaceAllAppCustomDpis(WindowProfileStore.parseAppDpisPayload(appDpisRaw));
                }
                compositor.reapplyWindowDpiScale();
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_APP_RENDER_RESOLUTION: {
                int[] spec = config.getAppRenderResolution(data.readString());
                if (reply != null) { reply.writeInt(spec == null ? 0 : spec[0]); reply.writeInt(spec == null ? 0 : spec[1]); }
                return true;
            }
            case BridgeProtocol.TX_SET_APP_RENDER_RESOLUTION: {
                String pkg = data.readString();
                boolean ok = config.setAppRenderResolution(pkg, data.readInt(), data.readInt());
                if (ok) compositor.reapplyAppDpi(pkg);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_SET_APP_CUSTOM_DPI: {
                String pkg = data.readString();
                int customDpi = data.readInt();
                config.setAppCustomDpi(pkg, customDpi);
                compositor.reapplyAppDpi(pkg);
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SYNC_APP_WINDOW_BOUNDS: {
                String boundsRaw = data.readString();
                config.mergeWindowBounds(WindowProfileStore.parseAppBoundsPayload(boundsRaw));
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_GET_ADVANCED_CONFIG_STATE: {
                if (reply != null) reply.writeString(config.toAdvancedStateJson());
                return true;
            }
            default:
                return false;
        }
    }
}
