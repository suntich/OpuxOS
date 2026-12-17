import AppKit
import Foundation
import Observation
import OpalDeskCore
import os

/// Manages the lifecycle, video stream, input forwarding, always-on-top state, and desktop window state
/// of one standalone popout Android app window.
@MainActor
@Observable
public final class PopoutAppController: Identifiable {
    public static let customDpiOptions: [Int] = [160, 200, 240, 280, 320, 360, 400, 480]

    private enum Tuning {
        static let defaultVideoWidth: Int = 848
        static let defaultVideoHeight: Int = 1680
        static let maxBitrateKbps: Int = 10_000
        static let returnToDesktopFlushNs: UInt64 = 90_000_000
        static let presetMatchTolerancePt: CGFloat = 14
        static let screenEdgePaddingPt: CGFloat = 12
    }

    public let id = UUID()
    public let appPackage: String
    public let appActivity: String
    public var appLabel: String
    public let appUserId: Int
    public let appProfileType: String
    public let deviceKey: String
    public var deviceName: String
    public var taskId: Int

    /// A pinned destination can determine which window to close on revocation,
    /// even during reconnect. It never counts as a live, authenticated channel.
    var ownerFingerprint: String? {
        if let authenticatedFingerprint, FingerprintUtil.isValidFullHex(authenticatedFingerprint) {
            return authenticatedFingerprint
        }
        guard case .tlsPinned(let expected) = connectionContext.endpoint.security else { return nil }
        let pin = session.verifiedPeerFingerprint ?? expected
        return FingerprintUtil.isValidFullHex(pin) ? FingerprintUtil.normalize(pin) : nil
    }

    func belongsToDevice(_ fingerprint: String) -> Bool {
        guard let ownerFingerprint else { return false }
        return ownerFingerprint == FingerprintUtil.normalize(fingerprint)
    }

    public var appKey: String {
        RemoteAppInfo.formatAppKey(pkg: appPackage, userId: appUserId)
    }

    public var isSecondaryProfile: Bool {
        appUserId > 0
    }

    public var profileBadgeText: String? {
        RemoteAppInfo.profileBadgeText(userId: appUserId, profileType: appProfileType)
    }

    public let session: OpalCastSession
    public let streamBridge: StreamSessionBridge
    public let videoRenderer: VideoDisplayRenderer
    public let audioPlayer: AudioStreamPlayer
    public let screenRecorder = WindowScreenRecorder()

    public var sessionState: OpalCastSessionState = .idle
    public var isAuthenticated: Bool = false
    private(set) var authenticatedFingerprint: String?
    @ObservationIgnored private(set) var connectionGeneration: UInt64 = 0
    public var isWaitingForApproval: Bool = false
    public var isMigratingConnection: Bool = false
    public var isAudioMuted: Bool
    public var deviceState = DeviceStatePayload()
    public var videoMetrics = VideoRendererMetrics()
    public var rttMs: Double = 0
    public var errorMessage: String?

    public var isPinnedOnTop: Bool
    public var isFavorite: Bool
    public var windowOpacity: Double = DisplayPresets.popoutOpacityRange.upperBound
    public var activePreset: PopoutAspectPreset? = .phone
    public var customDpi: Int?
    public var isCompatibilityResolution: Bool
    public var mapCommandToCtrl: Bool
    public var hideLocalCursor: Bool
    public var enableEdgeNavigationGestures: Bool
    public var canReturnToDesktop: Bool
    var isNativeFullscreen = false

    public var isRecording: Bool = false
    public var recordingDurationSeconds: TimeInterval = 0
    public var toastNotice: String?
    public var toastRevealURL: URL?

    public weak var hostWindow: NSWindow?
    @ObservationIgnored let castEdgeDock = CastEdgeWindowController()
    public var onRequestClose: (() -> Void)?
    public var onPinStateChanged: ((Bool) -> Void)?
    public var onPreferenceChanged: ((PopoutAppPreferenceChange) -> Void)?
    public var onAuthTokenIssued: ((_ deviceName: String, _ fingerprint: String, _ authToken: String) -> Void)?
    public var onWriteClipboardPNG: ((Data) -> Void)?
    public var onCommittedText: ((String) -> Void)? {
        didSet { streamBridge.onCommittedText = onCommittedText }
    }

