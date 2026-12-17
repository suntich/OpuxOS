import AppKit
import OpalDeskCore
import SwiftUI

/// Pure OpalDesk casting viewport: edge-to-edge projected Android display canvas,
/// Liquid Glass floating top hover bar, optional telemetry HUD, unified file-drop stage,
/// and disconnect/reconnect recovery overlays.
public struct DisplayWindowView: View {
    private enum ToolbarLayout {
        static let initialRevealSeconds: Double = 2.4
        static let topHoverRevealSeconds: Double = 2.2
        static let leaveHideDelaySeconds: Double = 0.45
        static let clearZoneHideDelaySeconds: Double = 0.30
        static let windowedTopPadding: CGFloat = 8
        static let fullscreenTopPadding: CGFloat = 40
    }

    @Bindable public var model: AppModel
    @Environment(\.openWindow) private var openWindow
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var isDragOverCanvas: Bool = false
    @State private var isInjectWarningDismissed: Bool = false
    @State private var toolbar = HoverToolbarController(
        initialRevealSeconds: ToolbarLayout.initialRevealSeconds,
        topHoverRevealSeconds: ToolbarLayout.topHoverRevealSeconds,
        leaveHideDelaySeconds: ToolbarLayout.leaveHideDelaySeconds,
        clearZoneHideDelaySeconds: ToolbarLayout.clearZoneHideDelaySeconds,
        positionKey: HoverToolbarController.displayPositionKey
    )
    @State private var canvasFocusGeneration: Int = 0

    public init(model: AppModel) {
        self.model = model
    }

    private var shouldShowToolbar: Bool {
        model.preferences.showCastToolbar && toolbar.isVisible(forceVisible: !model.isAuthenticated || windowDock.isDraggingWindow || model.workspaceQuick.isPanelOpen)
            && !isModalOverlayPresented && !windowDock.isPreview
    }

    private var windowDock: CastEdgeWindowController { model.mainCastEdgeDock }

    private var canDockWindow: Bool {
        model.displayMode == .mirror && model.isAuthenticated && model.videoMetrics.totalFramesDecoded > 0
            && !model.isWindowFullscreen && !isModalOverlayPresented
    }

    private var videoAspect: CGFloat {
        CGFloat(max(model.currentVideoWidth, 1)) / CGFloat(max(model.currentVideoHeight, 1))
    }

    public var body: some View {
        let _ = model.preferences.localizationRevision
        canvasStage
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea(.container, edges: windowDock.isPreview ? .all : [])
            .clipShape(RoundedRectangle(cornerRadius: windowDock.isPreview ? OpalRadius.card : 0))
            .preferredColorScheme(.dark)
            .background(WindowChromeConfigurator(
                isImmersiveCanvas: true,
                onWindowChanged: { window in
                    model.mainDisplayWindow = window
                    windowDock.attach(to: window)
                },
                onFullscreenChanged: { isFs in
                    model.handleMainWindowFullscreenChange(isFs)
                },
                onFullscreenTransitionChanged: { isTransitioning in
                    model.handleMainWindowFullscreenTransition(isTransitioning)
                }
            ))
            .animation(OpalMotion.animation(OpalMotion.smooth, reduceMotion: reduceMotion), value: model.toastNotice)
            .animation(OpalMotion.animation(OpalMotion.smooth, reduceMotion: reduceMotion), value: model.injectStatus)
            .animation(OpalMotion.animation(OpalMotion.quick, reduceMotion: reduceMotion), value: shouldShowToolbar)
            .animation(OpalMotion.animation(OpalMotion.quick, reduceMotion: reduceMotion), value: model.isWindowFullscreen)
            .onAppear { if model.preferences.showCastToolbar { toolbar.onAppear() } }
            .onChange(of: model.preferences.showCastToolbar) { _, shown in
                if shown { toolbar.onAppear() } else { toolbar.onDisappear() }
            }
            .onDisappear {
                toolbar.onDisappear()
                windowDock.restore(reduceMotion: true)
            }
            .onReceive(NotificationCenter.default.publisher(for: NSApplication.didChangeScreenParametersNotification)) { _ in
                windowDock.screenParametersChanged()
            }
            .onChange(of: videoAspect) { _, aspect in windowDock.updatePreviewAspect(aspect) }
            .onChange(of: model.displayMode) { _, mode in
                if mode != .mirror { windowDock.restore(reduceMotion: true) }
            }
            .onChange(of: model.isAuthenticated) { wasAuthenticated, isAuthenticated in
                if !wasAuthenticated && isAuthenticated {
                    toolbar.revealTemporarily(hideAfter: ToolbarLayout.initialRevealSeconds)
                }
            }
            .sheet(isPresented: menuWorkspacePresented) {
                WorkspaceQuickPanel(
                    state: model.workspaceQuick,
                    target: model.activeConnection?.deviceName ?? model.deviceState.deviceName,
                    send: model.sendWorkspaceQuick,
                    onClose: { model.workspaceQuick.dismiss(from: .castMenu) }
                )
            }
            .sheet(item: $model.remoteAppPickerContext) { ctx in
                RemoteAppPickerSheet(model: model, context: ctx) {
                    model.closeRemoteAppPicker()
                }
            }
            .confirmationDialog(
                OpalL10n.format("hub.popout_open_title_fmt", model.pendingPopoutReloadPrompt?.appLabel ?? ""),
                isPresented: Binding(
                    get: { model.pendingPopoutReloadPrompt != nil },
                    set: { if !$0 { model.pendingPopoutReloadPrompt = nil } }
                ),
                titleVisibility: .visible
            ) {
                if let prompt = model.pendingPopoutReloadPrompt {
                    Button(OpalL10n.text("hub.popout_reload_btn")) {
                        model.pendingPopoutReloadPrompt = nil
                        prompt.onReloadWindowAndApp()
                    }
                    Button(OpalL10n.text("hub.popout_focus_btn")) {
                        model.pendingPopoutReloadPrompt = nil
                        prompt.onFocusExisting()
                    }
                    Button(OpalL10n.text("common.cancel"), role: .cancel) {
                        model.pendingPopoutReloadPrompt = nil
                    }
                }
            } message: {
                Text(OpalL10n.text("hub.popout_open_message"))
            }
    }

