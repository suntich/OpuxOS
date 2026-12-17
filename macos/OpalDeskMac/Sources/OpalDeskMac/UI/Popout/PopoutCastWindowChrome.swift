import AppKit
import OpalDeskCore
import SwiftUI

/// Native accessories sit alongside the traffic lights. Neither their width nor
/// the main display's floating-toolbar preference can change the video bounds.
@MainActor
enum PopoutCastWindowChrome {
    private static let actionsWidth: CGFloat = 116
    private static let nativeButtonsAndDragSpace: CGFloat = 130
    private static let titleWidthLimit: CGFloat = 240

    private final class Accessory: NSTitlebarAccessoryViewController {}

    static func install(on window: NSWindow, controller: PopoutAppController) {
        window.titleVisibility = .hidden // Retain window.title for Mission Control and the Window menu.
        add(PopoutTitle(controller: controller), at: .leading, width: titleWidth(in: window), to: window)
        add(PopoutActions(controller: controller), at: .trailing, width: actionsWidth, to: window)
    }

    static func fitTitle(in window: NSWindow) {
        guard let title = window.titlebarAccessoryViewControllers.first as? Accessory, !title.isHidden else { return }
        let width = titleWidth(in: window)
        if title.view.frame.width != width { title.view.setFrameSize(CGSize(width: width, height: title.view.frame.height)) }
    }

    static func setPreview(_ preview: Bool, in window: NSWindow) {
        let accessories = window.titlebarAccessoryViewControllers.compactMap { $0 as? Accessory }
        guard !accessories.isEmpty else { return }
        // A parked preview is the same live canvas, not a second window or stream.
        accessories.forEach { $0.isHidden = preview }
        window.titlebarAppearsTransparent = preview
        if preview {
            window.styleMask.insert(.fullSizeContentView)
        } else {
            // AppKit preserves the content rect when it reintroduces the title bar.
            // Our docking controller already restored the *outer* frame.
            let restoredFrame = window.frame
            window.styleMask.remove(.fullSizeContentView)
            if window.frame != restoredFrame { window.setFrame(restoredFrame, display: true) }
            fitTitle(in: window)
        }
    }

    private static func titleWidth(in window: NSWindow) -> CGFloat {
        min(titleWidthLimit, max(0, window.frame.width - nativeButtonsAndDragSpace - actionsWidth))
    }

    private static func add(_ content: some View, at edge: NSLayoutConstraint.Attribute,
                            width: CGFloat, to window: NSWindow) {
        let accessory = Accessory()
        let view = NSHostingView(rootView: content)
        view.sizingOptions = []
        view.frame = NSRect(x: 0, y: 0, width: width, height: 24)
        accessory.layoutAttribute = edge
        accessory.view = view
        window.addTitlebarAccessoryViewController(accessory)
    }
}

private struct PopoutTitle: View {
    let controller: PopoutAppController
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var canDock: Bool {
        controller.isAuthenticated && !controller.isShowingLoadingOverlay && !controller.isNativeFullscreen
    }

    private var status: String {
        OpalL10n.text(controller.isAuthenticated ? "cast.edge.toolbar_connected" : "cast.edge.toolbar_connecting")
    }

    var body: some View {
        HStack(spacing: 5) {
            Circle().fill(controller.isAuthenticated ? Color.green : Color.orange).frame(width: 6, height: 6)
            Text(controller.appLabel).font(.system(size: 12, weight: .semibold)).lineLimit(1)
            if let badge = controller.profileBadgeText {
                Text(badge).font(.caption2.weight(.medium)).lineLimit(1)
                    .foregroundStyle(Color.opalProfileTint(controller.appProfileType)).layoutPriority(1)
            }
            if controller.isFavorite {
                Image(systemName: "star.fill").font(.system(size: 9)).foregroundStyle(.orange)
            }
        }
        .padding(.leading, 5)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .overlay {
            CastWindowDragArea(dock: controller.castEdgeDock, canDock: canDock,
                               aspect: CGFloat(max(1, controller.currentVideoWidth)) / CGFloat(max(1, controller.currentVideoHeight)),
                               reduceMotion: reduceMotion, onWillPreview: controller.cancelCanvasResizeForPreview)
        }
        .accessibilityElement(children: .combine)
        .accessibilityValue(status)
        .help([controller.appLabel, status, OpalL10n.text(canDock ? "cast.edge.preview_drag" : "popout.drag_help")].joined(separator: " · "))
    }
}