    @ObservationIgnored private var connectionContext: PopoutConnectionContext
    @ObservationIgnored private let canvasResize: PopoutCanvasResize
    @ObservationIgnored private let mediaGeneration = OSAllocatedUnfairLock(initialState: UInt64(0))
    @ObservationIgnored private var firstFrameNudgeTask: Task<Void, Never>?
    @ObservationIgnored private var firstFrameTimedOut = false
    @ObservationIgnored private var transportReadyAt = DispatchTime.now()
    private var retainedMigrationFrame = false
    @ObservationIgnored private var toastClearTask: Task<Void, Never>?
    @ObservationIgnored private var lastSentGeometry: PopoutStreamGeometry?
    @ObservationIgnored private var lastPersistedWindowSize: CGSize = PopoutAspectPreset.phone.windowSize
    @ObservationIgnored private var isClosing: Bool = false

    public init(
        appPackage: String,
        appActivity: String,
        appLabel: String,
        appUserId: Int = 0,
        appProfileType: String = "",
        deviceKey: String,
        deviceName: String,
        taskId: Int = -1,
        initialPinnedOnTop: Bool = false,
        initialWindowSize: CGSize = PopoutAspectPreset.phone.windowSize,
        initialPreference: PopoutAppPreference? = nil,
        canReturnToDesktop: Bool = false,
        connectionContext: PopoutConnectionContext,
        trustStore: TrustStore
    ) {
        let castSession = OpalCastSession(trustStore: trustStore)
        let normalizedUid = max(0, appUserId)
        self.appPackage = appPackage
        self.appActivity = appActivity
        self.appLabel = appLabel.isEmpty ? appPackage : appLabel
        self.appUserId = normalizedUid
        self.appProfileType = RemoteAppInfo.normalizeProfileType(appProfileType, userId: normalizedUid)
        self.deviceKey = deviceKey
        self.deviceName = deviceName
        self.taskId = taskId
        self.isPinnedOnTop = initialPreference?.pinnedOnTop ?? initialPinnedOnTop
        self.isFavorite = initialPreference?.isFavorite ?? false
        self.customDpi = initialPreference?.customDpi.map(PopoutCompatibilityResolution.clampCustomDpi)
        self.isCompatibilityResolution = initialPreference?.compatibilityResolution ?? false
        self.activePreset = PopoutAspectPreset.fromPreferenceKey(initialPreference?.preferredPreset)
            ?? Self.matchingPreset(for: initialWindowSize)
        self.canvasResize = PopoutCanvasResize(initialSize: initialWindowSize)
        self.lastPersistedWindowSize = initialWindowSize
        self.canReturnToDesktop = canReturnToDesktop
        self.connectionContext = connectionContext
        self.mapCommandToCtrl = connectionContext.mapCommandToCtrl
        self.hideLocalCursor = connectionContext.hideLocalCursor
        self.enableEdgeNavigationGestures = connectionContext.enableEdgeNavigationGestures
        self.isAudioMuted = !connectionContext.audioEnabled
        self.session = castSession
        self.streamBridge = StreamSessionBridge(session: castSession, logger: OpalDeskLog.popout)
        self.videoRenderer = VideoDisplayRenderer()
        let player = AudioStreamPlayer()
        player.setMuted(!connectionContext.audioEnabled)
        self.audioPlayer = player
    }

    public var currentVideoWidth: Int {
        if videoMetrics.width > 0 { return videoMetrics.width }
        if deviceState.width > 0 { return deviceState.width }
        return Tuning.defaultVideoWidth
    }

    public var currentVideoHeight: Int {
        if videoMetrics.height > 0 { return videoMetrics.height }
        if deviceState.height > 0 { return deviceState.height }
        return Tuning.defaultVideoHeight
    }

