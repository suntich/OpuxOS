import AppKit
import Foundation
import OpalDeskCore

struct DeviceDashboardStatus: Equatable {
    enum Network: String, Equatable {
        case wifi, ethernet, cellular, vpn, other

        var systemImage: String {
            switch self {
            case .wifi: "wifi"
            case .ethernet: "cable.connector"
            case .cellular: "antenna.radiowaves.left.and.right"
            case .vpn: "lock.shield"
            case .other: "network"
            }
        }
    }

    struct Storage: Equatable {
        let freeBytes: Int64
        let totalBytes: Int64
    }

    let battery: Int?
    let isCharging: Bool?
    let network: Network?
    let storage: Storage?

    init?(_ payload: DeviceStatePayload) {
        // Older peers include a default battery field on the cast stream.
        // This marker identifies a real, extended Companion status report.
        guard let charging = payload.chargingState else { return nil }
        battery = (0...100).contains(payload.batteryPct) ? payload.batteryPct : nil
        isCharging = charging == 1 ? true : charging == 0 ? false : nil
        network = payload.networkType.flatMap(Network.init)
        if let free = payload.storageFreeBytes, let total = payload.storageTotalBytes, free >= 0, total > 0, free <= total {
            storage = Storage(freeBytes: free, totalBytes: total)
        } else {
            storage = nil
        }
        guard battery != nil || isCharging != nil || network != nil || storage != nil else { return nil }
    }
}

struct DeviceDashboardToolRoute: Hashable, Codable {
    enum Tool: String, Codable { case files, notifications, clipboard }

    let fingerprint: String
    let tool: Tool
}

enum DeviceDashboardProjection {
    case main, popout(UUID), bonjour(DiscoveredBonjourDevice), tether(DiscoveredUsbTetherDevice), adb(AdbDevice)

    var isRunning: Bool {
        switch self {
        case .main, .popout: true
        case .bonjour, .tether, .adb: false
        }
    }
}

struct DeviceDashboardData {
    enum CompanionLink { case pairedTLS, localADB }
    enum NotificationState: Equatable {
        case disabled, requiresConnection, waiting
        case synchronized(count: Int, previews: [RemoteNotificationItem])

        init(enabled: Bool, connected: Bool, items: [RemoteNotificationItem]?) {
            guard enabled else { self = .disabled; return }
            guard connected else { self = .requiresConnection; return }
            guard let items else { self = .waiting; return }
            // One-time codes and empty items stay out of the at-a-glance surface.
            let previews = items.filter { $0.otpCode.isEmpty && (!$0.title.isEmpty || !$0.text.isEmpty) }
            self = .synchronized(count: items.count, previews: Array(previews.prefix(2)))
        }
    }

    let row: DevicePresence.Row
    let modelName: String
    let transport: ActiveTransportKind?
    let companionLink: CompanionLink?
    let status: DeviceDashboardStatus?
    let notifications: NotificationState
    let clipboardPreference: Bool
    let canClipboard: Bool
    let canDial: Bool?
    let dialGeneration: UInt64?
    let projection: DeviceDashboardProjection?
    let canOpenApps: Bool

    var hasCompanion: Bool { companionLink != nil }
    var summaryKey: String {
        if row.isOnline { return "files.device.online" }
        if row.failed { return "files.device.failed" }
        if row.isPending { return (row.companion ?? .connecting(deviceName: row.name)).phaseLabelKey }
        return "files.device.offline"
    }

    static func selectedRow(from rows: [DevicePresence.Row], explicitID: String?, preferredID: String?) -> DevicePresence.Row? {
        if let explicitID { return rows.first { $0.id == explicitID } }
        if let match = rows.first(where: { $0.id == preferredID && $0.isOnline }) { return match }
        return rows.first(where: \.isCasting) ?? rows.first(where: \.isOnline)
            ?? rows.first(where: \.isPending) ?? rows.first
    }
}

