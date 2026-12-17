import AppKit
import OpalDeskCore
import SwiftUI

/// The title and controls live outside the canvas, in AppKit's title bar.
public struct PopoutAppWindowView: View {
    @Bindable public var controller: PopoutAppController
    public let onFilesDropped: ([URL]) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isDragOverCanvas = false

    public init(controller: PopoutAppController, onFilesDropped: @escaping ([URL]) -> Void) {
        self.controller = controller
        self.onFilesDropped = onFilesDropped
    }

    private var windowDock: CastEdgeWindowController { controller.castEdgeDock }

    private var videoAspect: CGFloat {
        CGFloat(max(controller.currentVideoWidth, 1)) / CGFloat(max(controller.currentVideoHeight, 1))
    }

    public var body: some View {
        ZStack {
            Color.black

            InteractiveDisplayNSView(
                videoRenderer: controller.videoRenderer,
                config: DisplayCanvasConfig(
                    videoWidth: controller.currentVideoWidth,
                    videoHeight: controller.currentVideoHeight,
                    mapCommandToCtrl: controller.mapCommandToCtrl,
                    isCanvasInteractive: controller.isAuthenticated
                        && !controller.isShowingLoadingOverlay
                        && !windowDock.isPreview,
                    hideLocalCursor: controller.hideLocalCursor,
                    enableEdgeNavigationGestures: controller.enableEdgeNavigationGestures
                ),
                callbacks: controller.streamBridge.makeCanvasCallbacks(
                    isAuthenticated: { controller.isAuthenticated },
                    onFilesDropped: { urls in
                        if !windowDock.isPreview { onFilesDropped(urls) }
                    },
                    onDragHoverChange: { hovering in
                        withAnimation(OpalMotion.animation(OpalMotion.hover, reduceMotion: reduceMotion)) {
                            isDragOverCanvas = hovering
                        }
                    },
                    onResize: controller.handleCanvasResize,
                    onTogglePin: controller.togglePinnedOnTop,
                    onLiveResize: controller.handleCanvasLiveResize
                )
            )

            if windowDock.isPreview {
                CastEdgePreviewCard(
                    title: controller.appLabel,
                    isLive: controller.isAuthenticated && !controller.isShowingLoadingOverlay,
                    isRecording: controller.isRecording,
                    dock: windowDock
                )
            } else {
                popoutOverlays
            }
        }
        .preferredColorScheme(.dark)
        .animation(OpalMotion.animation(OpalMotion.smooth, reduceMotion: reduceMotion), value: controller.toastNotice)
        .onDisappear { windowDock.cancelDrag() }
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didChangeScreenParametersNotification)) { _ in
            windowDock.screenParametersChanged()
        }
        .onChange(of: videoAspect) { _, aspect in windowDock.updatePreviewAspect(aspect) }
    }

    @ViewBuilder
    private var popoutOverlays: some View {
        if controller.isShowingLoadingOverlay { loadingOverlay }
        if isDragOverCanvas {
            OpalDropZoneOverlay(
                icon: "arrow.down.doc.fill",
                title: OpalL10n.text("popout.drop.title"),
                subtitle: nil,
                cornerRadius: OpalRadius.card,
                insetPadding: 10,
                isCompact: true
            )
        }
        if controller.isNativeFullscreen {
            CastFullscreenExitControls(
                exits: .init(local: true, remote: false),
                topPadding: OpalSpacing.xxl,
                exitLocal: controller.exitNativeFullscreen,
                exitRemote: {}
            )
        }
        if controller.isRecording && controller.isNativeFullscreen {
            VStack {
                collapsedTopIndicator
                Spacer()
            }
        }
        VStack {
            Spacer()
            if let toast = controller.toastNotice {
                ToastPillView(
                    message: toast,
                    actionTitle: controller.toastRevealURL != nil ? OpalL10n.text("common.reveal_in_finder") : nil,
                    onAction: controller.toastRevealURL.map { url in
                        { NSWorkspace.shared.activateFileViewerSelecting([url]) }
                    }
                )
                .padding(.bottom, OpalSpacing.md)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        if let edge = windowDock.candidateEdge { CastEdgeCandidateHint(edge: edge) }
    }

    // MARK: - Collapsed Recording Indicator

    private var collapsedTopIndicator: some View {
        HStack {
            if controller.isRecording {
                Button {
                    controller.stopRecording()
                } label: {
                    HStack(spacing: 5) {
                        Circle().fill(Color.red).frame(width: 7, height: 7)
                        Text(controller.formattedRecordingDuration)
                            .font(.system(size: 10, weight: .semibold, design: .monospaced))
                            .foregroundStyle(.white)
                    }
                    .padding(.horizontal, 9)
                    .padding(.vertical, 3.5)
                    .opalFloatingGlassCapsule(strokeColor: Color.red.opacity(0.62))
                }
                .buttonStyle(.plain)
                .padding(.leading, 10)
                .padding(.top, 8)
                .help(OpalL10n.text("popout.rec.stop_help"))
            }
            Spacer()
        }
    }

    // MARK: - Loading Overlay

    private var loadingOverlay: some View {
        VStack(spacing: OpalSpacing.sm) {
            if let error = controller.errorMessage {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.system(size: 26))
                    .foregroundStyle(.orange)
                Text(error)
                    .font(.caption)
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: 240)
                Button(OpalL10n.text("popout.loading.retry")) { controller.retryStart() }
                    .buttonStyle(OpalLiquidButtonStyle(variant: .prominent, size: .small, isPill: true))
            } else {
                ProgressView().controlSize(.regular).tint(.white)
                Text(
                    controller.isWaitingForApproval
                        ? OpalL10n.text("popout.loading.waiting_approval")
                        : OpalL10n.format("popout.loading.starting_fmt", controller.appLabel)
                )
                .font(.callout.weight(.medium))
                .foregroundStyle(.white)
                .lineLimit(2)
                .multilineTextAlignment(.center)
            }
        }
        .padding(OpalSpacing.xl)
        .opalGlassSurface(.stageOverlay, cornerRadius: OpalRadius.card)
    }
}

extension Color {
    static func opalProfileTint(_ profileType: String) -> Color {
        switch profileType.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "clone": return .orange
        case "work": return .blue
        case "private": return .purple
        default: return .teal
        }
    }
}
