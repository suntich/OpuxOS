package io.github.lengsukq.opaldesk.daemon.ipc;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import io.github.lengsukq.opaldesk.daemon.platform.HotspotController;
import io.github.lengsukq.opaldesk.daemon.stream.OpalCastCompositorBridge;
import io.github.lengsukq.opaldesk.daemon.stream.RemoteStreamServer;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Helper-only companion operations. One instance and one USB death owner per Binder. */
final class PeerControlTransactions {
    private static final long HOTSPOT_IPC_TIMEOUT_MS = 8_000L;
    private final OpalCastCompositorBridge remoteBridge;
    private final ExecutorService hotspotExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OpalBinderHotspot");
        t.setDaemon(true);
        return t;
    });
    private final Object usbReverseLock = new Object();
    private IBinder usbReverseOwner;
    private IBinder.DeathRecipient usbReverseDeath;
    private String usbReverseSecret;

    PeerControlTransactions(OpalCastCompositorBridge remoteBridge) {
        this.remoteBridge = remoteBridge;
    }

    boolean dispatch(int code, Parcel data, Parcel reply) {
        switch (code) {
            case BridgeProtocol.TX_GET_TRUSTED_PEERS: {
                String json = (remoteBridge != null) ? remoteBridge.getTrustedPeersJson() : "[]";
                if (reply != null) reply.writeString(json);
                return true;
            }
            case BridgeProtocol.TX_REVOKE_TRUSTED_PEER: {
                String clientId = data.readString();
                boolean ok = remoteBridge != null && remoteBridge.revokeTrustedClient(clientId);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_GET_PENDING_PAIRING: {
                String qrProof = data.dataAvail() > 0 ? data.readString() : "";
                String json = remoteBridge == null ? "" : qrProof == null || qrProof.isEmpty()
                        ? remoteBridge.getPendingPairingJson() : remoteBridge.findReversePairingJson(qrProof);
                if (reply != null) reply.writeString(json);
                return true;
            }
            case BridgeProtocol.TX_RESPOND_PAIRING: {
                String requestId = data.readString();
                int decision = data.readInt();
                String qrProof = data.dataAvail() > 0 ? data.readString() : "";
                boolean ok = remoteBridge != null && remoteBridge.respondToPairing(requestId, decision, qrProof);
                if (reply != null) reply.writeInt(ok ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_HOST_LINK_PERMISSION: {
                String target = data.readString(); boolean allowed = data.readInt() != 0;
                if (reply != null) reply.writeInt(remoteBridge != null && remoteBridge.setHostRemoteLinksAllowed(target, allowed) ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_HOST_SHARE_LINK: {
                String target = data.readString(), url = data.readString();
                boolean sent = remoteBridge != null && remoteBridge.offerHostLink(target, url);
                if (reply != null) reply.writeInt(sent ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_HOST_SHARE_TARGETS: {
                if (reply != null) reply.writeString(remoteBridge == null ? "[]" : remoteBridge.hostShareTargetsJson());
                return true;
            }
            case BridgeProtocol.TX_CLIPBOARD_OWNER:
                if (reply != null) reply.writeInt(remoteBridge == null ? -1 : remoteBridge.clipboardOwner());
                return true;
            case BridgeProtocol.TX_SCREENSHOT_CLIP: {
                int owner = data.readInt();
                String uri = data.readString();
                boolean delivered = false;
                try (android.os.ParcelFileDescriptor fd = data.readFileDescriptor()) {
                    delivered = remoteBridge != null && remoteBridge.offerScreenshot(owner, uri, fd);
                } catch (java.io.IOException | RuntimeException failure) {
                    System.err.println("OPALDESK_SCREENSHOT_CLIP_REJECTED " + failure.getClass().getSimpleName());
                }
                if (reply != null) reply.writeInt(delivered ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_HOST_SHARE_FILE: {
                String target = data.readString();
                String name = data.readString();
                boolean accepted = false;
                try (android.os.ParcelFileDescriptor fd = data.readFileDescriptor()) {
                    if (remoteBridge != null) accepted = remoteBridge.offerHostFile(target, name, fd);
                } catch (Exception ignored) { }
                if (reply != null) reply.writeInt(accepted ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_OPEN_USB_REVERSE: {
                if (reply == null) return false;
                RemoteStreamServer.UsbReverseConfig cfg = openUsbReverse(data.readStrongBinder());
                reply.writeInt(cfg == null ? 0 : cfg.port);
                reply.writeString(cfg == null ? "" : cfg.fingerprint);
                reply.writeString(cfg == null ? "" : cfg.secret);
                return true;
            }
            case BridgeProtocol.TX_CLOSE_USB_REVERSE: {
                boolean closed = closeUsbReverse(data.readString());
                if (reply != null) reply.writeInt(closed ? 1 : 0);
                return true;
            }
            case BridgeProtocol.TX_USB_REVERSE_STATE: {
                String secret = data.readString();
                if (reply != null) reply.writeInt(remoteBridge == null ? -1 : remoteBridge.usbReverseState(secret));
                return true;
            }
            case BridgeProtocol.TX_SYNC_NOTIFICATIONS: {
                String notifJson = data.readString();
                if (remoteBridge != null && notifJson != null && !notifJson.isEmpty()) {
                    remoteBridge.onNotificationsSyncedFromHelper(notifJson);
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SYNC_MEDIA_STATE: {
                String mediaJson = data.readString();
                if (remoteBridge != null && mediaJson != null && !mediaJson.isEmpty()) {
                    remoteBridge.onMediaStateSyncedFromHelper(mediaJson);
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_SYNC_CALL_STATE: {
                String callJson = data.readString();
                if (remoteBridge != null && callJson != null && !callJson.isEmpty()) {
                    remoteBridge.onCallStateSyncedFromHelper(callJson);
                }
                if (reply != null) reply.writeInt(1);
                return true;
            }
            case BridgeProtocol.TX_TRIGGER_HOTSPOT: {
                String clientId = data.readString();
                String nonceHex = data.readString();
                String hmacHex = data.readString();
                String resultJson = executeHotspotTriggerBounded(clientId, nonceHex, hmacHex);
                if (reply != null) reply.writeString(resultJson);
                return true;
            }
            default:
                return false;
        }
    }

    private RemoteStreamServer.UsbReverseConfig openUsbReverse(IBinder owner) {
        synchronized (usbReverseLock) {
            if (remoteBridge == null || owner == null || usbReverseOwner != null) return null;
            RemoteStreamServer.UsbReverseConfig cfg = remoteBridge.openUsbReverse();
            if (cfg == null) return null;
            usbReverseOwner = owner;
            usbReverseSecret = cfg.secret;
            usbReverseDeath = () -> closeUsbReverse(cfg.secret);
            try {
                owner.linkToDeath(usbReverseDeath, 0);
                return cfg;
            } catch (RemoteException | RuntimeException e) {
                closeUsbReverse(cfg.secret);
                return null;
            }
        }
    }

    private boolean closeUsbReverse(String secret) {
        synchronized (usbReverseLock) {
            if (usbReverseOwner == null || !usbReverseSecret.equals(secret)) return false;
            try { usbReverseOwner.unlinkToDeath(usbReverseDeath, 0); }
            catch (RuntimeException ignored) {}
            usbReverseOwner = null;
            usbReverseDeath = null;
            usbReverseSecret = null;
            return remoteBridge.closeUsbReverse(secret);
        }
    }

    private String executeHotspotTriggerBounded(String clientId, String nonceHex, String hmacHex) {
        if (remoteBridge == null) {
            return HotspotController.HotspotResult.unauthorized(RemoteStreamServer.DEFAULT_WIFI_PORT).toJson();
        }
        Future<String> future = hotspotExecutor.submit(
                () -> remoteBridge.triggerHotspotForBleClient(clientId, nonceHex, hmacHex));
        try {
            return future.get(HOTSPOT_IPC_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException te) {
            future.cancel(true);
            System.err.println("OPALDESK_HOTSPOT_IPC_TIMEOUT ms=" + HOTSPOT_IPC_TIMEOUT_MS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            future.cancel(true);
        } catch (ExecutionException | RuntimeException e) {
            System.err.println("OPALDESK_HOTSPOT_IPC_ERR: " + e.getMessage());
        }
        return new HotspotController.HotspotResult(
                HotspotController.STATUS_NEEDS_USER_TOGGLE, "", "",
                RemoteStreamServer.DEFAULT_WIFI_PORT, HotspotController.MSG_NEEDS_USER_TOGGLE).toJson();
    }
}