    public var isShowingLoadingOverlay: Bool {
        if errorMessage != nil { return true }
        if isMigratingConnection && retainedMigrationFrame { return false }
        return !isAuthenticated || videoMetrics.totalFramesDecoded == 0
    }

    /// Returns `true` when this popout session targets localhost on `port` (e.g., an ADB forward).
    public func isUsingLocalPort(_ port: UInt16) -> Bool {
        guard case let .hostPort(host, endpointPort) = connectionContext.endpoint.target else { return false }
        return (host == "127.0.0.1" || host == "localhost") && endpointPort == port
    }

    public func start() {
        errorMessage = nil
        firstFrameNudgeTask?.cancel()
        applyWindowPinLevel()
        videoRenderer.setCallbacks(
            onRequestIDR: { [weak session = session] in session?.send(.requestIdr()) },
            onMetricsUpdate: { [weak self] metrics in
                self?.updateVideoMetrics(metrics)
            },
            onAv1DecodeFailed: { [weak session = session] in session?.send(.av1DecodeFailed()) },
            onAv1FallbackTimeout: { [weak session = session] in session?.disconnect() }
        )
        OpalDeskLog.info("popout", "Starting standalone window pkg=\(appPackage) device=\(deviceName) pinned=\(isPinnedOnTop)")
        connectCurrentEndpoint()
    }

    public func retryStart() {
        guard !isClosing else { return }
        OpalDeskLog.info("popout", "Retrying standalone window pkg=\(appPackage)")
        isWaitingForApproval = false
        isMigratingConnection = false
        retainedMigrationFrame = false
        videoMetrics = VideoRendererMetrics()
        videoRenderer.reset()
        audioPlayer.stop()
        start()
    }

    /// Seamlessly migrates this popout window to a newly upgraded transport context (e.g. Wireless ADB -> Wi-Fi TLS).
    public func migrateConnectionContext(to newContext: PopoutConnectionContext) {
        guard !isClosing else { return }
        guard connectionContext.endpoint != newContext.endpoint || connectionContext.authToken != newContext.authToken else {
            return
        }
        OpalDeskLog.info("popout", "Migrating popout \(appPackage) to \(newContext.transportHint.rawValue)")
        connectionContext = newContext
        mapCommandToCtrl = newContext.mapCommandToCtrl
        hideLocalCursor = newContext.hideLocalCursor
        isMigratingConnection = true
        retainedMigrationFrame = videoMetrics.totalFramesDecoded > 0
        errorMessage = nil
        firstFrameNudgeTask?.cancel()
        firstFrameNudgeTask = nil
        lastSentGeometry = nil
        connectCurrentEndpoint()
    }

    // MARK: - Window & Remote Controls

    public func togglePinnedOnTop() {
        setPinnedOnTop(!isPinnedOnTop)
    }

    public func setPinnedOnTop(_ pinned: Bool) {
        isPinnedOnTop = pinned
        applyWindowPinLevel()
        onPinStateChanged?(pinned)
        onPreferenceChanged?(.pinnedOnTop(pinned))
        OpalDeskLog.info("popout", "Set always-on-top=\(pinned) for pkg=\(appPackage)")
    }

    public func toggleFavorite() {
        setFavorite(!isFavorite)
    }

    public func setFavorite(_ favorite: Bool) {
        guard isFavorite != favorite else { return }
        isFavorite = favorite
        onPreferenceChanged?(.favorite(favorite))
        showToast(favorite ? OpalL10n.text("app.popout.fav_added") : OpalL10n.text("app.popout.fav_removed"))
        OpalDeskLog.info("popout", "Set favorite=\(favorite) for pkg=\(appPackage)")
    }

    public func applyWindowPinLevel() {
        hostWindow?.level = isPinnedOnTop ? .floating : .normal
    }

    public func setWindowOpacity(_ value: Double) {
        let clamped = DisplayPresets.clampPopoutOpacity(value)
        windowOpacity = clamped
        hostWindow?.alphaValue = CGFloat(clamped)
    }

