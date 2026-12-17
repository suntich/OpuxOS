package io.github.lengsukq.opaldesk.net;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/** Routing hints from a fresh local snapshot. No selection authenticates a peer. */
public final class NetworkAddressPolicy {
    public enum Purpose { LOCAL_ADB, WEB_ACTIVATION, CAST, USB_TETHER }

    public static class InterfaceSnapshot {
        public final String name;
        public final String ipv4;
        public final boolean siteLocal;

        public InterfaceSnapshot(String name, String ipv4, boolean siteLocal) {
            this.name = (name != null) ? name : "";
            this.ipv4 = (ipv4 != null) ? ipv4 : "";
            this.siteLocal = siteLocal;
        }
    }

    private NetworkAddressPolicy() {}

    public static boolean isIgnoredInterface(String rawName) {
        String name = normalizeName(rawName);
        return name.isEmpty() || name.startsWith("dummy") || name.startsWith("lo");
    }

    public static boolean isWlanInterface(String rawName) {
        String name = normalizeName(rawName);
        return isDiscoveryWifi(name) || name.startsWith("ap");
    }

    /**
     * Identifies Android kernel USB Tethering interfaces (CDC-NCM {@code ncm*}, legacy
     * {@code rndis*}, and generic USB gadget {@code usb*}).
     */
    public static boolean isUsbTetheringInterface(String rawName) {
        String name = normalizeName(rawName);
        return name.startsWith("ncm") || name.startsWith("rndis") || name.startsWith("usb");
    }

    public static boolean isEthernetOrUsbInterface(String rawName) {
        String name = normalizeName(rawName);
        return name.startsWith("eth") || name.startsWith("en") || isUsbTetheringInterface(name);
    }

    public static boolean isTunnelOrCellularInterface(String rawName) {
        String name = normalizeName(rawName);
        return name.startsWith("rmnet")
                || name.startsWith("ccmni")
                || isTunnel(name);
    }

    public static boolean isDiscoveryWifi(String rawName) {
        String name = normalizeName(rawName);
        return name.startsWith("wlan") || name.startsWith("swlan");
    }

    // GameStream requires physical Wi-Fi or Ethernet. APs and USB gadgets are excluded.
    public static boolean isDiscoveryInterface(String name) {
        return isDiscoveryWifi(name) || normalizeName(name).startsWith("eth");
    }

    public static boolean isTunnel(String rawName) {
        String name = normalizeName(rawName);
        return name.startsWith("tun") || name.startsWith("utun")
                || name.startsWith("tap") || name.startsWith("ppp");
    }

    public static String currentIpv4(Purpose purpose) {
        return selectIpv4(snapshotSystemInterfaces(InterfaceSnapshot::new), purpose);
    }

    public static String selectIpv4(List<? extends InterfaceSnapshot> snapshots, Purpose purpose) {
        InterfaceSnapshot selected = select(snapshots, purpose);
        if (selected != null) return selected.ipv4;
        return purpose == Purpose.LOCAL_ADB ? "127.0.0.1" : "";
    }

    public static InterfaceSnapshot select(List<? extends InterfaceSnapshot> snapshots, Purpose purpose) {
        InterfaceSnapshot best = null;
        int bestRank = Integer.MAX_VALUE;
        if (snapshots == null) return null;
        for (InterfaceSnapshot snapshot : snapshots) {
            if (snapshot == null || snapshot.ipv4.isEmpty() || isIgnoredInterface(snapshot.name)) continue;
            int rank = rank(snapshot, purpose);
            if (rank < bestRank) {
                best = snapshot;
                bestRank = rank;
            }
        }
        return best;
    }

    // Ties retain system order, including the existing cast Ethernet/USB priority.
    private static int rank(InterfaceSnapshot candidate, Purpose purpose) {
        String name = candidate.name;
        if (purpose == Purpose.USB_TETHER) {
            if (!isUsbTetheringInterface(name)) return Integer.MAX_VALUE;
            return candidate.siteLocal ? 0 : 1;
        }
        if (isTunnel(name)) return Integer.MAX_VALUE;
        if (purpose == Purpose.LOCAL_ADB) {
            if (isWlanInterface(name)) return 0;
            if (isEthernetOrUsbInterface(name)) return 1;
            return isTunnelOrCellularInterface(name) ? 3 : 2;
        }
        if (isTunnelOrCellularInterface(name)) return Integer.MAX_VALUE;
        if (candidate.siteLocal) {
            if (isWlanInterface(name)) return 0;
            if (isEthernetOrUsbInterface(name)) return 1;
        }
        if (purpose == Purpose.WEB_ACTIVATION) return Integer.MAX_VALUE;
        return candidate.siteLocal ? 2 : 3;
    }

    @FunctionalInterface
    public interface SnapshotFactory<T extends InterfaceSnapshot> {
        T create(String name, String ipv4, boolean siteLocal);
    }

    public static <T extends InterfaceSnapshot> List<T> snapshotSystemInterfaces(SnapshotFactory<T> factory) {
        List<T> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
            while (nics != null && nics.hasMoreElements()) {
                NetworkInterface nic = nics.nextElement();
                if (nic == null) continue;
                try {
                    if (!nic.isUp() || nic.isLoopback()) continue;
                } catch (SocketException ignored) {
                    continue;
                }
                String name = (nic.getName() != null) ? nic.getName() : "";
                if (isIgnoredInterface(name)) continue;

                Enumeration<InetAddress> addrs = nic.getInetAddresses();
                while (addrs != null && addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address)) continue;
                    if (addr.isLoopbackAddress() || addr.isLinkLocalAddress() || addr.isAnyLocalAddress() || addr.isMulticastAddress()) continue;
                    String ip = addr.getHostAddress();
                    if (ip == null || ip.isEmpty()) continue;
                    out.add(factory.create(name, ip, addr.isSiteLocalAddress()));
                }
            }
        } catch (SocketException | RuntimeException e) {
            // Android may lose an interface during enumeration. Never reuse a stale snapshot.
            out.clear();
            System.err.println("OPALDESK_LAN_IP_DETECT_ERR: " + e.getMessage());
        }
        return out;
    }

    private static String normalizeName(String rawName) {
        return (rawName != null) ? rawName.trim().toLowerCase(Locale.US) : "";
    }
}