    private var menuWorkspacePresented: Binding<Bool> {
        Binding(
            get: { model.workspaceQuick.surface == .castMenu },
            set: { if !$0 { model.workspaceQuick.dismiss(from: .castMenu) } }
        )
    }

    // MARK: - Canvas Stage

    private var isModalOverlayPresented: Bool {
        model.remoteAppPickerContext != nil
            || model.pendingPopoutReloadPrompt != nil
            || model.isShortcutManagerPresented
            || model.apkInstallerContext != nil
    }

    private var canvasStage: some View {
        ZStack {
            CanvasTheme.canvasBackground

            InteractiveDisplayNSView(
                videoRenderer: model.videoRenderer,
                config: DisplayCanvasConfig(
                    videoWidth: model.currentVideoWidth,
                    videoHeight: model.currentVideoHeight,
                    mapCommandToCtrl: model.preferences.mapCommandToCtrl,
                    isCanvasInteractive: model.isAuthenticated
                        && model.videoMetrics.totalFramesDecoded > 0
                        && !isModalOverlayPresented && !windowDock.isPreview && !model.workspaceQuick.isPanelOpen,
                    focusGeneration: canvasFocusGeneration,
                    hideLocalCursor: model.preferences.hideLocalCursor,
                    enableEdgeNavigationGestures: model.preferences.enableEdgeNavigationGestures
                ),
                callbacks: model.streamBridge.makeCanvasCallbacks(
                    isAuthenticated: { model.isAuthenticated },
                    toolbar: model.preferences.showCastToolbar ? toolbar : nil,
                    onFilesDropped: { urls in
                        if !windowDock.isPreview { model.handleDroppedFiles(urls) }
                    },
                    onDragHoverChange: { hovering in
                        withAnimation(OpalMotion.animation(OpalMotion.hover, reduceMotion: reduceMotion)) {
                            isDragOverCanvas = hovering
                        }
                    },
                    onResize: { size, scale in
                        guard !windowDock.suppressesCanvasResize else { return }
                        model.handleCanvasResize(viewSize: size, backingScale: scale)
                    },
                    onLiveResize: model.handleCanvasLiveResize
                )
            )
            .onChange(of: model.injectStatus) { _, newStatus in
                if newStatus != .denied { isInjectWarningDismissed = false }
            }
            .onChange(of: shouldShowToolbar) { wasShowing, isShowing in
                if wasShowing && !isShowing && !isModalOverlayPresented && !windowDock.isPreview {
                    canvasFocusGeneration &+= 1
                }
            }
            .onChange(of: model.workspaceQuick.isPanelOpen) { wasOpen, isOpen in
                if wasOpen && !isOpen { canvasFocusGeneration &+= 1 }
            }
            .onChange(of: isModalOverlayPresented) { wasPresented, isPresented in
                if isPresented {
                    windowDock.restore(reduceMotion: true)
                    toolbar.handleCanvasInteract()
                } else if wasPresented {
                    canvasFocusGeneration &+= 1
                }
            }

            if windowDock.isPreview {
                CastEdgePreviewCard(
                    title: model.activeConnection?.deviceName ?? "OpalCast",
                    isLive: model.isAuthenticated && model.videoMetrics.totalFramesDecoded > 0,
                    isRecording: model.isMainWindowRecording,
                    dock: windowDock
                )
            } else {
                canvasOverlays
            }
        }
    }

