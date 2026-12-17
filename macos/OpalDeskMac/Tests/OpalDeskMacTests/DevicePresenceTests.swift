import Foundation
import Network
import os
import Testing
@testable import OpalDeskCore
@testable import OpalDeskMac

struct DevicePresenceTests {
    let phone = String(repeating: "ab", count: 32)
    let name = "OpalDesk-Phone"

    func snapshot(_ state: CompanionConnectionState) -> DeviceConnectionRegistry.Snapshot {
        .init(id: phone, name: name, state: state)
    }

    @Test func pendingCompanionIsNotOfflineOrOnline() throws {
        let phases: [(CompanionConnectionState, String)] = [
            (.connecting(deviceName: name), "连接中"),
            (.authenticating(deviceName: name), "认证中"),
            (.reconnecting(deviceName: name, attempt: 2), "重连中")
        ]
        for (phase, label) in phases {
            let presence = DevicePresence(background: [snapshot(phase)], casts: [])
            let row = try #require(presence.row(for: phone))
            #expect(row.label(language: .zhHans) == label)
            #expect(presence.onlineCount == 0)
            #expect(presence.pendingCount == 1)
            #expect(presence.summary(language: .zhHans) == "1 台设备连接中")
            #expect(!row.label(language: .en).hasPrefix("files.device."))
        }
    }

    @Test func mainAndPopoutsAreOneOnlineHostWhileCompanionConnects() throws {
        let cast = try #require(DevicePresence.Cast(fingerprint: phone.uppercased(), name: name,
                                                   authenticated: true, state: .connected))
        let state = CompanionConnectionState.connecting(deviceName: name)
        let presence = DevicePresence(background: [snapshot(state)], casts: [cast, cast, cast])
        #expect(presence.rows.count == 1)
        #expect(presence.summary(language: .zhHans) == "1 台设备在线")
        let row = try #require(presence.row(for: phone))
        #expect(row.companion?.isConnected == false)
        #expect(row.label(language: .zhHans) == "投屏中 · 随行连接中")
        #expect(row.label(language: .en) == "Casting · Companion: Connecting")
        let noBackground = DevicePresence(background: [], casts: [cast])
        #expect(noBackground.onlineCount == 1)
        #expect(noBackground.rows.first?.companion == nil)
        #expect(noBackground.rows.first?.label(language: .zhHans) == "正在投屏")
        let both = DevicePresence(background: [snapshot(.connected(deviceName: name))], casts: [cast])
        #expect(both.onlineCount == 1)
        #expect(both.rows.first?.label(language: .zhHans) == "投屏中 · 随行在线")
    }

    @Test func exactIdentityOnlyAndNoStaleCastAfterDisconnect() throws {
        let other = String(phone.prefix(16)) + String(repeating: "cc", count: 24)
        let cast = try #require(DevicePresence.Cast(fingerprint: other, name: name, authenticated: true, state: .connected))
        let pending = snapshot(.connecting(deviceName: name))
        let presence = DevicePresence(background: [pending], casts: [cast])
        #expect(presence.rows.count == 2)
        #expect(presence.row(for: phone)?.isCasting == false)
        #expect(presence.summary(language: .zhHans) == "1 台在线 · 1 台连接中")
        #expect(DevicePresence.Cast(fingerprint: PopoutDeviceKey.fingerprint(phone), name: name,
                                    authenticated: true, state: .connected) == nil)
        #expect(DevicePresence.Cast(fingerprint: phone, name: name, authenticated: false, state: .connected) == nil)
        for state in [OpalCastSessionState.reconnecting(attempt: 1), .idle, .connecting, .failed("lost"), .disconnected] {
            #expect(DevicePresence.Cast(fingerprint: phone, name: name, authenticated: true, state: state) == nil)
        }
        let failed = DevicePresence(background: [snapshot(.failed("timeout"))], casts: [])
        #expect(failed.summary(language: .zhHans) == "连接失败")
        #expect(failed.rows.first?.label(language: .zhHans) == "连接失败")
        let disconnected = DevicePresence(background: [snapshot(.disconnected)], casts: [])
        #expect(disconnected.onlineCount == 0)
        #expect(disconnected.rows.first?.label(language: .zhHans) == "离线")
    }
}

