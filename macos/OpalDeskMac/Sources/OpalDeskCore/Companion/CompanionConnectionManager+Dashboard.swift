import Foundation

/// Authenticated, generation-bound snapshot used by the device dashboard.
extension CompanionConnectionManager {
    public struct DashboardSnapshot: Equatable, Sendable {
        public let fingerprint: String
        public let generation: UInt64
        public let model: String
        public let security: OpalCastTransportSecurity
        public let deviceState: DeviceStatePayload
        public let notifications: [RemoteNotificationItem]?
        public let clipboardAvailable: Bool
        public let canDial: Bool?
    }

    public func captureDashboard(_ fingerprint: String) -> DashboardSnapshot? {
        let id = FingerprintUtil.normalize(fingerprint)
        guard FingerprintUtil.isValidFullHex(id) else { return nil }
        return state.withLock { s in
            guard s.isAuthenticated, s.connectionState.isConnected, let target = s.activeTarget,
                  target.certFingerprint == id, s.deviceManagementFingerprint == id,
                  transport.currentState == .connected else { return nil }
            return DashboardSnapshot(fingerprint: id, generation: s.activeGeneration,
                model: target.model, security: target.endpoint.security, deviceState: s.deviceState,
                notifications: s.scopedNotificationSeen ? s.scopedNotificationItems : nil,
                clipboardAvailable: s.scopedClipboardEnabled, canDial: s.scopedCanDial)
        }
    }

    @discardableResult
    public func dialFromDashboard(_ number: String, fingerprint: String, generation: UInt64) -> Bool {
        let number = number.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !number.isEmpty, let session = transport as? OpalCastSession,
              let frame = try? OpalCastFrame.callAction(.dial(number: number)) else { return false }
        return state.withLock { s in
            guard s.isAuthenticated, s.connectionState.isConnected, s.activeGeneration == generation,
                  s.activeTarget?.certFingerprint == fingerprint, s.deviceManagementFingerprint == fingerprint,
                  s.scopedCanDial == true, let transportGeneration = session.connectedGeneration else { return false }
            return session.sendDeviceFrame(frame, generation: transportGeneration)
        }
    }
}