private struct PopoutActions: View {
    let controller: PopoutAppController

    var body: some View {
        HStack(spacing: 2) {
            icon("chevron.backward", help: "popout.back_help", action: controller.sendAndroidBack)
                .disabled(!controller.isAuthenticated)
            icon(controller.isPinnedOnTop ? "pin.fill" : "pin",
                 help: controller.isPinnedOnTop ? "popout.unpin_shortcut" : "popout.pin_shortcut",
                 tint: controller.isPinnedOnTop ? .accentColor : .primary, action: controller.togglePinnedOnTop)
            if controller.isRecording {
                icon("stop.circle.fill", help: "popout.rec.stop_mp4_help", tint: .red, action: controller.stopRecording)
                    .accessibilityValue(controller.formattedRecordingDuration)
                    .help(OpalL10n.format("menu.stop_recording_fmt", controller.formattedRecordingDuration))
            } else {
                icon(controller.isAudioMuted ? "speaker.slash" : "speaker.wave.2",
                     help: controller.isAudioMuted ? "popout.audio_unmute_help" : "popout.audio_mute_help",
                     action: controller.toggleAudioMute)
                    .disabled(!controller.isAuthenticated)
            }
            Menu {
                more
            } label: {
                symbol("ellipsis")
            }
            .menuStyle(.borderlessButton)
            .menuIndicator(.hidden)
            .frame(width: 25)
            .help(OpalL10n.text("cast.edge.toolbar_more"))
            .accessibilityLabel(OpalL10n.text("cast.edge.toolbar_more"))
        }
        .padding(.trailing, 6)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .trailing)
    }

    private func icon(_ name: String, help: String, tint: Color = .primary, action: @escaping () -> Void) -> some View {
        Button(action: action) { symbol(name).foregroundStyle(tint) }
            .buttonStyle(.plain)
            .help(OpalL10n.text(help))
            .accessibilityLabel(OpalL10n.text(help))
    }

    private func symbol(_ name: String) -> some View {
        Image(systemName: name).font(.system(size: 12, weight: .medium))
            .frame(width: 25, height: 20).contentShape(Rectangle())
    }

    @ViewBuilder private var more: some View {
        Button(OpalL10n.text("menu.screenshot"), systemImage: "camera", action: controller.captureScreenshot)
            .disabled(!controller.isAuthenticated || controller.isShowingLoadingOverlay)
        Button(controller.isRecording ? OpalL10n.format("menu.stop_recording_fmt", controller.formattedRecordingDuration)
                                     : OpalL10n.text("menu.start_recording"),
               systemImage: controller.isRecording ? "stop.circle.fill" : "record.circle", action: controller.toggleRecording)
            .disabled(!controller.isRecording && (!controller.isAuthenticated || controller.isShowingLoadingOverlay))
        if controller.isRecording {
            Button(OpalL10n.text(controller.isAudioMuted ? "menu.unmute" : "menu.mute"),
                   systemImage: controller.isAudioMuted ? "speaker.slash" : "speaker.wave.2", action: controller.toggleAudioMute)
        }
        if controller.isNativeFullscreen {
            Button(OpalL10n.text("cast.edge.exit_local_fullscreen"), systemImage: "arrow.down.right.and.arrow.up.left",
                   action: controller.exitNativeFullscreen)
        } else {
            Button(OpalL10n.text("cast.edge.preview_enter"), systemImage: "pip.enter") {
                let aspect = CGFloat(max(1, controller.currentVideoWidth)) / CGFloat(max(1, controller.currentVideoHeight))
                controller.castEdgeDock.dockNearest(aspect: aspect, reduceMotion: NSWorkspace.shared.accessibilityDisplayShouldReduceMotion,
                                                    onWillPreview: controller.cancelCanvasResizeForPreview)
            }
            .disabled(!controller.isAuthenticated || controller.isShowingLoadingOverlay)
        }
        if controller.canReturnToDesktop {
            Button(OpalL10n.text("popout.return_desktop_help"), systemImage: "macwindow.on.rectangle",
                   action: controller.returnToDesktop)
        }
        Divider()
        PopoutAppearanceMenuItems(controller: controller)
        Button(OpalL10n.text("menu.reload_dpi"), systemImage: "textformat.size", action: controller.reloadAppDPI)
            .disabled(!controller.isAuthenticated)
    }
}
