import AppKit
import OpalDeskCore
import Foundation
import os

// MARK: - Popout Windows, Display Controls & File Transfers

extension AppModel {
    // MARK: - Window Layout & Input Engine Controls (`0x2B WINDOW_ACTION`)

    public func launchApp(_ app: RemoteAppInfo, mode: OpalCastLaunchMode = .adaptive, slot: Int = 0) {
        streamBridge.sendWindowAction(
            .launchApp(pkg: app.pkg, cls: app.cls, mode: mode, slot: slot, userId: app.userId),
            isAuthenticated: isAuthenticated
        )
    }

    public func reloadCurrentAppDPI() {
        let pkg = deviceState.topAppPackage.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !pkg.isEmpty else {
            showToast(OpalL10n.text("app.controls.no_dpi_app"))
            return
        }
        streamBridge.sendWindowAction(.reloadAppDpi(pkg: pkg), isAuthenticated: isAuthenticated)
        let name = deviceState.topAppLabel.isEmpty ? pkg : deviceState.topAppLabel
        showToast(OpalL10n.format("app.controls.reloading_dpi_fmt", name))
    }

    var canUseWorkspaceQuick: Bool {
        isAuthenticated && displayMode == .dex && workspaceQuick.available
    }

    var canExitRemoteFullscreen: Bool {
        isAuthenticated && displayMode == .dex && !deviceState.fullscreenWindowTitle.isEmpty
    }

    func sendWorkspaceQuick(_ request: WorkspaceQuickRequest) -> Bool {
        guard canUseWorkspaceQuick else { return false }
        return streamBridge.sendWorkspaceQuick(request)
    }

    public func setInputBackend(_ backend: OpalCastInputBackend) {
        preferences.inputBackend = backend
        streamBridge.sendWindowAction(.setInputBackend(backend), isAuthenticated: isAuthenticated)
        if isAuthenticated { showToast(OpalL10n.format("app.controls.input_switched_fmt", backend.displayName)) }
    }

    // MARK: - Display & System Controls

    func handleCanvasLiveResize(_ phase: CanvasLiveResize) {
        switch phase {
        case .began:
            isMainCanvasLiveResizing = true
            resizeDebounceTask?.cancel()
        case let .ended(size, scale):
            isMainCanvasLiveResizing = false
            handleCanvasResize(viewSize: size, backingScale: scale)
        }
    }

    public func handleCanvasResize(viewSize: CGSize, backingScale: CGFloat) {
        guard !isMainCanvasLiveResizing, !mainCastEdgeDock.suppressesCanvasResize,
              viewSize.width.isFinite, viewSize.height.isFinite, backingScale.isFinite,
              viewSize.width >= Tuning.minCanvasDimension, viewSize.height >= Tuning.minCanvasDimension else { return }
        guard viewSize != lastCanvasSize || backingScale != lastBackingScale else { return }
        lastCanvasSize = viewSize
        lastBackingScale = backingScale
        scheduleReceiverCanvasResize()
    }

    func updateCastVideoMode(_ mode: OpalCastDisplayMode) {
        displayMode = mode
        if mode == .dex { scheduleReceiverCanvasResize() }
    }

    private func scheduleReceiverCanvasResize() {
        guard followsLiveReceiverCanvas, isAuthenticated, let transport = session.connectedGeneration else { return }
        resizeDebounceTask?.cancel()
        resizeDebounceTask = Task { [weak self] in
            guard await sleepCancellable(nanoseconds: Tuning.resizeDebounceNs), let self,
                  self.isAuthenticated, self.session.connectedGeneration == transport,
                  self.followsLiveReceiverCanvas, !self.isMainCanvasLiveResizing,
                  !self.mainCastEdgeDock.suppressesCanvasResize else { return }
            let target = self.resolveCurrentTargetDimensions()
            self.sendResizeIfNeeded(width: target.width, height: target.height, dpi: self.selectedDPI)
        }
    }

    private var followsLiveReceiverCanvas: Bool {
        guard displayMode == .dex, !isFullscreenTransitioning else { return false }
        return selectedDPI == DisplayPresets.automaticReceiverDPI || DisplayResizePolicy.shouldFollowCanvasSize(
            preset: selectedPreset, isWindowFullscreen: isWindowFullscreen,
            isFullscreenTransitioning: isFullscreenTransitioning, displayMode: displayMode)
    }

