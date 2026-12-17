import AppKit
import Foundation
import Network
import OpalDeskCore
import Testing
import os
@testable import OpalDeskMac

/// Loopback simulates an admitted Android peer with a real OpalCast decoder/encoder
/// contract. No frontmost window, physical input, paired device or external network.
private final class PopoutLoopback: @unchecked Sendable {
    private struct State {
        var port: UInt16?
        var connections: [NWConnection] = []
        var uplink: [[OpalCastFrame]] = []
    }

    private final class Reader: @unchecked Sendable {
        private var decoder = OpalCastStreamDecoder()
        private let connection: NWConnection
        private let onFrames: @Sendable ([OpalCastFrame]) -> Void

        init(_ connection: NWConnection, onFrames: @escaping @Sendable ([OpalCastFrame]) -> Void) {
            self.connection = connection
            self.onFrames = onFrames
        }

        func read() {
            connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [self] data, _, eof, error in
                if let data {
                    decoder.append(data)
                    if let frames = try? decoder.decodeAvailableFrames() { onFrames(frames) }
                }
                if !eof && error == nil { read() }
            }
        }
    }

    private let queue = DispatchQueue(label: "popout.qa.loopback")
    private let state = OSAllocatedUnfairLock(initialState: State())
    private let listener: NWListener

    init() throws {
        let params = NWParameters.tcp
        params.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let listener = try NWListener(using: params)
        self.listener = listener
        listener.stateUpdateHandler = { [state, weak listener] phase in
            guard case .ready = phase, let port = listener?.port?.rawValue else { return }
            state.withLock { $0.port = port }
        }
        let auth = try OpalCastFrame(type: .authResult,
            payload: Data([1]) + Data(#"{"ok":true,"deviceName":"Synthetic device"}"#.utf8)).encode()
        let aac = try OpalCastFrame(type: .audioConfig,
            payload: Data([OpalCastAudioCodec.aacLC.rawValue, 0, 0, 0xbb, 0x80, 2, 0x11, 0x90])).encode()
        listener.newConnectionHandler = { [state, queue] peer in
            let slot = state.withLock {
                $0.connections.append(peer)
                $0.uplink.append([])
                return $0.connections.count - 1
            }
            peer.start(queue: queue)
            let reader = Reader(peer) { [weak peer] frames in
                state.withLock { $0.uplink[slot].append(contentsOf: frames) }
                if frames.contains(where: { $0.type == .hello }) {
                    peer?.send(content: auth + aac, completion: .idempotent)
                }
            }
            reader.read()
        }
        listener.start(queue: queue)
    }

    var port: UInt16? { state.withLock { $0.port } }
    func frames(in slot: Int) -> [OpalCastFrame] {
        state.withLock { $0.uplink.indices.contains(slot) ? $0.uplink[slot] : [] }
    }
    func cancelPeer(_ slot: Int) { state.withLock { $0.connections[slot] }.cancel() }

    func close() {
        listener.cancel()
        for peer in state.withLock({ $0.connections }) { peer.cancel() }
    }

    func sendFirstSample(to slot: Int) throws {
        // A synthetic 64×96 plain-blue H.264 IDR with SPS/PPS, no user content.
        let annexB = try #require(Data(base64Encoded:
            "AAAAAWdCwArcQ2wEQAAAAwBAAAADAIPEieAAAAABaM4PyAAAAWWIhDoRigACCrHAAEDSOAAIC8nJyddddddddddddddddddddeA="))
        let configHeader = Data([OpalCastVideoCodec.h264.rawValue, 0, 64, 0, 96, 0, 160,
                                 0, 0x0b, 0xb8, OpalCastDisplayMode.dex.rawValue])
        let config = try OpalCastFrame(type: .videoConfig, payload: configHeader + Data(annexB.prefix(34))).encode()
        let first = try OpalCastFrame(type: .videoFrame, flags: OpalCastVideoFrameFlags.keyframe.rawValue,
            payload: Data(annexB.dropFirst(34))).encode()
        state.withLock { $0.connections[slot] }.send(content: config + first, completion: .idempotent)
    }
}

@MainActor
@Suite("Standalone window continuity")
struct PopoutContinuityTests {
    private func awaitCondition(_ condition: () -> Bool, polls: Int = 240) async throws {
        for _ in 0..<polls {
            if condition() { return }
            try await Task.sleep(for: .milliseconds(10))
        }
        try #require(condition())
    }

    private func makeWindow(loopback: PopoutLoopback, autoReconnect: Bool = false) async throws -> PopoutAppController {
        try await awaitCondition { loopback.port != nil }
        let port = try #require(loopback.port)
        let storeURL = FileManager.default.temporaryDirectory.appendingPathComponent("r8-test-" + UUID().uuidString)
        let endpoint = OpalCastEndpoint(target: .hostPort(host: "127.0.0.1", port: port),
                                        security: .wiredLocalhostPlaintext, autoReconnect: autoReconnect)
        let context = PopoutConnectionContext(endpoint: endpoint, transportHint: .usb, clientId: "isolated-r8-qa",
            authToken: "", preferredCodec: .h264, targetFPS: 30, bitrateKbps: 3000,
            mapCommandToCtrl: false, audioEnabled: false)
        return PopoutAppController(appPackage: "invalid.example.r8qa", appActivity: "", appLabel: "Test",
            deviceKey: "usb:test", deviceName: "Test", connectionContext: context, trustStore: TrustStore(storageURL: storeURL))
    }

