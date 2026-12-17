import Foundation
import OpalDeskCore

extension CompanionConnectionState {
    var phaseLabelKey: String {
        switch self {
        case .connecting: "common.connecting"
        case .authenticating: "files.device.authenticating"
        case .reconnecting: "files.device.reconnecting"
        case .connected: "files.device.online"
        case .failed: "files.device.failed"
        case .idle, .disconnected: "files.device.offline"
        }
    }
}

/// Presentation only. A live cast can make a device online without granting
/// any background capabilities. File and notification tools keep their leases.
struct DevicePresence {
    struct Cast {
        let id: String
        let name: String

        init?(fingerprint: String?, name: String, authenticated: Bool, state: OpalCastSessionState) {
            guard authenticated, state == .connected, let fingerprint,
                  FingerprintUtil.isValidFullHex(fingerprint) else { return nil }
            self.id = FingerprintUtil.normalize(fingerprint)
            self.name = name
        }
    }

    struct Row: Identifiable {
        let id: String
        let name: String
        let companion: CompanionConnectionState?
        var isCasting: Bool

        var isOnline: Bool { isCasting || companion?.isConnected == true }
        var isPending: Bool { !isOnline && companion?.isActiveOrAttempting == true }
        var failed: Bool {
            if case .failed = companion { return true }
            return false
        }

        func label(language: AppLanguage? = nil) -> String {
            let phase = OpalL10n.text((companion ?? .disconnected).phaseLabelKey, language: language)
            if !isCasting { return phase }
            if companion == nil { return OpalL10n.text("files.device.casting", language: language) }
            return OpalL10n.format("files.device.cast_companion", language: language, phase)
        }
    }

    let rows: [Row]
    var onlineCount: Int { rows.filter(\.isOnline).count }
    var pendingCount: Int { rows.filter(\.isPending).count }

    init(background: [DeviceConnectionRegistry.Snapshot], casts: [Cast]) {
        // Neither a name nor the 16-digit shortcut key uniquely identifies a host.
        var merged: [String: Row] = [:]
        for device in background where FingerprintUtil.isValidFullHex(device.id) {
            let id = FingerprintUtil.normalize(device.id)
            merged[id] = Row(id: id, name: device.name, companion: device.state, isCasting: false)
        }
        for cast in casts {
            merged[cast.id, default: Row(id: cast.id, name: cast.name, companion: nil, isCasting: true)].isCasting = true
        }
        rows = merged.values.sorted { $0.id < $1.id }
    }

    func row(for fingerprint: String) -> Row? {
        let id = FingerprintUtil.normalize(fingerprint)
        return rows.first { $0.id == id }
    }

    func summary(language: AppLanguage? = nil) -> String {
        let online = onlineCount
        let pending = pendingCount
        if pending > 0 {
            if online == 0 { return OpalL10n.format("files.device.pending_count", language: language, pending) }
            return OpalL10n.format("files.device.mixed_count", language: language, online, pending)
        }
        if online == 0, rows.contains(where: \.failed) {
            return OpalL10n.text("files.device.failed", language: language)
        }
        return OpalL10n.format("files.device.online_count", language: language, online)
    }
}

extension AppModel {
    var devicePresence: DevicePresence {
        var casts: [DevicePresence.Cast] = []
        if let main = activeConnection,
           let cast = DevicePresence.Cast(fingerprint: main.fingerprint, name: main.deviceName,
                                          authenticated: isAuthenticated && !wifiUpgrade.isUpgradingToWifiTls,
                                          state: sessionState) {
            casts.append(cast)
        }
        for window in popoutManager.controllers {
            if let cast = DevicePresence.Cast(fingerprint: window.authenticatedFingerprint, name: window.deviceName,
                                              authenticated: window.isAuthenticated, state: window.sessionState) {
                casts.append(cast)
            }
        }
        return DevicePresence(background: backgroundDevices, casts: casts)
    }

    func fileConnectionLabel(_ fingerprint: String?, connected: Bool) -> String {
        if connected { return OpalL10n.text("files.device.online") }
        guard let fingerprint, let row = devicePresence.row(for: fingerprint) else {
            return OpalL10n.text("files.device.offline")
        }
        if let state = row.companion, !state.isConnected, state.isActiveOrAttempting || row.failed {
            return OpalL10n.text(state.phaseLabelKey)
        }
        return OpalL10n.text(row.isOnline ? "files.device.channel_unavailable" : "files.device.offline")
    }
}