    public func toggleMainWindowFullscreen() {
        mainCastEdgeDock.restore(reduceMotion: true)
        guard let window = resolvedMainDisplayWindow() else { return }
        window.toggleFullScreen(nil)
    }

    func exitMainWindowFullscreen() {
        guard !isFullscreenTransitioning, let window = mainDisplayWindow,
              window.styleMask.contains(.fullScreen) else { return }
        window.toggleFullScreen(nil)
    }

    public func handleMainWindowFullscreenTransition(_ isTransitioning: Bool) {
        fullscreenTransitionSafetyTask?.cancel()
        fullscreenTransitionSafetyTask = nil
        isFullscreenTransitioning = isTransitioning
        guard isTransitioning else { return }
        resizeDebounceTask?.cancel()
        fullscreenTransitionSafetyTask = Task { [weak self] in
            guard await sleepCancellable(nanoseconds: Tuning.fullscreenTransitionSafetyNs), let self else { return }
            self.isFullscreenTransitioning = false
            self.fullscreenTransitionSafetyTask = nil
        }
    }

    public func handleMainWindowFullscreenChange(_ isFullscreen: Bool) {
        fullscreenTransitionSafetyTask?.cancel()
        fullscreenTransitionSafetyTask = nil
        isFullscreenTransitioning = false
        resizeDebounceTask?.cancel()
        guard isWindowFullscreen != isFullscreen else { return }
        isWindowFullscreen = isFullscreen
        guard isAuthenticated else { return }
        if DisplayResizePolicy.shouldAdaptWindowFrameOnSync(preset: selectedPreset, isWindowFullscreen: isFullscreen) {
            adaptMainWindowToPresetIfNeeded(selectedPreset)
        }
        let target = resolveCurrentTargetDimensions()
        sendResizeIfNeeded(width: target.width, height: target.height, dpi: selectedDPI)
    }

    public func selectResolutionPreset(_ preset: DisplayResolutionPreset) {
        selectedPreset = preset
        preferences.resolutionPreset = preset
        resizeDebounceTask?.cancel()
        adaptMainWindowToPresetIfNeeded(preset)
        guard isAuthenticated else { return }
        let target = resolveCurrentTargetDimensions()
        sendResizeIfNeeded(width: target.width, height: target.height, dpi: selectedDPI)
    }

    public func selectDPI(_ dpi: Int) {
        selectedDPI = dpi
        preferences.defaultDPI = dpi
        resizeDebounceTask?.cancel()
        guard isAuthenticated else { return }
        let target = resolveCurrentTargetDimensions()
        sendResizeIfNeeded(width: target.width, height: target.height, dpi: dpi)
    }

    var requestedDisplayFPS: Int {
        let screen = resolvedMainDisplayWindow()?.screen ?? NSScreen.main
        return DisplayPresets.requestedFPS(preferences.targetFPS, displayHz: screen?.maximumFramesPerSecond ?? 60)
    }

    public func applyTargetFPS(_ fps: Int) {
        guard DisplayPresets.isValidTargetFPS(fps) else { return }
        preferences.targetFPS = fps
        guard isAuthenticated else { return }
        let request = requestedDisplayFPS
        guard lastRequestedConfig?.fps != request else { return }
        lastRequestedConfig?.fps = request
        // FPS-only changes must not resize the Android task or override its current DPI.
        streamBridge.sendResize(width: 0, height: 0, dpi: 0, fps: request, bitrateKbps: effectiveBitrateKbps())
    }

    public func applyBitrateKbps(_ bitrateKbps: Int) {
        preferences.bitrateKbps = DisplayPresets.clampBitrateKbps(bitrateKbps)
        guard isAuthenticated else { return }
        streamBridge.sendResize(width: 0, height: 0, dpi: 0, fps: 0, bitrateKbps: effectiveBitrateKbps())
    }

    public func toggleDisplayMode() {
        mainCastEdgeDock.restore(reduceMotion: true)
        resizeDebounceTask?.cancel()
        let nextMode: OpalCastDisplayMode = (displayMode == .dex) ? .mirror : .dex
        displayMode = nextMode
        streamBridge.sendSystemAction(.toggleDisplayMode, arg: Int32(nextMode.rawValue), isAuthenticated: isAuthenticated)
    }

