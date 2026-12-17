import Foundation
import Network
import Testing
import os
@testable import OpalDeskCore

/// Exercise actual Network.framework connections. The listener never leaves
/// loopback and deliberately handles no real phone data or trust records.
private final class SilentPhone: Sendable {
    let queue = DispatchQueue(label: "companion.handshake.tests")
    let listener: NWListener
    let clients = OSAllocatedUnfairLock(initialState: [NWConnection]())
    let readyPort = OSAllocatedUnfairLock<UInt16?>(initialState: nil)
    let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    let device = TrustedDevice(id: "test", deviceName: "Phone", certFingerprint: String(repeating: "ab", count: 32), authToken: "test-token")

    init() throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
        listener.stateUpdateHandler = { [weak self] state in
            guard let self, case .ready = state, let port = self.listener.port?.rawValue, port != 0 else { return }
            self.readyPort.withLock { $0 = port }
        }
        listener.newConnectionHandler = { [weak self] client in
            guard let self else { client.cancel(); return }
            self.clients.withLock { $0.append(client) }
            client.start(queue: self.queue)
        }
        listener.start(queue: queue)
    }

    func endpoint(tls: Bool) async throws -> OpalCastEndpoint {
        for _ in 0..<200 {
            if let port = readyPort.withLock({ $0 }) {
                let security: OpalCastTransportSecurity = tls ?
                    .tlsPinned(expectedFingerprint: device.certFingerprint) : .wiredLocalhostPlaintext
                return OpalCastEndpoint(target: .hostPort(host: "127.0.0.1", port: port),
                                        security: security, autoReconnect: true)
            }
            try await Task.sleep(for: .milliseconds(10))
        }
        throw OpalCastSessionError.probeTimedOut
    }

    func stop() {
        listener.cancel()
        for client in clients.withLock({ $0 }) { client.cancel() }
        try? FileManager.default.removeItem(at: directory)
    }

    func manager() throws -> CompanionConnectionManager {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let store = TrustStore(storageURL: directory.appendingPathComponent("test.json"))
        try store.upsert(device)
        let session = OpalCastSession(trustStore: store, handshakeDeadline: .milliseconds(600))
        let manager = CompanionConnectionManager(trustStore: store, transport: session,
            notificationBridge: NotificationBridgeManager(notificationCenter: NoopLocalNotificationCenter()),
            mediaBridge: MediaRemoteBridge(backend: NoopNowPlayingBackend()), baseBackoffSeconds: 0.15)
        manager.setDeviceManagementTarget(device.certFingerprint)
        return manager
    }

    func waitFor(_ predicate: () -> Bool) async throws {
        for _ in 0..<300 {
            if predicate() { return }
            try await Task.sleep(for: .milliseconds(10))
        }
        throw OpalCastSessionError.probeTimedOut
    }
}

