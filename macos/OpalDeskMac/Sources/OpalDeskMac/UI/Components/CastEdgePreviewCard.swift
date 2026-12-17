import AppKit
import OpalDeskCore
import SwiftUI

/// Existing canvas video remains mounted behind this local-only preview chrome.
struct CastEdgePreviewCard: View {
    let title: String
    let isLive: Bool
    let isRecording: Bool
    let dock: CastEdgeWindowController
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack(alignment: .bottom) {
            CastWindowDragArea(dock: dock, canDock: false, aspect: 1, reduceMotion: reduceMotion, onWillPreview: {})
                .accessibilityHidden(true)
            HStack(spacing: OpalSpacing.xs) {
                Circle()
                    .fill(isRecording ? Color.red : isLive ? Color.green : Color.orange)
                    .frame(width: 5, height: 5)
                Text(title)
                    .font(.caption2.weight(.semibold))
                    .lineLimit(1)
                    .truncationMode(.tail)
                Spacer(minLength: 0)
                Image(systemName: "arrow.up.left.and.arrow.down.right")
                    .font(.system(size: 8, weight: .semibold))
            }
            .foregroundStyle(.white)
            .padding(.horizontal, OpalSpacing.sm)
            .padding(.vertical, OpalSpacing.xxs)
            .opalFloatingGlassCapsule()
            .padding(OpalSpacing.xs)
            .allowsHitTesting(false)
        }
        .help(OpalL10n.text("cast.edge.preview_restore"))
        .accessibilityElement(children: .ignore)
        .accessibilityAddTraits(.isButton)
        .accessibilityLabel("\(title). \(OpalL10n.text("cast.edge.preview_restore"))")
        .accessibilityHint(isRecording ? OpalL10n.text("cast.edge.preview_recording") : "")
        .accessibilityAction { dock.restore(reduceMotion: reduceMotion) }
        .focusable()
        .onKeyPress(keys: [.return, .space, .escape]) { _ in
            dock.restore(reduceMotion: reduceMotion)
            return .handled
        }
    }
}

/// Capture only the title/grip or the preview card. Video, menu buttons, and resize borders
/// still receive their normal events; no global monitor or Accessibility permission is needed.
struct CastWindowDragArea: NSViewRepresentable {
    let dock: CastEdgeWindowController
    let canDock: Bool
    let aspect: CGFloat
    let reduceMotion: Bool
    let onWillPreview: () -> Void

    func makeNSView(context: Context) -> DragView { DragView() }

    func updateNSView(_ view: DragView, context: Context) {
        view.dock = dock
        view.canDock = canDock
        view.aspect = aspect
        view.reduceMotion = reduceMotion
        view.onWillPreview = onWillPreview
    }

    @MainActor
    final class DragView: NSView {
        weak var dock: CastEdgeWindowController?
        var canDock = false
        var aspect: CGFloat = 1
        var reduceMotion = false
        var onWillPreview: () -> Void = {}

        override var mouseDownCanMoveWindow: Bool { false }

        override func resetCursorRects() {
            super.resetCursorRects()
            addCursorRect(bounds, cursor: .openHand)
        }

        override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }

        override func mouseDown(with event: NSEvent) {
            guard let window else { return }
            if window.styleMask.contains(.fullScreen) { return }
            dock?.attach(to: window)
            dock?.beginDrag(NSEvent.mouseLocation)
        }

        override func mouseDragged(with event: NSEvent) {
            dock?.updateDrag(NSEvent.mouseLocation, canDock: canDock)
        }

        override func mouseUp(with event: NSEvent) {
            dock?.endDrag(NSEvent.mouseLocation, canDock: canDock,
                          aspect: aspect, reduceMotion: reduceMotion, onWillPreview: onWillPreview)
        }

        override func viewWillMove(toWindow newWindow: NSWindow?) {
            if newWindow == nil { dock?.cancelDrag() }
            super.viewWillMove(toWindow: newWindow)
        }
    }
}

struct CastEdgeCandidateHint: View {
    let edge: CastDockEdge

    var body: some View {
        let alignment: Alignment = switch edge {
        case .left: .leading
        case .right: .trailing
        case .top: .top
        case .bottom: .bottom
        }
        Image(systemName: "pip.enter")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: OpalControlSize.badgeIconSmall, height: OpalControlSize.badgeIconSmall)
            .opalFloatingGlassCapsule(strokeColor: .accentColor)
            .padding(OpalSpacing.sm)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: alignment)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}