    @ViewBuilder
    private var canvasOverlays: some View {
        if model.preferences.showHUDStats && model.isAuthenticated {
            CastPerformanceHUD { compactCornerHUD }
                .padding(OpalSpacing.md)
                .padding(.top, hudExitClearance)
                .allowsHitTesting(!isModalOverlayPresented)
        }
        if model.preferences.showCastToolbar { topHoverControlBar }
        if !shouldShowToolbar && !isModalOverlayPresented && !model.workspaceQuick.isPanelOpen {
            fullscreenExitControls
        }

        if model.isMainWindowRecording || model.isMicEnabled || model.isCameraEnabled {
            captureStatus
        }

        if !model.isAuthenticated || model.videoMetrics.totalFramesDecoded == 0 {
            connectionOverlay
        }

        if isDragOverCanvas {
            OpalDropZoneOverlay(
                icon: "arrow.down.doc.fill",
                title: OpalL10n.text("display.drop.title"),
                subtitle: OpalL10n.text("display.drop.subtitle")
            )
        }

        notificationsOverlay
        if let edge = windowDock.candidateEdge { CastEdgeCandidateHint(edge: edge) }
    }

    private var fullscreenExitControls: some View {
        CastFullscreenExitControls(
            exits: CastFullscreenExits(
                local: model.isWindowFullscreen,
                remote: model.canExitRemoteFullscreen
            ),
            topPadding: model.isWindowFullscreen ? ToolbarLayout.fullscreenTopPadding : ToolbarLayout.windowedTopPadding,
            exitLocal: model.exitMainWindowFullscreen,
            exitRemote: model.exitAndroidAppFullscreen
        )
    }

    // MARK: - Liquid Glass Floating Top Control Bar

    private var topHoverControlBar: some View {
        CastFloatingToolbar(
            controller: toolbar,
            isExpanded: shouldShowToolbar,
            topPadding: model.isWindowFullscreen ? ToolbarLayout.fullscreenTopPadding : ToolbarLayout.windowedTopPadding,
            canCollapse: model.isAuthenticated
        ) { width in
            CastDisplayToolbarControls(
                model: model,
                maxWidth: width,
                canDockWindow: canDockWindow,
                videoAspect: videoAspect
            )
        }
        .allowsHitTesting(!isModalOverlayPresented)
    }

    private var captureStatus: some View {
        HStack(spacing: OpalSpacing.xxs) {
            if model.isMainWindowRecording { recordingStatusPill }
            if model.isMicEnabled {
                activeCaptureButton(systemName: "mic.fill", help: OpalL10n.text("display.mic.off_help")) {
                    model.toggleMicrophone()
                }
            }
            if model.isCameraEnabled {
                activeCaptureButton(systemName: "video.fill", help: OpalL10n.text("display.cam.off_help")) {
                    model.toggleCamera()
                }
            }
        }
        .padding(OpalSpacing.md)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
    }

    private func activeCaptureButton(systemName: String, help: String, action: @escaping () -> Void) -> some View {
        OpalGlassIconButton(
            systemName: systemName,
            tint: OpalFluidPalette.brandEmerald,
            isActive: true,
            helpText: help,
            action: action
        )
        .opalFloatingGlassCapsule()
    }

