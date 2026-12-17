import Foundation
import Network
import OpalDeskCore
import Testing
import os
@testable import OpalDeskMac

@MainActor
struct RemoteAppCatalogFetcherTests {
    @Test("A catalog EOF after the first list clears the picker and releases the session")
    func releasesSubscriptionOnEOF() async throws {
        let auth = Data([1]) + Data(#"{"ok":true,"deviceName":"Phone"}"#.utf8)
        let authFrame = try OpalCastFrame(type: .authResult, payload: auth).encode()
        let apps = try OpalCastFrame(type: .appList, payload: Data(#"{"apps":[]}"#.utf8)).encode()
        let queue = DispatchQueue(label: "catalog.test.loopback")
        let connection = OSAllocatedUnfairLock<NWConnection?>(initialState: nil)
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let listener = try NWListener(using: params)
        let readyPort = OSAllocatedUnfairLock<UInt16?>(initialState: nil)
        listener.stateUpdateHandler = { [weak listener] state in
            if case .ready = state, let port = listener?.port?.rawValue, port != 0 {
                readyPort.withLock { $0 = port }
            }
        }
        listener.newConnectionHandler = { peer in
            connection.withLock { $0 = peer }
            peer.start(queue: queue)
            peer.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { _, _, _, _ in
                peer.send(content: authFrame + apps, completion: .idempotent)
            }
        }
        listener.start(queue: queue)
        defer {
            connection.withLock { $0 }?.cancel()
            listener.cancel()
        }
        for _ in 0..<200 {
            if readyPort.withLock({ $0 != nil }) { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        let port = try #require(readyPort.withLock { $0 })
        let endpoint = OpalCastEndpoint(target: .hostPort(host: "127.0.0.1", port: port),
                                        security: .wiredLocalhostPlaintext, autoReconnect: false)
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: url) }
        let fetcher = RemoteAppCatalogFetcher()
        defer { fetcher.cancel() }
        let deadline = Task { @MainActor in
            try await Task.sleep(for: .seconds(5))
            Issue.record("Loopback catalog failed to load, state: \(String(describing: fetcher.activeSession?.currentState))")
            fetcher.cancel()
        }
        defer { deadline.cancel() }
        var disconnects = 0
        let result = try await fetcher.fetchApps(
            endpoint: endpoint, transportHint: .usb, clientId: "catalog-test",
            authToken: "", trustStore: TrustStore(storageURL: url),
            onUpdate: { _ in }, onDisconnected: { disconnects += 1 }, onStatus: { _ in })
        #expect(result.deviceName == "Phone")
        let released = { [weak session = fetcher.activeSession] in session == nil }
        #expect(!released())
        connection.withLock { $0 }?.cancel()
        for _ in 0..<200 {
            if disconnects > 0 && released() { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(disconnects == 1)
        #expect(fetcher.activeSession == nil)
        #expect(released())
    }
}