    public func toggleBlackout() {
        isBlackoutActive.toggle()
        streamBridge.sendSystemAction(.toggleBlackout, arg: isBlackoutActive ? 1 : 0, isAuthenticated: isAuthenticated)
    }

    public func toggleAudio() {
        isAudioMuted.toggle()
        audioPlayer.setMuted(isAudioMuted)
        streamBridge.sendSystemAction(.setAudioEnabled, arg: isAudioMuted ? 0 : 1, isAuthenticated: isAuthenticated)
    }

    public func toggleMicrophone() {
        guard isAuthenticated else {
            showToast(OpalL10n.text("app.controls.mic_wait_connect"))
            return
        }
        if isMicEnabled {
            disableMicrophone(notifyServer: true)
            return
        }
        guard !isTogglingMicrophone else { return }
        isTogglingMicrophone = true
        let sessionGeneration = activeSessionGeneration
        Task { @MainActor [weak self] in
            guard let self else { return }
            defer { self.isTogglingMicrophone = false }
            let granted = await MicrophoneStreamCapturer.requestPermission()
            guard granted else {
                self.showToast(OpalL10n.text("app.controls.mic_perm"))
                return
            }
            guard self.isAuthenticated,
                  self.activeSessionGeneration == sessionGeneration,
                  !self.isMicEnabled
            else {
                return
            }
            do {
                let activeSession = self.session
                try self.micCapturer.start(sampleRate: MicrophoneStreamCapturer.defaultSampleRate) { pcmData in
                    activeSession.send(.micFrame(pcmData))
                }
                self.isMicEnabled = true
                if let cfgFrame = try? OpalCastFrame.micConfig(MicConfigPayload(enabled: true)) {
                    self.session.send(cfgFrame)
                }
            } catch {
                self.isMicEnabled = false
                self.showToast(OpalL10n.format("app.controls.mic_err_fmt", error.localizedDescription))
            }
        }
    }

    public func disableMicrophone(notifyServer: Bool = true) {
        micCapturer.stop()
        let wasEnabled = isMicEnabled
        isMicEnabled = false
        if notifyServer && isAuthenticated && wasEnabled {
            if let cfgFrame = try? OpalCastFrame.micConfig(MicConfigPayload(enabled: false)) {
                session.send(cfgFrame)
            }
        }
    }

    public func toggleCamera() {
        guard isAuthenticated else {
            showToast(OpalL10n.text("app.controls.cam_wait_connect"))
            return
        }
        if isCameraEnabled {
            disableCamera(notifyServer: true)
            return
        }
        guard !isTogglingCamera else { return }
        isTogglingCamera = true
        let sessionGeneration = activeSessionGeneration
        Task { @MainActor [weak self] in
            guard let self else { return }
            defer { self.isTogglingCamera = false }
            let granted = await CameraStreamCapturer.requestPermission()
            guard granted else {
                self.showToast(OpalL10n.text("app.controls.cam_perm"))
                return
            }
            guard self.isAuthenticated,
                  self.activeSessionGeneration == sessionGeneration,
                  !self.isCameraEnabled
            else {
                return
            }
            do {
                let activeSession = self.session
                try self.cameraCapturer.start(fps: CameraStreamCapturer.defaultFps) { jpegData in
                    activeSession.send(.cameraFrame(jpegData))
                }
                self.isCameraEnabled = true
                if let cfgFrame = try? OpalCastFrame.cameraConfig(CameraConfigPayload(enabled: true)) {
                    self.session.send(cfgFrame)
                }
            } catch {
                self.isCameraEnabled = false
                self.showToast(OpalL10n.format("app.controls.cam_err_fmt", error.localizedDescription))
            }
        }
    }

    public func disableCamera(notifyServer: Bool = true) {
        cameraCapturer.stop()
        let wasEnabled = isCameraEnabled
        isCameraEnabled = false
        if notifyServer && isAuthenticated && wasEnabled {
            if let cfgFrame = try? OpalCastFrame.cameraConfig(CameraConfigPayload(enabled: false)) {
                session.send(cfgFrame)
            }
        }
    }

