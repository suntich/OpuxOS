package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import android.content.Context;
import android.hardware.usb.UsbAccessory;
import android.os.ParcelFileDescriptor;
import java.util.Map;

/** Helper entry of a verified projection package. Instances are single use. */
public interface ProjectionConnector extends AutoCloseable {
    enum State { SCANNING, PAIRING, JOINING, AUTHENTICATING, NEGOTIATING, STREAMING, PAUSED, FAILED, CLOSED }
    interface NetworkLease {
        void connected(ProjectionTransport transport);
        default void connectedOn(android.net.Network network, ProjectionTransport transport) { connected(transport); }
        void lost();
    }
    interface Host {
        void joinWifi(String ssid, String passphrase, String bssid, NetworkLease callback);
        void joinDirect(String networkName, String passphrase, String address, int frequency, NetworkLease callback);
        void wiredNetwork(String peer, NetworkLease callback);
        void device(String id, String label);
        void state(State state, String detail);
        /** Called on a worker after peer authentication and PLAY. The caller retains media.
         * Returned socket carries plugin-private controls and session lifetime, never video frames. */
        ParcelFileDescriptor project(int width, int height, int fps, ParcelFileDescriptor media);
    }
    int apiVersion();
    void initialize(Context context, Host host, Map<String,String> settings);
    void scan();
    void select(String id);
    void pair(String pin);
    default boolean remembered(String id) { return false; }
    default void forget(String id) {}
    default boolean usesWiredNetwork() { return false; }
    default void wired() { throw new UnsupportedOperationException(); }
    boolean accepts(UsbAccessory accessory);
    void connectUsb(UsbAccessory accessory, ParcelFileDescriptor device);
    @Override void close();
}
