package io.github.lengsukq.opaldesk.daemon.stream;

/** Listener scope and normalization shared by all OpalCast transports. */
public final class TlsBindScope {
    private TlsBindScope() {}

    // ---- TLS Stream Listener Bind Scopes (TX_SET_WIFI_STREAM_ENABLED) ----
    /** Default: bind wildcard 0.0.0.0 across Wi-Fi LAN and any active USB tethering interfaces. */
    public static final int ALL = 0;
    /** Beta opt-in: bind strictly to the active USB tethering IPv4 interface so Wi-Fi ports stay closed. */
    public static final int USB_TETHER_ONLY = 1;
    /** Explicit opt-in for off-link public IPv6 clients; LAN and USB behavior is retained. */
    public static final int PUBLIC_IPV6 = 2;

    public static int normalize(int scope) {
        return scope == USB_TETHER_ONLY || scope == PUBLIC_IPV6
                ? scope : ALL;
    }
}