    private var recordingStatusPill: some View {
        Button {
            model.stopMainWindowRecording()
        } label: {
            HStack(spacing: 6) {
                Circle().fill(Color.red).frame(width: 8, height: 8)
                Text("REC \(model.formattedRecordingDuration)")
                    .font(.system(size: 11, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.white)
                Image(systemName: "stop.fill")
                    .font(.system(size: 9))
                    .foregroundStyle(.red)
            }
            .padding(.horizontal, 11)
            .frame(minHeight: OpalControlSize.iconButtonCompact)
            .opalFloatingGlassCapsule(strokeColor: Color.red.opacity(0.68))
        }
        .buttonStyle(.plain)
        .help(OpalL10n.text("display.rec.pill_help"))
    }

    // MARK: - Optional movable performance HUD

    private var hudExitClearance: CGFloat {
        guard model.isWindowFullscreen || model.canExitRemoteFullscreen else { return 0 }
        let top = model.isWindowFullscreen ? ToolbarLayout.fullscreenTopPadding : ToolbarLayout.windowedTopPadding
        return top + OpalControlSize.iconButtonCompact + 2 * OpalSpacing.xxs
    }

    private var compactCornerHUD: some View {
        let fps = Int(model.videoMetrics.currentFPS.rounded())
        let rtt = Int(model.rttMs.rounded())
        let mbps = model.videoMetrics.bitrateKbps / 1000.0
        let codecName = model.videoMetrics.codec?.displayName ?? model.preferences.preferredCodec.displayName

        return HStack(spacing: 6) {
            Text("\(fps) fps")
            Text("·").foregroundStyle(.white.opacity(0.4))
            Text("\(rtt) ms")
            Text("·").foregroundStyle(.white.opacity(0.4))
            Text(String(format: "%.1f Mbps", mbps))
            Text("·").foregroundStyle(.white.opacity(0.4))
            Text("\(model.currentVideoWidth)×\(model.currentVideoHeight) \(codecName)")

            if model.injectStatus == .uhid {
                StatusBadgeView(
                    text: "UHID",
                    color: .green,
                    font: .system(size: 9.5, weight: .bold, design: .rounded),
                    horizontalPadding: 6,
                    verticalPadding: 1.5,
                    backgroundOpacity: 0.24
                )
            }
        }
        .font(.system(size: 10.5, weight: .medium, design: .monospaced))
        .lineLimit(1)
        .minimumScaleFactor(0.8)
        .foregroundStyle(.white.opacity(0.86))
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
        .opalFloatingGlassCapsule()
    }

    // MARK: - Bottom Notifications & Connection Stage Overlay

    private var notificationsOverlay: some View {
        VStack(spacing: 10) {
            Spacer()

            if let toast = model.toastNotice {
                ToastPillView(
                    message: toast,
                    actionTitle: model.toastActionTitle,
                    onAction: model.toastActionURL.map { url in
                        { model.revealInFinder(url) }
                    }
                )
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            if model.isAuthenticated && model.injectStatus == .denied && !isInjectWarningDismissed {
                InjectDeniedSmartBanner(
                    onSwitchToUHID: { model.setInputBackend(.uhid) },
                    onDismiss: { isInjectWarningDismissed = true }
                )
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }

            if !model.activeTransfers.isEmpty {
                HStack {
                    Spacer()
                    FileTransferToastStack(
                        transfers: model.activeTransfers,
                        onCancel: { model.cancelFileTransfer($0) },
                        onDismiss: { model.dismissTransfer($0) }
                    )
                }
            }
        }
        .padding(OpalSpacing.lg)
    }

    private var connectionOverlay: some View {
        VStack(spacing: OpalSpacing.md) {
            ProgressView().controlSize(.large).tint(.white)

            Text(connectionStatusCaption)
                .font(.headline)
                .foregroundStyle(.white)

            if let detail = model.disconnectReason, !detail.isEmpty, model.isReconnecting {
                Text(OpalL10n.format("display.reason_fmt", detail))
                    .font(.caption)
                    .foregroundStyle(.orange.opacity(0.95))
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: 340)
            }

            if let conn = model.activeConnection {
                Text("\(conn.deviceName) · \(conn.transport.shortBadge)")
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.72))
            }

            HStack(spacing: OpalSpacing.md) {
                Button(OpalL10n.text("display.disconnect_return")) { model.forceDisconnectAndReturnHome() }
                    .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .regular, isPill: true))

                Button(OpalL10n.text("display.force_quit"), role: .destructive) { model.forceTerminateApp() }
                    .buttonStyle(OpalLiquidButtonStyle(variant: .destructive, size: .regular, isPill: true))
            }
            .padding(.top, OpalSpacing.xxs)
        }
        .padding(28)
        .opalGlassSurface(.stageOverlay, cornerRadius: OpalRadius.stageOverlay)
    }

    private var connectionStatusCaption: String {
        switch model.sessionState {
        case .connecting: return OpalL10n.text("display.status.connecting")
        case .reconnecting(let attempt): return OpalL10n.format("display.status.reconnecting_fmt", attempt)
        case .connected: return model.isAuthenticated ? OpalL10n.text("display.status.waiting_frame") : OpalL10n.text("display.status.waiting_approval")
        case .failed(let msg): return OpalL10n.format("display.status.failed_fmt", msg)
        case .disconnected: return OpalL10n.text("display.status.disconnected")
        default: return OpalL10n.text("display.status.preparing")
        }
    }
}
