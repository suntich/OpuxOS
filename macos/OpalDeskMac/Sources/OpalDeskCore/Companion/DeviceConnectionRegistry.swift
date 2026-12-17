import Foundation

/// Each trusted device has exactly one background manager. The legacy
/// companion manager serves the first device so existing media/clipboard
/// integration remains intact. Additional managers never replace it.
@MainActor
public final class DeviceConnectionRegistry {
    public struct Snapshot: Identifiable, Equatable, Sendable {
        public let id: String
        public let name: String
        public let state: CompanionConnectionState
    }

    private let primary: CompanionConnectionManager
    private var primaryID: String?
    private var managers: [String: CompanionConnectionManager] = [:]
    public init(primary: CompanionConnectionManager) { self.primary = primary }
    public var fingerprints: [String] { managers.keys.sorted() }
    public func existing(_ fingerprint: String) -> CompanionConnectionManager? {
        managers[FingerprintUtil.normalize(fingerprint)]
    }
    public func manager(for fingerprint: String, make: () -> CompanionConnectionManager) -> CompanionConnectionManager {
        let id = FingerprintUtil.normalize(fingerprint)
        if let existing = managers[id] { return existing }
        let manager: CompanionConnectionManager
        if primaryID == nil {
            primaryID = id
            manager = primary
        } else {
            manager = make()
        }
        manager.setDeviceManagementTarget(id)
        managers[id] = manager
        manager.setAutoConnectEnabled(true)
        return manager
    }
    /// Snapshot each manager once. The live card and popover must not observe
    /// different phases of the same connection in one UI update.
    public func capture() -> (devices: [Snapshot], target: CompanionTargetDevice?, state: CompanionConnectionState) {
        let main = primary.state.withLock { ($0.activeTarget, $0.connectionState) }
        let devices = fingerprints.compactMap { id -> Snapshot? in
            guard let manager = managers[id] else { return nil }
            let (target, state) = manager === primary ? main :
                manager.state.withLock { ($0.activeTarget, $0.connectionState) }
            guard let target else { return nil }
            return Snapshot(id: id, name: target.deviceName, state: state)
        }
        return (devices, main.0, main.1)
    }

    public func snapshots() -> [Snapshot] { capture().devices }

    /// Losing an mDNS advertisement is not a disconnect, but a dead service
    /// name must no longer be used to start a new attempt.
    public func clearMissingDiscoveries(keeping currentIDs: Set<String>) {
        for (id, manager) in managers where !currentIDs.contains(id) {
            manager.updateDiscoveredDevices([])
        }
    }
    public func remove(_ fingerprint: String) {
        let id = FingerprintUtil.normalize(fingerprint)
        guard let manager = managers.removeValue(forKey: id) else { return }
        manager.disconnect()
        manager.updateDiscoveredDevices([])
        if primaryID == id { primaryID = nil }
    }
    public func disconnectAll() {
        for id in fingerprints { remove(id) }
    }

    public func retryEligibleDevices() {
        for id in fingerprints { managers[id]?.retryPinnedDeviceIfEligible() }
    }
}