    public func setCustomDpi(_ dpi: Int?) {
        let clamped = dpi.map(PopoutCompatibilityResolution.clampCustomDpi)
        guard customDpi != clamped else { return }
        customDpi = clamped
        onPreferenceChanged?(.customDpi(clamped))
        sendCurrentResizeIfAuthenticated(reason: "dpi")
        if let clamped {
            showToast(OpalL10n.format("app.popout.custom_dpi_fmt", clamped))
        } else {
            showToast(OpalL10n.text("app.popout.auto_dpi"))
        }
    }

    public func setCompatibilityResolution(_ enabled: Bool) {
        guard isCompatibilityResolution != enabled else { return }
        isCompatibilityResolution = enabled
        onPreferenceChanged?(.compatibilityResolution(enabled))
        sendCurrentResizeIfAuthenticated(reason: "compatibility")
        showToast(enabled ? OpalL10n.text("app.popout.compat_on") : OpalL10n.text("app.popout.compat_off"))
    }

    public func applyAspectPreset(_ preset: PopoutAspectPreset) {
        castEdgeDock.restore(reduceMotion: true)
        activePreset = preset
        canvasResize.cancelPending()
        onPreferenceChanged?(.preset(preset.preferenceKey))
        if let window = hostWindow {
            let frame = preset.clampedWindowFrame(for: window, padding: Tuning.screenEdgePaddingPt)
            lastPersistedWindowSize = window.contentRect(forFrameRect: frame).size
            // Canvas layout reports the real content size after window chrome and animation.
            window.setFrame(frame, display: true, animate: true)
        } else {
            lastPersistedWindowSize = preset.windowSize
            handleCanvasResize(viewSize: preset.windowSize, backingScale: canvasResize.committed.backingScale)
        }
    }

    func cancelCanvasResizeForPreview() { canvasResize.cancelPending() }

    public func handleCanvasResize(viewSize: CGSize, backingScale: CGFloat) {
        guard !castEdgeDock.suppressesCanvasResize else { return }
        canvasResize.update(viewSize, backingScale: backingScale) { [weak self] sample in
            self?.commitCanvasResize(sample)
        }
    }

    func handleCanvasLiveResize(_ event: CanvasLiveResize) {
        canvasResize.liveResize(event) { [weak self] sample in self?.commitCanvasResize(sample) }
        if isClosing || castEdgeDock.suppressesCanvasResize { canvasResize.cancelPending() }
    }

    private func commitCanvasResize(_ sample: PopoutCanvasResize.Sample) {
        guard !isClosing, !castEdgeDock.suppressesCanvasResize else { return }
        let size = sample.viewSize
        if abs(size.width - lastPersistedWindowSize.width) > 2
            || abs(size.height - lastPersistedWindowSize.height) > 2 {
            activePreset = Self.matchingPreset(for: size)
            lastPersistedWindowSize = size
            if let activePreset {
                onPreferenceChanged?(.preset(activePreset.preferenceKey))
            } else {
                onPreferenceChanged?(.customWindowSize(
                    widthPt: Double(size.width.rounded()),
                    heightPt: Double(size.height.rounded())
                ))
            }
        }
        sendCurrentResizeIfAuthenticated(reason: "canvas")
    }

    public func toggleAudioMute() {
        isAudioMuted.toggle()
        audioPlayer.setMuted(isAudioMuted)
        streamBridge.sendSystemAction(.setAudioEnabled, arg: isAudioMuted ? 0 : 1, isAuthenticated: isAuthenticated)
        OpalDeskLog.info("popout", "Set audioMuted=\(isAudioMuted) for pkg=\(appPackage)")
    }

    public func reloadAppDPI() {
        streamBridge.sendWindowAction(.reloadAppDpi(pkg: appPackage, userId: appUserId), isAuthenticated: isAuthenticated)
    }

    public func sendAndroidBack() {
        streamBridge.sendSystemAction(.back, isAuthenticated: isAuthenticated)
    }

    public func requestIDR() {
        guard isAuthenticated else { return }
        streamBridge.sendRequestIDR()
    }

