import Foundation

public enum OpalCastSessionState: Sendable, Equatable {
    case idle
    case connecting
    case connected
    case reconnecting(attempt: Int)
    case failed(String)
    case disconnected
}

public enum OpalCastSessionEvent: Sendable {
    case stateChanged(OpalCastSessionState)
    case verifiedPeerFingerprint(String)
    case frame(OpalCastFrame)
    case rttUpdated(Double)
    case error(OpalCastSessionError)
}

/// Transport limits shared across connection attempts. Only silent sessions
/// have a short handshake deadline; interactive pairing allows phone consent.
extension OpalCastSession {
    static let companionHandshakeDeadline: DispatchTimeInterval = .seconds(15)
    static let heartbeatIntervalNs: UInt64 = 2_000_000_000 // 2 seconds timeout check cadence
    static let activePingIntervalNs: UInt64 = 5_000_000_000 // 5 seconds RTT probe while streaming
    static let idlePingThresholdNs: UInt64 = 4_000_000_000 // probe promptly after 4s silence
    static let heartbeatTimeoutNs: UInt64 = 8_000_000_000 // 8 seconds
    static let preAuthTimeoutNs: UInt64 = 75_000_000_000 // 75 seconds while awaiting phone consent
    static let stalePingCutoffNs: UInt64 = 15_000_000_000 // 15 seconds
    static let receiveChunkSize: Int = 256 * 1024 // 256 KiB
    static let maxDroppableInFlightBytes: Int = 4 * 1024 * 1024 // 4 MiB
    static let pacedInFlightLimitBytes: Int = 2 * 1024 * 1024 // 2 MiB
    static let maxHardInFlightBytes: Int = 16 * 1024 * 1024 // 16 MiB OOM guard
    static let maxReconnectAttempts: Int = 5
    static let maxReconnectDelaySeconds: Double = 8.0
}