struct CompanionHandshakeTests {
    @Test func dashboardDataAndDialStayOnTheAuthenticatedCompanionLease() async throws {
        let phone = try SilentPhone()
        defer { phone.stop() }
        let manager = try phone.manager()
        defer { manager.disconnect() }
        let id = phone.device.certFingerprint
        let endpoint = try await phone.endpoint(tls: false)
        manager.connect(to: phone.device, endpoint: endpoint)
        try await phone.waitFor { manager.connectionState == .authenticating(deviceName: "Phone") }
        #expect(manager.captureDashboard(id) == nil)
        let peer = try #require(phone.clients.withLock { $0.last })
        let collector = DashboardOutgoingFrames()
        collector.collect(from: peer)

        let auth = try OpalCastFrame(type: .authResult, payload: Data([1])).encode()
        peer.send(content: auth, completion: .contentProcessed { _ in })
        try await phone.waitFor { manager.captureDashboard(id) != nil }
        let initial = try #require(manager.captureDashboard(id))
        #expect(initial.notifications == nil)
        #expect(initial.canDial == nil)
        #expect(!manager.dialFromDashboard("5550100", fingerprint: id, generation: initial.generation))
        #expect(manager.captureDashboard(String(id.prefix(16))) == nil)
        let other = String(id.prefix(16)) + String(repeating: "ef", count: 24)
        #expect(manager.captureDashboard(other) == nil)

        let content = Data(#"{"batteryPct":88,"chargingState":0,"networkType":"wifi"}"#.utf8)
        let frames = [
            OpalCastFrame(type: .deviceState, payload: content),
            OpalCastFrame(type: .notificationEvent, payload: try NotificationEventPayload(action: .snapshot, items: []).encode()),
            OpalCastFrame(type: .callState, payload: try CallStatePayload(canDial: true).encode())
        ]
        for frame in frames { peer.send(content: try frame.encode(), completion: .contentProcessed { _ in }) }
        try await phone.waitFor {
            let current = manager.captureDashboard(id)
            return current?.deviceState.batteryPct == 88 && current?.notifications == [] && current?.canDial == true
        }
        #expect(!manager.dialFromDashboard("5550100", fingerprint: other, generation: initial.generation))
        #expect(!manager.dialFromDashboard("5550100", fingerprint: id, generation: initial.generation &+ 1))
        #expect(manager.dialFromDashboard("5550101", fingerprint: id, generation: initial.generation))
        try await phone.waitFor { collector.dialedNumbers() == ["5550101"] }
        manager.disconnect()
        #expect(manager.captureDashboard(id) == nil)
        #expect(!manager.dialFromDashboard("5550100", fingerprint: id, generation: initial.generation))
    }

    @Test func stalledTlsReleasesAttemptAndHonorsBackoff() async throws {
        let phone = try SilentPhone()
        defer { phone.stop() }
        let manager = try phone.manager()
        defer { manager.disconnect() }
        let endpoint = try await phone.endpoint(tls: true)
        manager.connect(to: phone.device, endpoint: endpoint)
        try await phone.waitFor { phone.clients.withLock { !$0.isEmpty } }
        #expect(manager.connectionState == .connecting(deviceName: "Phone"))
        try await phone.waitFor { !manager.connectionState.isActiveOrAttempting }
        #expect(manager.connectionState == .failed(OpalL10n.text("app.companion.timeout")))
        #expect(!manager.isAuthenticated)
        manager.retryPinnedDeviceIfEligible()
        #expect(!manager.connectionState.isActiveOrAttempting)
        try await Task.sleep(for: .milliseconds(200))
        manager.retryPinnedDeviceIfEligible()
        try await phone.waitFor { phone.clients.withLock { $0.count == 2 } }
        manager.disconnect()
        try await Task.sleep(for: .milliseconds(725))
        manager.retryPinnedDeviceIfEligible()
        #expect(manager.connectionState == .disconnected)
        #expect(phone.clients.withLock { $0.count == 2 })
    }

    @Test func missingAuthResponseDoesNotHangOnReadySocket() async throws {
        let phone = try SilentPhone()
        defer { phone.stop() }
        let manager = try phone.manager()
        defer { manager.disconnect() }
        let endpoint = try await phone.endpoint(tls: false)
        manager.connect(to: phone.device, endpoint: endpoint)
        try await phone.waitFor { manager.connectionState == .authenticating(deviceName: "Phone") }
        try await phone.waitFor { !manager.connectionState.isActiveOrAttempting }
        #expect(manager.connectionState == .failed(OpalL10n.text("app.companion.timeout")))
        #expect(manager.transport.currentState == .failed(OpalL10n.text("app.companion.timeout")))
        #expect(manager.openDeviceFileChannel(fingerprint: phone.device.certFingerprint) == nil)
    }

    @Test func supersededDeadlineAndCurrentDeadlineCannotCloseAuthenticatedSession() async throws {
        let phone = try SilentPhone()
        defer { phone.stop() }
        let manager = try phone.manager()
        defer { manager.disconnect() }
        let endpoint = try await phone.endpoint(tls: false)
        manager.connect(to: phone.device, endpoint: endpoint)
        try await phone.waitFor { manager.connectionState == .authenticating(deviceName: "Phone") }
        manager.connect(to: phone.device, endpoint: endpoint)
        try await phone.waitFor {
            manager.connectionState == .authenticating(deviceName: "Phone") && phone.clients.withLock { $0.count == 2 }
        }
        let current = try #require(phone.clients.withLock { $0.last })
        let auth = try OpalCastFrame(type: .authResult, payload: Data([1])).encode()
        current.send(content: auth, completion: .contentProcessed { _ in })
        try await phone.waitFor { manager.isAuthenticated }
        try await Task.sleep(for: .milliseconds(725))
        #expect(manager.transport.currentState == .connected)
        #expect(manager.connectionState == .connected(deviceName: "Phone"))
        #expect(manager.openDeviceFileChannel(fingerprint: phone.device.certFingerprint)?.isConnected == true)
    }
}

private final class DashboardOutgoingFrames: Sendable {
    private struct State {
        var decoder = OpalCastStreamDecoder()
        var numbers: [String] = []
    }
    private let state = OSAllocatedUnfairLock(initialState: State())

    func collect(from connection: NWConnection) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self, weak connection] data, _, end, error in
            guard let self else { return }
            if let data {
                self.state.withLock { state in
                    state.decoder.append(data)
                    let frames = (try? state.decoder.decodeAvailableFrames()) ?? []
                    for frame in frames where frame.type == .callAction {
                        if let action = try? CallActionPayload.decode(from: frame.payload),
                           action.op == .dial, let number = action.number {
                            state.numbers.append(number)
                        }
                    }
                }
            }
            if !end, error == nil, let connection { self.collect(from: connection) }
        }
    }

    func dialedNumbers() -> [String] { state.withLock { $0.numbers } }
}