    public func rotateClockwise() { streamBridge.sendSystemAction(.rotateCW, isAuthenticated: isAuthenticated) }
    public func sendAndroidHome() { streamBridge.sendSystemAction(.home, isAuthenticated: isAuthenticated) }
    public func exitAndroidAppFullscreen() {
        guard canExitRemoteFullscreen else { return }
        streamBridge.sendSystemAction(.home, arg: 1, isAuthenticated: isAuthenticated)
    }
    public func sendAndroidBack() { streamBridge.sendSystemAction(.back, isAuthenticated: isAuthenticated) }
    public func sendAndroidRecents() { streamBridge.sendSystemAction(.recents, isAuthenticated: isAuthenticated) }
    public func requestIDR() { streamBridge.sendRequestIDR() }

    // MARK: - File Transfers

    /// Smart drop handler: a single `.apk`/`.apks`/`.apkm`/`.xapk` launches `ApkInstallerSheet`;
    /// multiple files or non-APK files stream directly to Android over any active channel.
    public func handleDroppedFiles(_ urls: [URL]) {
        let validFiles = FileBrowserPresentation.filterUploadableLocalFiles(urls)
        guard !validFiles.isEmpty else { return }
        if validFiles.count == 1,
           let single = validFiles.first,
           FileBrowserPresentation.isAndroidPackageFile(single)
        {
            presentApkInstaller(forLocalURL: single, targetWindow: .main)
            return
        }
        sendFiles(validFiles)
    }

    public func sendFiles(_ urls: [URL], remoteDirectory: String? = nil) {
        guard let channel = scopedChannelForFileDrop(), channel.isConnected else {
            Self.unlinkEphemeralFinderServiceFiles(urls)
            let msg = OpalL10n.text("app.controls.file_disconnected")
            bannerError = msg
            showToast(msg)
            return
        }
        uploadFilesToRemoteDirectory(urls, remoteDirectory: remoteDirectory ?? "/sdcard/Download/OpalDesk", scopedChannel: channel)
    }

    public func cancelFileTransfer(_ transferId: UInt32) {
        let channel = deviceUploadChannels[transferId]
        fileSender.cancel(
            transferId: transferId,
            sendFrame: { frame in
                if let channel { _ = channel.send(frame) }
            },
            onProgress: { [weak self] progress in
                Task { @MainActor [weak self] in self?.handleFileSenderProgress(progress) }
            }
        )
    }

    public func dismissTransfer(_ transferId: UInt32) {
        activeTransfers.removeAll { $0.transferId == transferId }
    }

    // MARK: - Internal Geometry & Sync Helpers

    func syncInitialDesktopPreferences() {
        if preferences.inputBackend != .auto {
            streamBridge.sendWindowAction(.setInputBackend(preferences.inputBackend), isAuthenticated: isAuthenticated)
        }
    }

    func syncCanvasSizeAfterAuth() {
        guard isAuthenticated else { return }
        if DisplayResizePolicy.shouldAdaptWindowFrameOnSync(preset: selectedPreset, isWindowFullscreen: isWindowFullscreen) {
            adaptMainWindowToPresetIfNeeded(selectedPreset)
        }
        if DisplayResizePolicy.shouldFollowCanvasSize(
            preset: selectedPreset,
            isWindowFullscreen: isWindowFullscreen,
            isFullscreenTransitioning: isFullscreenTransitioning,
            displayMode: displayMode
        ) {
            guard lastCanvasSize.width >= Tuning.minCanvasDimension, lastCanvasSize.height >= Tuning.minCanvasDimension else { return }
        }
        let target = resolveCurrentTargetDimensions()
        sendResizeIfNeeded(width: target.width, height: target.height, dpi: selectedDPI)
    }

