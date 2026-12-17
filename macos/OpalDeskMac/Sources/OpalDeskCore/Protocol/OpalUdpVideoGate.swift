import Foundation

/// Only the desktop over pinned wireless TLS may offer OPU1. No artificial local port:
/// NWConnection binds after AUTH_RESULT and the host learns it from the first punch.
struct OpalUdpDesktopOffer: Decodable {
    let udpFrameAck: Bool
    let transportHint: String
    let sessionRole: String
    let clientPlatform: String

    static func accepts(_ frame: OpalCastFrame) -> Bool {
        guard frame.type == .hello,
              let offer = try? JSONDecoder().decode(Self.self, from: frame.payload) else { return false }
        return offer.udpFrameAck && offer.clientPlatform == "macos"
            && offer.transportHint == OpalCastTransportHint.wifiTls.rawValue
            && offer.sessionRole == OpalCastSessionRole.desktop.rawValue
    }
}

struct OpalUdpAgreement {
    let sessionId: UInt32
    let port: UInt16
    let key: Data

    init?(_ payload: Data) {
        guard let auth = try? AuthResultPayload.decode(from: payload), auth.ok, auth.udpFrameAck == true,
              let rawPort = auth.udpMediaPort, let port = UInt16(exactly: rawPort), port != 0,
              let sessionId = auth.udpSessionId, sessionId > 0,
              let encoded = auth.udpKeyBase64, let key = Data(base64Encoded: encoded),
              key.count == OpalUdpProtocol.aes128KeySize else { return nil }
        self.sessionId = sessionId
        self.port = port
        self.key = key
    }
}

/// Confined to the session network queue: reliable configuration, UDP and fallback are serialized.
struct OpalUdpVideoGate {
    private static let fence: UInt8 = 0x40
    private static let progress: UInt8 = 0x20
    private static let ackIntervalNs: UInt64 = 250_000_000

    let sessionId: UInt32
    private var configured = false
    private var accepting = false
    private var streaming = false
    private var awaitingKey = false
    private var lastVideo: UInt32 = 0
    private var lastAudio: UInt32 = 0
    private var lastReceiptNs: UInt64 = 0

    init(sessionId: UInt32) { self.sessionId = sessionId }

    mutating func consumeReliable(_ frame: OpalCastFrame, send: (OpalCastFrame) -> Void) -> Bool {
        switch frame.type {
        case .videoConfig:
            configured = true
            accepting = false
            streaming = false
            awaitingKey = false
        case .pong where frame.flags == Self.fence:
            guard configured, !accepting, frame.payload.count == 8,
                  let marker = try? PingPongPayload.decode(from: frame.payload),
                  marker.pingId >> 32 == UInt64(sessionId) else { return true }
            let sequence = UInt32(truncatingIfNeeded: marker.pingId)
            guard sequence > lastVideo else { return true }
            lastVideo = sequence
            accepting = true
            send(OpalCastFrame(type: .ping, flags: Self.fence, payload: frame.payload))
            return true
        case .videoFrame:
            return streaming // A late TLS frame cannot overtake a newer UDP GOP.
        default: break
        }
        return false
    }

    mutating func authenticated(_ frame: OpalCastFrame, sequence: UInt32,
                                nowNs: UInt64 = DispatchTime.now().uptimeNanoseconds,
                                deliver: (OpalCastFrame) -> Void, send: (OpalCastFrame) -> Void) {
        guard accepting, !frame.payload.isEmpty else { return }
        if frame.type == .audioFrame {
            guard sequence > lastAudio else { return }
            lastAudio = sequence
            deliver(frame)
            return
        }
        guard frame.type == .videoFrame, sequence > lastVideo else { return }
        let gap = sequence - lastVideo > 1
        lastVideo = sequence
        let key = frame.flags & OpalUdpProtocol.flagKeyframe != 0
        guard key || (streaming && !gap && !awaitingKey) else {
            if !awaitingKey { send(.requestIdr()) }
            awaitingKey = true
            return
        }
        awaitingKey = false
        streaming = true
        deliver(frame)
        if key || nowNs &- lastReceiptNs >= Self.ackIntervalNs {
            lastReceiptNs = nowNs
            let stamp = UInt64(sessionId) << 32 | UInt64(sequence)
            send(OpalCastFrame(type: .ping, flags: Self.progress, payload: PingPongPayload(pingId: stamp).encode()))
        }
    }
}