    // MARK: - Popout Window Screenshot & MP4 Recording

    public var formattedRecordingDuration: String {
        AppModel.formatRecordingDuration(recordingDurationSeconds)
    }

    public func captureScreenshot() {
        guard isAuthenticated else { return }
        let renderer = videoRenderer
        let cleanLabel = appLabel
            .replacingOccurrences(of: "/", with: "-")
            .replacingOccurrences(of: ":", with: "-")
        let prefix = "OpalDesk-\(cleanLabel)-Screenshot"
        Task { @MainActor [weak self] in
            guard let self else { return }
            guard let image = await renderer.captureCurrentFrameCGImageAsync(timeoutSeconds: 2.0) else {
                self.showToast(OpalL10n.text("app.popout.no_frame"))
                return
            }
            do {
                let savedURL = try WindowMediaCapture.saveImageToFile(image, prefix: prefix)
                if let onWriteClipboardPNG = self.onWriteClipboardPNG {
                    if let pngData = try? WindowMediaCapture.encodePNGData(from: image) {
                        onWriteClipboardPNG(pngData)
                    }
                } else {
                    _ = try? WindowMediaCapture.writeImageToClipboard(image)
                }
                self.showToast(OpalL10n.text("app.popout.screenshot_saved"), revealURL: savedURL)
            } catch {
                self.showToast(OpalL10n.format("app.popout.screenshot_failed_fmt", error.localizedDescription))
            }
        }
    }

    public func toggleRecording() {
        if isRecording {
            stopRecording()
        } else {
            startRecording()
        }
    }

