package io.github.lengsukq.opaldesk.extensions.carplay;

import java.net.InetAddress;
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionNetwork;
import java.security.PrivateKey;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** Internal API of the signed CarPlay lab package. */
public interface CarPlayExtension extends io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionExtension {
    int apiVersion();
    /** Adopt the user-selected bonded RFCOMM link and run the real upstream iAP2 bring-up.
     * Wi-Fi association remains a host-approved operation. Pin is provisioned out of band. */
    BluetoothLink beginBluetooth(android.bluetooth.BluetoothSocket socket,android.bluetooth.BluetoothDevice selected,
        boolean initiator,byte[] certificatePin,String signatureAlgorithm,String bluetoothMac,String deviceName,
        java.util.function.Consumer<com.mcarplay.app.iap2.Iap2SenderSession.WifiConfiguration> onWifi,
        java.util.function.Consumer<com.mcarplay.app.iap2.Iap2SenderSession.CarPlayEndpoint> onEndpoint) throws Exception;
    interface BluetoothLink extends AutoCloseable {
        com.mcarplay.app.iap2.Iap2SenderSession.CarPlayEndpoint endpoint();
        boolean isAlive();
        @Override void close();
    }
    /** Called only after accessory authorization. Code is consumed and cleared on return.
     * Caller retains the network lease and decides whether to persist the verified peer. */
    io.github.lengsukq.opaldesk.extensions.carplay.protocol.AirPlayPairVerify.TrustedPeer pair(
        ProjectionNetwork network, InetAddress peer, int controlPort, byte[] localId, PrivateKey localKey,
        byte[] localPublicKey, char[] code, BooleanSupplier authorized) throws Exception;
    Session open(io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources resources, java.util.Collection<Integer> audioUids, ProjectionNetwork network, InetAddress peer, int controlPort,
        byte[] localId, PrivateKey localKey, byte[] trustedPeerId, byte[] trustedPeerKey,
        BooleanSupplier authorized, Executor lifecycle) throws Exception;
    interface Session extends io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession {
        boolean start(String deviceId,String wifiMac,String name,int bitrateKbps) throws Exception;
        boolean startAudio(BooleanSupplier allowed) throws Exception;
        boolean touch(byte[] report,byte[] descriptor);
        @Override void close();
    }
}