    @Test("Native live resize previews locally across pauses and commits only the final canvas")
    func nativeLiveResizeCommitsOnce() async throws {
        let peer = try PopoutLoopback()
        let window = try await makeWindow(loopback: peer)
        defer { window.close(sendDisconnect: false); peer.close() }
        var saved: [PopoutAppPreferenceChange] = []
        window.onPreferenceChanged = { saved.append($0) }
        let callbacks = window.streamBridge.makeCanvasCallbacks(isAuthenticated: { window.isAuthenticated },
            onFilesDropped: { _ in }, onDragHoverChange: { _ in }, onResize: window.handleCanvasResize,
            onLiveResize: window.handleCanvasLiveResize)
        let canvas = DisplayCanvasNSView(displayLayer: window.videoRenderer.displayLayer,
            config: DisplayCanvasConfig(videoWidth: 848, videoHeight: 1680, mapCommandToCtrl: false), callbacks: callbacks)
        canvas.frame = CGRect(origin: .zero, size: PopoutAspectPreset.phone.windowSize)
        canvas.layout()
        window.start()
        try await awaitCondition { window.isAuthenticated }
        let hello = try #require(peer.frames(in: 0).first { $0.type == .hello })
        let request = try #require(try JSONSerialization.jsonObject(with: hello.payload) as? [String: Any])
        let initial = CoordinateMapper.popoutStreamGeometry(viewSize: PopoutAspectPreset.phone.windowSize)
        #expect(request["dpi"] as? Int == initial.dpi)
        canvas.viewWillStartLiveResize()
        for size in [CGSize(width: 460, height: 720), CGSize(width: 560, height: 710), CGSize(width: 608, height: 712)] {
            canvas.frame.size = size
            canvas.layout()
            try await Task.sleep(for: .milliseconds(300))
            #expect(peer.frames(in: 0).filter { $0.type == .resizeConfig }.isEmpty)
            #expect(saved.isEmpty)
        }
        canvas.viewDidEndLiveResize()
        try await awaitCondition { peer.frames(in: 0).contains { $0.type == .resizeConfig } }
        canvas.layout()
        try await Task.sleep(for: .milliseconds(300))
        let sizes = peer.frames(in: 0).filter { $0.type == .resizeConfig }
        #expect(sizes.count == 1)
        let final = try #require(sizes.first)
        let expected = CoordinateMapper.popoutStreamGeometry(viewSize: canvas.bounds.size)
        let defaultResize = ResizeConfigPayload(width: UInt16(expected.width), height: UInt16(expected.height),
            dpi: UInt16(expected.dpi), fpsX100: 3000, bitrateKbps: 3000)
        #expect(final.payload == defaultResize.encode())
        #expect(saved == [.customWindowSize(widthPt: 608, heightPt: 712)])
        window.setCustomDpi(200)
        try await awaitCondition { peer.frames(in: 0).filter { $0.type == .resizeConfig }.count == 2 }
        let custom = try #require(peer.frames(in: 0).last { $0.type == .resizeConfig })
        let explicitResize = ResizeConfigPayload(width: UInt16(expected.width), height: UInt16(expected.height),
            dpi: 200, fpsX100: 3000, bitrateKbps: 3000)
        #expect(custom.payload == explicitResize.encode())
    }

    @Test("A floating window aspect preset leaves room for its native title bar")
    func nativeTitleBarIsNotPartOfStreamGeometry() {
        let window = NSWindow(contentRect: CGRect(x: 200, y: 180, width: 400, height: 520),
            styleMask: [.titled, .resizable, .closable], backing: .buffered, defer: true)
        let preset = PopoutAspectPreset.tablet
        let frame = preset.clampedWindowFrame(for: window, padding: 0)
        let content = window.contentRect(forFrameRect: frame)
        #expect(frame.height > content.height)
        #expect(content.width <= preset.windowSize.width)
        #expect(content.height <= preset.windowSize.height)
        if let screen = window.screen ?? NSScreen.main, screen.visibleFrame.height >= frame.height,
           screen.visibleFrame.height >= preset.windowSize.height + frame.height - content.height {
            #expect(content.height == preset.windowSize.height)
        }
    }

    @Test("An audio-only replacement waits for its own video and requests IDR after Retry or automatic reconnect")
    func firstFrameDoesNotCarryBetweenConnections() async throws {
        let peer = try PopoutLoopback()
        let window = try await makeWindow(loopback: peer, autoReconnect: true)
        defer { window.close(sendDisconnect: false); peer.close() }
        window.start()
        try await awaitCondition { window.isAuthenticated }
        try peer.sendFirstSample(to: 0)
        try await awaitCondition { !window.isShowingLoadingOverlay }
        #expect(window.videoMetrics.totalFramesDecoded == 1)

        window.retryStart()
        #expect(window.videoMetrics.totalFramesDecoded == 0)
        #expect(window.isShowingLoadingOverlay)
        try await awaitCondition { window.isAuthenticated }
        try await awaitCondition({ peer.frames(in: 1).contains { $0.type == .requestIdr } }, polls: 130)
        #expect(window.videoMetrics.totalFramesDecoded == 0)
        #expect(window.isShowingLoadingOverlay)
        try peer.sendFirstSample(to: 1)
        try await awaitCondition { !window.isShowingLoadingOverlay }
        #expect(window.videoMetrics.totalFramesDecoded == 1)

        peer.cancelPeer(1)
        try await awaitCondition { !window.isAuthenticated && window.videoMetrics.totalFramesDecoded == 0 }
        try await awaitCondition { window.isAuthenticated && peer.frames(in: 2).contains { $0.type == .hello } }
        #expect(window.isShowingLoadingOverlay)
        try await awaitCondition({ peer.frames(in: 2).contains { $0.type == .requestIdr } }, polls: 130)
        try peer.sendFirstSample(to: 2)
        try await awaitCondition { !window.isShowingLoadingOverlay }
        #expect(window.videoMetrics.totalFramesDecoded == 1)
    }
}
