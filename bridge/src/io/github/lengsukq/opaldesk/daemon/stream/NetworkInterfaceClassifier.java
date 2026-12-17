package io.github.lengsukq.opaldesk.daemon.stream;

import io.github.lengsukq.opaldesk.net.NetworkAddressPolicy;
import io.github.lengsukq.opaldesk.net.NetworkAddressPolicy.Purpose;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.List;

/** Keeps the daemon and extension SDK entry points stable. */
public final class NetworkInterfaceClassifier {
    public static final class InterfaceSnapshot extends NetworkAddressPolicy.InterfaceSnapshot {
        public InterfaceSnapshot(String name, String ipv4, boolean siteLocal) {
            super(name, ipv4, siteLocal);
        }
    }

    public static final class Endpoint {
        public static final Endpoint EMPTY = new Endpoint("", "");

        public final String interfaceName;
        public final String ipv4;

        public Endpoint(String interfaceName, String ipv4) {
            this.interfaceName = (interfaceName != null) ? interfaceName : "";
            this.ipv4 = (ipv4 != null) ? ipv4 : "";
        }

        public boolean isPresent() {
            return !ipv4.isEmpty();
        }
    }

    private NetworkInterfaceClassifier() {}

    public static boolean isIgnoredInterface(String name) {
        return NetworkAddressPolicy.isIgnoredInterface(name);
    }

    public static boolean isWlanInterface(String name) {
        return NetworkAddressPolicy.isWlanInterface(name);
    }

    public static boolean isUsbTetheringInterface(String name) {
        return NetworkAddressPolicy.isUsbTetheringInterface(name);
    }

    public static boolean isEthernetOrUsbInterface(String name) {
        return NetworkAddressPolicy.isEthernetOrUsbInterface(name);
    }

    public static boolean isTunnelOrCellularInterface(String name) {
        return NetworkAddressPolicy.isTunnelOrCellularInterface(name);
    }

    public static String selectBestLanIp(List<InterfaceSnapshot> snapshots) {
        return NetworkAddressPolicy.selectIpv4(snapshots, Purpose.CAST);
    }

    public static Endpoint selectUsbTetherEndpoint(List<InterfaceSnapshot> snapshots) {
        var usb = NetworkAddressPolicy.select(snapshots, Purpose.USB_TETHER);
        return usb == null ? Endpoint.EMPTY : new Endpoint(usb.name, usb.ipv4);
    }

    public static List<InterfaceSnapshot> snapshotSystemInterfaces() {
        return NetworkAddressPolicy.snapshotSystemInterfaces(InterfaceSnapshot::new);
    }

    public static boolean isUsbTetheringLocalAddress(InetAddress localAddr) {
        if (localAddr == null) return false;
        try {
            NetworkInterface nic = NetworkInterface.getByInetAddress(localAddr);
            return nic != null && isUsbTetheringInterface(nic.getName());
        } catch (SocketException | SecurityException ignored) {
            return false;
        }
    }
}
