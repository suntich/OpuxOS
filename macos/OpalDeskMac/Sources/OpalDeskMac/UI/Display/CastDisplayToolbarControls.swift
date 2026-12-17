import AppKit
import OpalDeskCore
import SwiftUI

struct CastDisplayToolbarFit: Equatable {
    static let deviceWidthLimit: CGFloat = 112
    static let minimumNameWidth: CGFloat = 66

    let showsBack: Bool
    let deviceWidth: CGFloat

    init(availableWidth: CGFloat, authenticated: Bool, hasWorkspace: Bool, hasRemoteFullscreen: Bool) {
        let button = CastToolbarLayout.controlSize
        let gap = CastToolbarLayout.spacing
        // More and native fullscreen stay visible. Device identity yields before any command.
        let essentialCount = 2 + (hasWorkspace ? 1 : 0) + (hasRemoteFullscreen ? 1 : 0)
        let essentialWidth = CGFloat(essentialCount) * (button + gap) - gap
        showsBack = authenticated && availableWidth >= essentialWidth + button + gap
        let remaining = availableWidth - essentialWidth - (showsBack ? button + gap : 0) - gap
        deviceWidth = remaining >= button ? min(Self.deviceWidthLimit, remaining) : 0
    }
}

/// Only navigation and the current cast context live on the video. Less common actions
/// use the existing model commands from a macOS-native, non-scrolling overflow menu.
struct CastDisplayToolbarControls: View {
    let model: AppModel
    let maxWidth: CGFloat
    let canDockWindow: Bool
    let videoAspect: CGFloat

    @Environment(\.openWindow) private var openWindow
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var hasFrame: Bool { model.videoMetrics.totalFramesDecoded > 0 }
    private var isFullscreen: Bool { model.isWindowFullscreen }