extension AppModel {
    func dashboardData(for row: DevicePresence.Row) -> DeviceDashboardData {
        _ = backgroundNotificationRevision
        let companion = deviceConnections.existing(row.id)?.captureDashboard(row.id)
        let main = dashboardMainCast(for: row.id)
        let trusted = discovery.trustStore.find(byFingerprint: row.id)
        let name = normalizedDashboardModel([companion?.model, main?.model, trusted?.model], deviceName: row.name)
        let link: DeviceDashboardData.CompanionLink? = companion.map {
            switch $0.security {
            case .tlsPinned: .pairedTLS
            case .wiredLocalhostPlaintext: .localADB
            }
        }
        let phase = row.companion?.isConnected == true && companion == nil ? .disconnected : row.companion
        let actualRow = DevicePresence.Row(id: row.id, name: row.name, companion: phase, isCasting: row.isCasting)
        return DeviceDashboardData(
            row: actualRow, modelName: name, transport: main?.transport, companionLink: link,
            status: companion.flatMap { DeviceDashboardStatus($0.deviceState) },
            notifications: .init(enabled: preferences.notificationsSyncEnabled, connected: companion != nil,
                                 items: companion?.notifications),
            clipboardPreference: preferences.clipboardSyncEnabled,
            canClipboard: preferences.clipboardSyncEnabled && companion?.clipboardAvailable == true,
            canDial: companion?.canDial, dialGeneration: companion?.generation, projection: dashboardProjection(for: row.id, companion: companion),
            canOpenApps: dashboardAppSource(for: row.id, companion: companion) != nil
        )
    }

    private func normalizedDashboardModel(_ candidates: [String?], deviceName: String) -> String {
        candidates.compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first { !$0.isEmpty && $0.localizedCaseInsensitiveCompare(deviceName) != .orderedSame } ?? ""
    }

    private func dashboardMainCast(for id: String) -> ActiveConnectionInfo? {
        guard isAuthenticated, sessionState == .connected, !wifiUpgrade.isUpgradingToWifiTls,
              let active = activeConnection, FingerprintUtil.normalize(active.fingerprint) == id else { return nil }
        return active
    }

    private func dashboardProjection(for id: String, companion: CompanionConnectionManager.DashboardSnapshot?) -> DeviceDashboardProjection? {
        if dashboardMainCast(for: id) != nil { return .main }
        if let window = popoutManager.controllers.first(where: {
            $0.isAuthenticated && $0.sessionState == .connected && $0.authenticatedFingerprint == id
        }) { return .popout(window.id) }
        guard companion != nil, !isShowingDisplayCanvas, !isConnectingFlow, !isCastTransitionInProgress else { return nil }
        return availableDashboardProjection(for: id)
    }

    private func availableDashboardProjection(for id: String) -> DeviceDashboardProjection? {
        if let serial = backgroundAdbForwards[id]?.serial,
           let device = discovery.usbDevices.first(where: { $0.serial == serial && $0.isReady }) { return .adb(device) }
        if let peer = discovery.usbTetherDevices.first(where: { FingerprintUtil.normalize($0.certFingerprint) == id }) {
            return .tether(peer)
        }
        if let peer = discovery.bonjourDevices.first(where: {
            discovery.trustStore.find(byFingerprint: $0.fingerprintPrefix)?.certFingerprint == id
        }) { return .bonjour(peer) }
        return nil
    }

    private func dashboardAppSource(for id: String, companion: CompanionConnectionManager.DashboardSnapshot?) -> PopoutDeviceTarget? {
        if dashboardMainCast(for: id) != nil { return .activeDesktop }
        guard companion != nil, !isShowingDisplayCanvas, !isConnectingFlow, !isCastTransitionInProgress else { return nil }
        switch availableDashboardProjection(for: id) {
        case .bonjour(let peer): return .bonjour(peer)
        case .tether(let peer): return .usbTether(peer)
        case .adb(let device): return .adb(device)
        default:
            guard let peer = discovery.trustStore.find(byFingerprint: id), !peer.authToken.isEmpty,
                  peer.lastHost != nil else { return nil }
            return .trusted(peer)
        }
    }

    func bringDashboardProjectionForward(for id: String) {
        let companion = deviceConnections.existing(id)?.captureDashboard(id)
        guard let route = dashboardProjection(for: id, companion: companion) else { return }
        switch route {
        case .popout(let windowID): popoutManager.focusWindow(id: windowID)
        case .main: showDashboardMainWindow()
        case .bonjour(let peer):
            showDashboardMainWindow()
            connectBonjourDevice(peer)
        case .tether(let peer):
            showDashboardMainWindow()
            connectUsbTetherDevice(peer)
        case .adb(let device):
            showDashboardMainWindow()
            Task { await connectWiredUSB(device) }
        }
    }

    func openDashboardApps(for id: String) {
        let companion = deviceConnections.existing(id)?.captureDashboard(id)
        guard let source = dashboardAppSource(for: id, companion: companion) else { return }
        showDashboardMainWindow()
        openRemoteAppPicker(for: source)
    }

    private func showDashboardMainWindow() {
        if let window = mainDisplayWindow {
            window.makeKeyAndOrderFront(nil)
            NSApp.activate(ignoringOtherApps: true)
        } else {
            onRequestOpenMainWindow?()
        }
    }
}