    public func startRecording() {
        guard isAuthenticated, !screenRecorder.isRecording else { return }
        let cleanLabel = appLabel
            .replacingOccurrences(of: "/", with: "-")
            .replacingOccurrences(of: ":", with: "-")
        let prefix = "OpalDesk-\(cleanLabel)-Recording"
        do {
            _ = try screenRecorder.start(
                renderer: videoRenderer,
                prefix: prefix,
                format: .mp4,
                onMetricsUpdate: { [weak self] metrics in
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        self.recordingDurationSeconds = metrics.durationSeconds
                        self.isRecording = metrics.state == .waitingForKeyframe || metrics.state == .recording
                    }
                }
            )
            isRecording = true
            recordingDurationSeconds = 0
            showToast(OpalL10n.text("app.popout.rec_started"))
        } catch {
            isRecording = false
            showToast(OpalL10n.format("app.popout.rec_start_failed_fmt", error.localizedDescription))
        }
    }

    public func stopRecording() {
        guard screenRecorder.isRecording else {
            isRecording = false
            recordingDurationSeconds = 0
            return
        }
        Task { @MainActor [weak self] in
            guard let self else { return }
            do {
                let result = try await self.screenRecorder.stop()
                self.isRecording = false
                self.recordingDurationSeconds = 0
                let dur = AppModel.formatRecordingDuration(result.durationSeconds)
                self.showToast(OpalL10n.format("app.popout.rec_saved_fmt", dur), revealURL: result.url)
            } catch {
                self.isRecording = false
                self.recordingDurationSeconds = 0
                self.showToast(OpalL10n.format("app.popout.rec_stop_failed_fmt", error.localizedDescription))
            }
        }
    }

    private func stopRecordingIfNeededOnDisconnect() {
        guard screenRecorder.isRecording else {
            isRecording = false
            recordingDurationSeconds = 0
            return
        }
        if screenRecorder.currentMetrics.videoFrameCount > 0 {
            stopRecording()
        } else {
            screenRecorder.cancel()
            isRecording = false
            recordingDurationSeconds = 0
        }
    }

    public func showToast(_ message: String, revealURL: URL? = nil, durationSeconds: Double = 3.2) {
        toastClearTask?.cancel()
        toastNotice = message
        toastRevealURL = revealURL
        let duration = revealURL != nil ? max(durationSeconds, 5.5) : durationSeconds
        toastClearTask = Task { [weak self] in
            guard await sleepCancellable(nanoseconds: UInt64(duration * 1_000_000_000)) else { return }
            self?.toastNotice = nil
            self?.toastRevealURL = nil
        }
    }

    func exitNativeFullscreen() {
        guard let window = hostWindow, window.styleMask.contains(.fullScreen) else { return }
        window.toggleFullScreen(nil)
    }

    public func returnToDesktop() {
        guard !isClosing else { return }
        Task { [weak self] in
            guard let self else { return }
            if self.isAuthenticated {
                self.streamBridge.sendWindowAction(
                    .returnToDesktop(pkg: self.appPackage, taskId: self.taskId, userId: self.appUserId),
                    isAuthenticated: true
                )
                guard await sleepCancellable(nanoseconds: Tuning.returnToDesktopFlushNs) else { return }
            }
            self.close(sendDisconnect: false)
        }
    }

    public func close(sendDisconnect: Bool = true) {
        guard !isClosing else { return }
        isClosing = true
        mediaGeneration.withLock { $0 &+= 1 }
        canvasResize.cancelPending()
        firstFrameNudgeTask?.cancel()
        firstFrameNudgeTask = nil
        toastClearTask?.cancel()
        toastClearTask = nil
        if screenRecorder.isRecording {
            screenRecorder.cancel()
        }
        isRecording = false
        recordingDurationSeconds = 0

        if sendDisconnect {
            streamBridge.sendSystemAction(.disconnect, isAuthenticated: isAuthenticated)
        }
        session.disconnect()
        videoRenderer.reset()
        audioPlayer.stop()
        isAuthenticated = false
        isWaitingForApproval = false
        isMigratingConnection = false
        OpalDeskLog.info("popout", "Closed standalone window pkg=\(appPackage)")

        let callback = onRequestClose
        onRequestClose = nil
        callback?()
    }

    // MARK: - Private Stream Pipeline

    private func connectCurrentEndpoint() {
        connectionGeneration &+= 1
        let generation = connectionGeneration
        mediaGeneration.withLock { $0 = generation }
        resetTransportState()
        let playback = StreamSessionBridge.makeMediaRouter(videoRenderer: videoRenderer, audioPlayer: audioPlayer)
        let preserveFrame = retainedMigrationFrame
        session.connect(to: connectionContext.endpoint) {
            [weak self, weak session, videoRenderer, audioPlayer, mediaGeneration] event in
            guard mediaGeneration.withLock({ $0 == generation }), let session else { return }
            let transport = session.connectedGeneration
            // Reset synchronously on the serial receive path BEFORE new VIDEO_CONFIG
            // or samples can be queued, including Network.framework auto-reconnects.
            if case .stateChanged(.connected) = event {
                videoRenderer.reset(removingDisplayedImage: !preserveFrame)
                audioPlayer.stop()
            }
            if case .frame(let frame) = event {
                guard transport != nil else { return }
                if playback(frame) { return }
            }
            DispatchQueue.main.async { [weak self] in
                guard let self, self.connectionGeneration == generation,
                      transport == nil || session.connectedGeneration == transport else { return }
                self.handleSessionEvent(event)
            }
        }
    }

    private func handleSessionEvent(_ event: OpalCastSessionEvent) {
        guard !isClosing else { return }
        switch event {
        case .stateChanged(let newState):
            sessionState = newState
            if newState != .connected { resetTransportState() }
            switch newState {
            case .connected:
                transportReadyAt = .now()
                sendStandaloneHello()
            case .failed(let message):
                stopRecordingIfNeededOnDisconnect()
                audioPlayer.stop()
                isAuthenticated = false
                isWaitingForApproval = false
                isMigratingConnection = false
                errorMessage = message
                OpalDeskLog.warn("popout", "Standalone window failed pkg=\(appPackage): \(message)")
            case .disconnected:
                if !isMigratingConnection {
                    stopRecordingIfNeededOnDisconnect()
                    audioPlayer.stop()
                    isAuthenticated = false
                    isWaitingForApproval = false
                }
            default:
                break
            }
        case .rttUpdated(let rtt):
            rttMs = rtt
        case .frame(let frame):
            handleControlFrame(frame)
        case .error(let err):
            if case .certificateFingerprintMismatch = err {
                isMigratingConnection = false
                isWaitingForApproval = false
                errorMessage = err.localizedDescription
                OpalDeskLog.error("popout", "Standalone TLS mismatch pkg=\(appPackage): \(err.localizedDescription)")
            }
        case .verifiedPeerFingerprint:
            break
        }
    }

    private func sendStandaloneHello() {
        let sample = canvasResize.committed
        let geom = computeStreamGeometry(viewSize: sample.viewSize,
                                         backingScale: hostWindow?.backingScaleFactor ?? sample.backingScale)
        lastSentGeometry = geom
        isWaitingForApproval = connectionContext.transportHint == .wifiTls && connectionContext.authToken.isEmpty

        streamBridge.sendHello(HelloPayload(
            clientName: StreamSessionBridge.localClientName,
            clientId: connectionContext.clientId,
            preferredCodec: connectionContext.preferredCodec.supportedPreferredName,
            width: geom.width,
            height: geom.height,
            dpi: geom.dpi,
            fps: DisplayPresets.requestedFPS(connectionContext.targetFPS),
            bitrateKbps: min(connectionContext.bitrateKbps, Tuning.maxBitrateKbps),
            displayMode: Int(OpalCastDisplayMode.dex.rawValue),
            audioEnabled: !isAudioMuted,
            authToken: connectionContext.authToken,
            transportHint: connectionContext.transportHint.rawValue,
            sessionRole: OpalCastSessionRole.standaloneApp.rawValue,
            appPackage: appPackage,
            appActivity: appActivity,
            appUserId: appUserId > 0 ? appUserId : nil
        ))
    }

    private func handleControlFrame(_ frame: OpalCastFrame) {
        switch frame.type {
        case .authResult:
            guard let auth = StreamSessionBridge.decodePayload("popout AUTH_RESULT", logger: OpalDeskLog.popout, {
                try AuthResultPayload.decode(from: frame.payload)
            }) else { return }
            isWaitingForApproval = false
            if auth.ok {
                let fp = session.verifiedPeerFingerprint ?? auth.certFingerprint
                if deviceKey.hasPrefix(PopoutDeviceKey.adbPrefix) {
                    let serial = String(deviceKey.dropFirst(PopoutDeviceKey.adbPrefix.count))
                    authenticatedFingerprint = AppModel.adbManagementID(serial: serial, fingerprint: fp)
                } else {
                    authenticatedFingerprint = FingerprintUtil.normalize(fp)
                }
                let firstAuth = !isAuthenticated
                isAuthenticated = true
                errorMessage = nil
                if !auth.deviceName.isEmpty {
                    deviceName = auth.deviceName
                }
                if auth.permanent && !auth.authToken.isEmpty {
                    onAuthTokenIssued?(deviceName, fp, auth.authToken)
                }
                sendCurrentResizeIfAuthenticated(reason: "authenticated")
                if firstAuth && videoMetrics.totalFramesDecoded == 0 {
                    OpalDeskLog.info("popout", "Standalone authenticated transport=\(session.connectedGeneration ?? 0) elapsedMs=\(transportElapsedMs)")
                    startFirstFrameNudge()
                }
            } else {
                isAuthenticated = false
                isMigratingConnection = false
                errorMessage = auth.message.isEmpty ? OpalL10n.text("app.popout.auth_failed") : auth.message
                OpalDeskLog.warn("popout", "Standalone auth rejected pkg=\(appPackage): \(errorMessage ?? "")")
            }

        case .deviceState:
            guard let state = StreamSessionBridge.decodePayload("popout DEVICE_STATE", logger: OpalDeskLog.popout, {
                try DeviceStatePayload.decode(from: frame.payload)
            }) else { return }
            deviceState = state
            if !state.topAppLabel.isEmpty && (appLabel.isEmpty || appLabel == appPackage) {
                appLabel = state.topAppLabel
            }

        default:
            break
        }
    }

    private var transportElapsedMs: UInt64 {
        (DispatchTime.now().uptimeNanoseconds - transportReadyAt.uptimeNanoseconds) / 1_000_000
    }

    private func resetTransportState() {
        isAuthenticated = false
        authenticatedFingerprint = nil
        lastSentGeometry = nil
        deviceState = DeviceStatePayload()
        videoMetrics = VideoRendererMetrics()
        firstFrameNudgeTask?.cancel()
        firstFrameNudgeTask = nil
        if firstFrameTimedOut { errorMessage = nil }
        firstFrameTimedOut = false
    }

    private func updateVideoMetrics(_ metrics: VideoRendererMetrics) {
        let needsFirstFrame = videoMetrics.totalFramesDecoded == 0
        videoMetrics = metrics
        guard metrics.totalFramesDecoded > 0 else { return }
        if needsFirstFrame {
            OpalDeskLog.info("popout", "Standalone first sample transport=\(session.connectedGeneration ?? 0) elapsedMs=\(transportElapsedMs)")
        }
        isMigratingConnection = false
        retainedMigrationFrame = false
        firstFrameNudgeTask?.cancel()
        firstFrameNudgeTask = nil
        if firstFrameTimedOut {
            errorMessage = nil
            firstFrameTimedOut = false
        }
    }

    private func startFirstFrameNudge() {
        guard let transport = session.connectedGeneration else { return }
        firstFrameNudgeTask?.cancel()
        firstFrameNudgeTask = PopoutFirstFrameWatch.start(pending: { [weak self] in
            guard let self else { return false }
            return self.isAuthenticated && !self.isClosing && self.session.connectedGeneration == transport
                && self.videoMetrics.totalFramesDecoded == 0
        }, requestKeyframe: { [weak session] in
            _ = session?.sendDeviceFrame(.requestIdr(), generation: transport)
        }, timeout: { [weak self] in
            guard let self else { return }
            self.firstFrameTimedOut = true
            self.errorMessage = OpalL10n.text("app.popout.start_timeout")
            OpalDeskLog.warn("popout", "Standalone video not ready transport=\(transport) elapsedMs=\(self.transportElapsedMs)")
        })
    }

    private func computeStreamGeometry(viewSize: CGSize, backingScale: CGFloat) -> PopoutStreamGeometry {
        let pref = PopoutAppPreference(
            preferredPreset: activePreset?.preferenceKey,
            pinnedOnTop: isPinnedOnTop,
            customDpi: customDpi,
            compatibilityResolution: isCompatibilityResolution
        )
        return PopoutCompatibilityResolution.resolveStreamGeometry(
            preference: pref,
            viewSize: viewSize,
            backingScale: backingScale
        )
    }

    private func sendCurrentResizeIfAuthenticated(reason: String) {
        guard isAuthenticated, !isClosing else { return }
        let sample = canvasResize.committed
        let geom = computeStreamGeometry(viewSize: sample.viewSize,
                                         backingScale: hostWindow?.backingScaleFactor ?? sample.backingScale)
        guard lastSentGeometry != geom else { return }
        lastSentGeometry = geom
        OpalDeskLog.info("popout", "Standalone geometry generation=\(connectionGeneration) reason=\(reason) "
            + "\(geom.width)x\(geom.height)@\(geom.dpi)dpi")
        streamBridge.sendResize(
            width: geom.width,
            height: geom.height,
            dpi: geom.dpi,
            fps: DisplayPresets.requestedFPS(connectionContext.targetFPS),
            bitrateKbps: min(connectionContext.bitrateKbps, Tuning.maxBitrateKbps)
        )
    }

    private static func matchingPreset(for size: CGSize) -> PopoutAspectPreset? {
        PopoutAspectPreset.allCases.first { preset in
            abs(size.width - preset.windowSize.width) <= Tuning.presetMatchTolerancePt
                && abs(size.height - preset.windowSize.height) <= Tuning.presetMatchTolerancePt
        }
    }
}