extension DevicePresenceTests {
    @MainActor
    @Test("A real standalone session contributes the full authenticated fingerprint until transport loss")
    func popoutSessionLifecycle() async throws {
        let queue = DispatchQueue(label: "popout.presence.loopback")
        let peer = OSAllocatedUnfairLock<NWConnection?>(initialState: nil)
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let listener = try NWListener(using: parameters)
        let readyPort = OSAllocatedUnfairLock<UInt16?>(initialState: nil)
        listener.stateUpdateHandler = { [weak listener] state in
            guard case .ready = state, let port = listener?.port?.rawValue, port != 0 else { return }
            readyPort.withLock { $0 = port }
        }
        listener.newConnectionHandler = { connection in
            peer.withLock { $0 = connection }
            connection.start(queue: queue)
        }
        listener.start(queue: queue)
        defer {
            peer.withLock { $0 }?.cancel()
            listener.cancel()
        }
        for _ in 0..<200 {
            if readyPort.withLock({ $0 != nil }) { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        let port = try #require(readyPort.withLock { $0 })
        let endpoint = OpalCastEndpoint(target: .hostPort(host: "127.0.0.1", port: port),
                                        security: .wiredLocalhostPlaintext, autoReconnect: true)
        let context = PopoutConnectionContext(endpoint: endpoint, transportHint: .usb, clientId: "presence-test",
            authToken: "", preferredCodec: .hevc, targetFPS: 30, bitrateKbps: 3000, mapCommandToCtrl: false, audioEnabled: false)
        let store = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: store) }
        let window = PopoutAppController(appPackage: "test.present", appActivity: "", appLabel: "Test",
            deviceKey: PopoutDeviceKey.fingerprint(phone), deviceName: name,
            connectionContext: context, trustStore: TrustStore(storageURL: store))
        defer { window.close(sendDisconnect: false) }
        window.start()
        for _ in 0..<250 {
            if window.sessionState == .connected && peer.withLock({ $0 != nil }) { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        let current = try #require(peer.withLock { $0 })
        #expect(window.sessionState == .connected)
        #expect(!window.isAuthenticated)
        #expect(window.authenticatedFingerprint == nil)
        let payload = Data([1]) + (try JSONSerialization.data(withJSONObject: [
            "ok": true, "deviceName": name, "certFingerprint": phone
        ]))
        let auth = try OpalCastFrame(type: .authResult, payload: payload).encode()
        current.send(content: auth, completion: .contentProcessed { _ in })
        for _ in 0..<200 {
            if window.isAuthenticated { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(window.isAuthenticated)
        #expect(window.authenticatedFingerprint == phone)
        #expect(window.belongsToDevice(phone.uppercased()))
        #expect(!window.belongsToDevice(String(phone.prefix(16))))
        #expect(!window.belongsToDevice(String(phone.prefix(16)) + String(repeating: "cc", count: 24)))
        let cast = try #require(DevicePresence.Cast(fingerprint: window.authenticatedFingerprint, name: window.deviceName,
                                                    authenticated: window.isAuthenticated, state: window.sessionState))
        let presence = DevicePresence(background: [snapshot(.authenticating(deviceName: name))], casts: [cast])
        #expect(presence.rows.count == 1 && presence.onlineCount == 1)
        #expect(presence.rows.first?.label(language: .zhHans) == "投屏中 · 随行认证中")
        current.cancel()
        for _ in 0..<200 {
            if !window.isAuthenticated { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(!window.isAuthenticated)
        #expect(window.authenticatedFingerprint == nil)
    }
}