    var body: some View {
        let fit = CastDisplayToolbarFit(
            availableWidth: maxWidth,
            authenticated: model.isAuthenticated,
            hasWorkspace: model.canUseWorkspaceQuick,
            hasRemoteFullscreen: model.canExitRemoteFullscreen
        )
        HStack(spacing: CastToolbarLayout.spacing) {
            if let connection = model.activeConnection, fit.deviceWidth > 0 {
                deviceIdentity(connection.deviceName, maxWidth: fit.deviceWidth)
            }
            if fit.showsBack { backButton }
            if model.canUseWorkspaceQuick {
                WorkspaceQuickButton(state: model.workspaceQuick, target: model.deviceState.deviceName) {
                    model.sendWorkspaceQuick($0)
                }
            }
            if model.canExitRemoteFullscreen {
                OpalGlassIconButton(
                    systemName: "pip.exit",
                    tint: OpalFluidPalette.brandCyan,
                    isActive: true,
                    helpText: OpalL10n.format("display.exit_fullscreen_help_fmt", model.deviceState.fullscreenWindowTitle)
                ) { model.exitAndroidAppFullscreen() }
                .accessibilityIdentifier("cast.display.toolbar.exit_remote")
            }
            OpalGlassIconButton(
                systemName: isFullscreen ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right",
                tint: isFullscreen ? OpalFluidPalette.brandCyan : .white,
                isActive: isFullscreen,
                helpText: OpalL10n.text(isFullscreen ? "display.window_exit_fullscreen_help" : "display.window_fullscreen_help")
            ) { model.toggleMainWindowFullscreen() }
            .accessibilityIdentifier("cast.display.toolbar.fullscreen")
            CastToolbarMoreMenu { overflowActions(showsBack: fit.showsBack) }
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    private var backButton: some View {
        OpalGlassIconButton(
            systemName: "chevron.backward",
            tint: .white,
            helpText: OpalL10n.text("display.app_back")
        ) { model.sendAndroidBack() }
        .accessibilityIdentifier("cast.display.toolbar.back")
    }

    @ViewBuilder
    private func deviceIdentity(_ name: String, maxWidth: CGFloat) -> some View {
        let status = OpalL10n.text(model.isAuthenticated ? "cast.edge.toolbar_connected" : "cast.edge.toolbar_connecting")
        let label = "\(name) · \(status)"
        if canDockWindow {
            deviceBadge(name, maxWidth: maxWidth)
                .overlay {
                    CastWindowDragArea(
                        dock: model.mainCastEdgeDock,
                        canDock: true,
                        aspect: videoAspect,
                        reduceMotion: reduceMotion,
                        onWillPreview: cancelCanvasResize
                    )
                    .accessibilityHidden(true)
                }
                .help("\(label) · \(OpalL10n.text("cast.edge.preview_drag"))")
                .accessibilityLabel(label)
        } else {
            Button(action: openDevices) { deviceBadge(name, maxWidth: maxWidth) }
                .buttonStyle(.plain)
                .help("\(label) · \(OpalL10n.text("hub.dashboard.title"))")
                .accessibilityLabel("\(label), \(OpalL10n.text("hub.dashboard.title"))")
        }
    }

    private func deviceBadge(_ name: String, maxWidth: CGFloat) -> some View {
        HStack(spacing: OpalSpacing.xxs) {
            Image(systemName: model.isAuthenticated ? "iphone.radiowaves.left.and.right" : "iphone")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(model.isAuthenticated ? OpalFluidPalette.brandCyan : .secondary)
                .accessibilityHidden(true)
            if maxWidth >= CastDisplayToolbarFit.minimumNameWidth {
                Text(name)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.white.opacity(0.92))
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, OpalSpacing.xs)
        .frame(minWidth: CastToolbarLayout.controlSize, maxWidth: maxWidth, minHeight: CastToolbarLayout.controlSize)
        .background(.white.opacity(0.08), in: Capsule())
        .contentShape(Capsule())
        .accessibilityElement(children: .ignore)
    }

    @ViewBuilder
    private func overflowActions(showsBack: Bool) -> some View {
        if model.isAuthenticated && !showsBack {
            action("display.app_back", icon: "chevron.backward", run: model.sendAndroidBack)
            Divider()
        }

        Section(OpalL10n.text("cast.edge.toolbar_device")) {
            action("hub.dashboard.title", icon: "macbook.and.iphone", run: openDevices)
            if model.isAnyChannelConnected {
                action("menu.phone_files_ellipsis", icon: "folder", run: openFiles)
            }
            if model.isAuthenticated {
                action("hub.row.standalone_window", icon: "macwindow.on.rectangle") {
                    model.openRemoteAppPicker(for: .activeDesktop)
                }
            }
        }

        if model.isAuthenticated {
            Section(OpalL10n.text("cast.edge.toolbar_display")) { displayActions }
            Section(OpalL10n.text("cast.edge.toolbar_capture")) { captureActions }
        }

        if model.activeConnection != nil || model.isAuthenticated || model.isConnectingFlow {
            Divider()
            Button(role: .destructive, action: model.forceDisconnectAndReturnHome) {
                Label(OpalL10n.text("menu.disconnect_home"), systemImage: "rectangle.portrait.and.arrow.right")
            }
        }
    }

    @ViewBuilder
    private var displayActions: some View {
        action(model.displayMode == .dex ? "hub.mode.mirror" : "hub.mode.dex",
               icon: model.displayMode == .dex ? "rectangle.on.rectangle" : "macwindow", run: model.toggleDisplayMode)
        if canDockWindow {
            action("cast.edge.preview_enter", icon: "pip.enter") {
                model.mainCastEdgeDock.dockNearest(
                    aspect: videoAspect, reduceMotion: reduceMotion, onWillPreview: cancelCanvasResize
                )
            }
        }
        action(model.isBlackoutActive ? "menu.screen_on" : "menu.screen_off",
               icon: model.isBlackoutActive ? "iphone" : "iphone.slash", run: model.toggleBlackout)
        Toggle(OpalL10n.text("display.cursor.single"), isOn: Binding(
            get: { model.preferences.hideLocalCursor },
            set: {
                model.preferences.hideLocalCursor = $0
                model.popoutManager.updateHideLocalCursor($0)
            }
        ))
        Toggle(OpalL10n.text("settings.hud.title"), isOn: Binding(
            get: { model.preferences.showHUDStats },
            set: { model.preferences.showHUDStats = $0 }
        ))
        bitrateMenu
    }

    @ViewBuilder
    private var captureActions: some View {
        action(model.isAudioMuted ? "menu.unmute" : "menu.mute",
               icon: model.isAudioMuted ? "speaker.slash" : "speaker.wave.2", run: model.toggleAudio)
        action(model.isMicEnabled ? "display.mic.off_help" : "display.mic.on_help",
               icon: model.isMicEnabled ? "mic.slash" : "mic", run: model.toggleMicrophone)
        action(model.isCameraEnabled ? "display.cam.off_help" : "display.cam.on_help",
               icon: model.isCameraEnabled ? "video.slash" : "video", run: model.toggleCamera)
        if hasFrame {
            action("cast.edge.toolbar_screenshot", icon: "camera", run: model.captureMainWindowScreenshot)
        }
        if hasFrame || model.isMainWindowRecording {
            action(model.isMainWindowRecording ? "display.rec.stop_a11y" : "display.rec.start_a11y",
                   icon: model.isMainWindowRecording ? "stop.circle" : "record.circle", run: model.toggleMainWindowRecording)
        }
    }

    private var bitrateMenu: some View {
        Menu {
            ForEach(DisplayPresets.bitrateOptionsKbps, id: \.self) { kbps in
                Button {
                    model.applyBitrateKbps(kbps)
                } label: {
                    let label = kbps == 0 ? OpalL10n.text("settings.bitrate.auto_option") : "\(kbps / 1000) Mbps"
                    if model.preferences.bitrateKbps == kbps { Label(label, systemImage: "checkmark") }
                    else { Text(label) }
                }
            }
        } label: {
            Label(OpalL10n.text("settings.bitrate.label"), systemImage: "waveform.path")
        }
    }

    private func action(_ key: String, icon: String, run: @escaping () -> Void) -> some View {
        Button(action: run) { Label(OpalL10n.text(key), systemImage: icon) }
    }

    private func openDevices() { showWindow(WindowID.deviceDashboard) }
    private func openFiles() { showWindow(WindowID.fileBrowser) }

    private func showWindow(_ id: String) {
        openWindow(id: id)
        NSApp.activate(ignoringOtherApps: true)
    }

    private func cancelCanvasResize() { model.resizeDebounceTask?.cancel() }
}