    func adaptMainWindowToPresetIfNeeded(_ preset: DisplayResolutionPreset) {
        guard !mainCastEdgeDock.suppressesCanvasResize, let fixed = preset.fixedSize else { return }
        guard let window = resolvedMainDisplayWindow(), !window.styleMask.contains(.fullScreen) else { return }

        let visible = (window.screen ?? NSScreen.main)?.visibleFrame
            ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
        let edgePadding: CGFloat = 24
        let currentFrame = window.frame
        let currentContentRect = window.contentRect(forFrameRect: currentFrame)
        let titlebarHeight = max(currentFrame.height - currentContentRect.height, 0)

        let minContentSize = CGSize(
            width: max(window.contentMinSize.width, 680),
            height: max(window.contentMinSize.height, 480)
        )
        let maxContentSize = CGSize(
            width: max(visible.width - edgePadding * 2, minContentSize.width),
            height: max(visible.height - edgePadding * 2 - titlebarHeight, minContentSize.height)
        )
        let targetContentSize = CoordinateMapper.adaptedWindowContentSize(
            currentCanvasSize: lastCanvasSize,
            targetVideoWidth: fixed.width,
            targetVideoHeight: fixed.height,
            taskbarHeight: 0,
            maxContentSize: maxContentSize,
            minContentSize: minContentSize
        )
        let targetFrameSize = window.frameRect(
            forContentRect: NSRect(origin: .zero, size: targetContentSize)
        ).size
        guard abs(currentFrame.width - targetFrameSize.width) > 2
            || abs(currentFrame.height - targetFrameSize.height) > 2 else {
            return
        }

        var newOrigin = CGPoint(
            x: currentFrame.midX - targetFrameSize.width * 0.5,
            y: currentFrame.midY - targetFrameSize.height * 0.5
        )
        newOrigin.x = min(max(newOrigin.x, visible.minX + edgePadding), visible.maxX - targetFrameSize.width - edgePadding)
        newOrigin.y = min(max(newOrigin.y, visible.minY + edgePadding), visible.maxY - targetFrameSize.height - edgePadding)

        window.setFrame(NSRect(origin: newOrigin, size: targetFrameSize), display: true, animate: true)
        lastCanvasSize = CGSize(
            width: targetContentSize.width,
            height: max(targetContentSize.height, 1)
        )
        lastBackingScale = window.backingScaleFactor
    }

    private func resolvedMainDisplayWindow() -> NSWindow? {
        if let mainDisplayWindow { return mainDisplayWindow }
        return NSApplication.shared.windows.first { win in
            win.isVisible && (win.identifier?.rawValue.hasPrefix(WindowID.main) == true)
        }
    }

    func effectiveAdaptiveMaxLongEdge() -> Int {
        switch activeConnection?.transport {
        case .wiredUSB:
            return Tuning.wiredUsbMaxLongEdge
        case .wirelessADB:
            return Tuning.wirelessAdbMaxLongEdge
        case .wirelessWiFi, nil:
            return Tuning.defaultMaxLongEdge
        }
    }

    func effectiveBitrateKbps() -> Int {
        DisplayPresets.clampBitrateKbps(preferences.bitrateKbps)
    }

    func resolveCurrentTargetDimensions() -> (width: Int, height: Int) {
        DisplayResizePolicy.resolveTargetDimensions(
            preset: selectedPreset,
            isWindowFullscreen: isWindowFullscreen,
            displayMode: displayMode,
            canvasSize: lastCanvasSize,
            backingScale: lastBackingScale,
            maxLongEdge: effectiveAdaptiveMaxLongEdge()
        )
    }

    func resolvedReceiverDPI(width: Int, height: Int, selection: Int) -> Int {
        selection > 0 ? selection : CoordinateMapper.castReceiverDPI(width: width, height: height, canvasSize: lastCanvasSize)
    }

    func sendResizeIfNeeded(width: Int, height: Int, dpi: Int) {
        guard displayMode == .dex else { return }
        let alignedW = CoordinateMapper.alignTo8(width)
        let alignedH = CoordinateMapper.alignTo8(height)
        let resolvedDPI = resolvedReceiverDPI(width: alignedW, height: alignedH, selection: dpi)
        if let last = lastRequestedConfig,
           last.width == alignedW && last.height == alignedH && last.dpi == resolvedDPI {
            return
        }
        lastRequestedConfig = (alignedW, alignedH, resolvedDPI, lastRequestedConfig?.fps ?? 0)
        streamBridge.sendResize(width: alignedW, height: alignedH, dpi: resolvedDPI, fps: 0, bitrateKbps: effectiveBitrateKbps())
    }

    func upsertTransferProgress(_ progress: FileTransferProgress) {
        if let idx = activeTransfers.firstIndex(where: { $0.transferId == progress.transferId }) {
            activeTransfers[idx] = progress
        } else {
            activeTransfers.insert(progress, at: 0)
        }
        if activeTransfers.count > Tuning.maxVisibleTransfers {
            activeTransfers = Array(activeTransfers.prefix(Tuning.maxVisibleTransfers))
        }
    }
}
