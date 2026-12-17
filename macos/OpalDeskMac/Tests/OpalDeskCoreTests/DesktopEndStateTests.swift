import Foundation
import Testing
import Network
import os
@testable import OpalDeskCore

struct DesktopEndStateTests {
    @Test func onlyTerminalDexStateIsAccepted() {
        for (payload, expected) in [
            (#"{"displayMode":0,"sessionEndReason":"dex_user_exit"}"#, true),
            (#"{"displayMode":1,"sessionEndReason":"dex_user_exit"}"#, false),
            (#"{"sessionEndReason":"dex_user_exit"}"#, false),
            (#"{"displayMode":0,"sessionEndReason":"other"}"#, false),
            (#"{"displayMode":0}"#, false),
            ("invalid json", false),
        ] {
            #expect(OpalCastSession.isFinalDesktopState(Data(payload.utf8)) == expected)
        }
    }

    @Test func authenticatedDesktopEndInFinalPacketDoesNotReconnect() async throws {
        let queue = DispatchQueue(label: "cast-end-test")
        let listener = try NWListener(using: .tcp, on: .any)
        defer { listener.cancel() }
        let final = Data(#"{"displayMode":0,"sessionEndReason":"dex_user_exit"}"#.utf8)
        let auth = try OpalCastFrame(type: .authResult, payload: Data([1])).encode()
        let packet = try auth + OpalCastFrame(type: .deviceState, payload: final).encode()
        listener.newConnectionHandler = { connection in
            connection.start(queue: queue)
            connection.send(content: packet, contentContext: .finalMessage, isComplete: true,
                            completion: .contentProcessed { _ in connection.cancel() })
        }
        let port: UInt16 = try await withCheckedThrowingContinuation { continuation in
            listener.stateUpdateHandler = { state in
                if case .ready = state, let port = listener.port { continuation.resume(returning: port.rawValue) }
                if case .failed(let error) = state { continuation.resume(throwing: error) }
            }
            listener.start(queue: queue)
        }

        let observed = OSAllocatedUnfairLock(initialState: (ended: false, reconnecting: false))
        let session = OpalCastSession()
        defer { session.disconnect() }
        session.connect(to: OpalCastEndpoint(target: .hostPort(host: "127.0.0.1", port: port),
                                              security: .wiredLocalhostPlaintext, autoReconnect: true),
                        acceptsDesktopEnd: true) { event in
            switch event {
            case .frame(let frame) where frame.type == .deviceState && frame.payload == final:
                observed.withLock { $0.ended = true }
            case .stateChanged(.reconnecting):
                observed.withLock { $0.reconnecting = true }
            default: break
            }
        }
        for _ in 0..<100 {
            if observed.withLock({ $0.ended || $0.reconnecting }) { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(observed.withLock { $0.ended && !$0.reconnecting })
        #expect(session.currentState == .disconnected)
    }
}
