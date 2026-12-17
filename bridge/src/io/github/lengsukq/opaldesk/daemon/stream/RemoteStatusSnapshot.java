package io.github.lengsukq.opaldesk.daemon.stream;


public final class RemoteStatusSnapshot {
    public final boolean connected;
    public final int sinkType;
    public final String peerName;
    public final int width;
    public final int height;
    public final int fpsX100;
    public final int bitrateKbps;
    public final boolean wifiEnabled;
    public final int wifiPort;
    public final String certFingerprint;
    public final boolean activeSessionPermanent;
    public final int trustedCount;
    public final String lanIp;
    public final int desktopDisplayId;
    public final String usbTetherIp;
    public final String usbTetherInterface;
    public final int tlsBindScope;
    public final String standalonePackagesCsv;

    public RemoteStatusSnapshot(
            boolean connected, int sinkType, String peerName,
            int width, int height, int fpsX100, int bitrateKbps,
            boolean wifiEnabled, int wifiPort, String certFingerprint,
            boolean activeSessionPermanent, int trustedCount, String lanIp,
            int desktopDisplayId) {
        this(connected, sinkType, peerName, width, height, fpsX100, bitrateKbps,
                wifiEnabled, wifiPort, certFingerprint, activeSessionPermanent,
                trustedCount, lanIp, desktopDisplayId, "", "", TlsBindScope.ALL, "");
    }

    public RemoteStatusSnapshot(
            boolean connected, int sinkType, String peerName,
            int width, int height, int fpsX100, int bitrateKbps,
            boolean wifiEnabled, int wifiPort, String certFingerprint,
            boolean activeSessionPermanent, int trustedCount, String lanIp,
            int desktopDisplayId, String usbTetherIp, String usbTetherInterface,
            int tlsBindScope) {
        this(connected, sinkType, peerName, width, height, fpsX100, bitrateKbps,
                wifiEnabled, wifiPort, certFingerprint, activeSessionPermanent,
                trustedCount, lanIp, desktopDisplayId, usbTetherIp, usbTetherInterface,
                tlsBindScope, "");
    }

    public RemoteStatusSnapshot(
            boolean connected, int sinkType, String peerName,
            int width, int height, int fpsX100, int bitrateKbps,
            boolean wifiEnabled, int wifiPort, String certFingerprint,
            boolean activeSessionPermanent, int trustedCount, String lanIp,
            int desktopDisplayId, String usbTetherIp, String usbTetherInterface,
            int tlsBindScope, String standalonePackagesCsv) {
        this.connected = connected;
        this.sinkType = sinkType;
        this.peerName = peerName != null ? peerName : "";
        this.width = width;
        this.height = height;
        this.fpsX100 = fpsX100;
        this.bitrateKbps = bitrateKbps;
        this.wifiEnabled = wifiEnabled;
        this.wifiPort = wifiPort;
        this.certFingerprint = certFingerprint != null ? certFingerprint : "";
        this.activeSessionPermanent = activeSessionPermanent;
        this.trustedCount = Math.max(0, trustedCount);
        this.lanIp = lanIp != null ? lanIp : "";
        this.desktopDisplayId = desktopDisplayId;
        this.usbTetherIp = usbTetherIp != null ? usbTetherIp : "";
        this.usbTetherInterface = usbTetherInterface != null ? usbTetherInterface : "";
        this.tlsBindScope = TlsBindScope.normalize(tlsBindScope);
        this.standalonePackagesCsv = standalonePackagesCsv != null ? standalonePackagesCsv : "";
    }
}
