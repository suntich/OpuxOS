import AppKit
import Observation
import QuartzCore

/// Presentation of an existing cast window, not another stream or AppKit window.
@MainActor
@Observable
final class CastEdgeWindowController {
    private enum Layout {
        static let animationSeconds: TimeInterval = 0.22
        static let chromeButtons: [NSWindow.ButtonType] = [.closeButton, .miniaturizeButton, .zoomButton]
    }

    @MainActor
    private struct RestoreState {
        let frame: CGRect
        let minimumContent: CGSize
        let minimumFrame: CGSize
        let titleVisibility: NSWindow.TitleVisibility
        let hiddenButtons: [Bool]
        let isOpaque: Bool
        let backgroundColor: NSColor
        let isMovable: Bool
        let frameAutosaveName: String

        init(window: NSWindow, frame: CGRect) {
            self.frame = frame
            minimumContent = window.contentMinSize
            minimumFrame = window.minSize
            titleVisibility = window.titleVisibility
            hiddenButtons = Layout.chromeButtons.map { window.standardWindowButton($0)?.isHidden ?? true }
            isOpaque = window.isOpaque
            backgroundColor = window.backgroundColor ?? .windowBackgroundColor
            isMovable = window.isMovable
            frameAutosaveName = window.frameAutosaveName
        }

        func applyPreviewChrome(to window: NSWindow) {
            if !frameAutosaveName.isEmpty { window.setFrameAutosaveName("") }
            window.contentMinSize = .zero
            window.minSize = .zero
            PopoutCastWindowChrome.setPreview(true, in: window)
            window.titleVisibility = .hidden
            Layout.chromeButtons.forEach { window.standardWindowButton($0)?.isHidden = true }
            window.isOpaque = false
            window.backgroundColor = .clear
            window.isMovable = false
        }

        func restoreChrome(to window: NSWindow) {
            PopoutCastWindowChrome.setPreview(false, in: window)
            window.contentMinSize = minimumContent
            window.minSize = minimumFrame
            window.titleVisibility = titleVisibility
            for (button, hidden) in zip(Layout.chromeButtons, hiddenButtons) {
                window.standardWindowButton(button)?.isHidden = hidden
            }
            window.isOpaque = isOpaque
            window.backgroundColor = backgroundColor
            window.isMovable = isMovable
            if !frameAutosaveName.isEmpty { window.setFrameAutosaveName(frameAutosaveName) }
        }
    }

    private struct Drag {
        let frame: CGRect
        let startPoint: CGPoint
        var moved = false
    }

    private(set) var position: CastDockPosition?
    private(set) var candidateEdge: CastDockEdge?
    private(set) var isDraggingWindow = false

    var isPreview: Bool { position != nil }
    var suppressesCanvasResize: Bool { isPreview || isAnimatingFrame }

    @ObservationIgnored private weak var window: NSWindow?
    @ObservationIgnored private var restoreState: RestoreState?
    @ObservationIgnored private var drag: Drag?
    @ObservationIgnored private var previewDisplay: NSNumber?
    @ObservationIgnored private var previewAspect: CGFloat = 1
    @ObservationIgnored private var frameGeneration = 0
    private var isAnimatingFrame = false

    func attach(to window: NSWindow?) {
        guard self.window !== window else { return }
        if restoreState != nil { restore(reduceMotion: true) } else { cancelDrag() }
        self.window = window
    }

    func beginDrag(_ point: CGPoint) {
        guard let window, !window.styleMask.contains(.fullScreen), !isAnimatingFrame else { return }
        drag = Drag(frame: window.frame, startPoint: point)
        isDraggingWindow = true
    }

    func updateDrag(_ point: CGPoint, canDock: Bool) {
        guard let window, var drag else { return }
        let dx = point.x - drag.startPoint.x
        let dy = point.y - drag.startPoint.y
        guard drag.moved || hypot(dx, dy) >= CastEdgeGeometry.dragThreshold else { return }
        drag.moved = true
        self.drag = drag
        window.setFrameOrigin(CGPoint(x: drag.frame.minX + dx, y: drag.frame.minY + dy))
        guard canDock, !isPreview, let screen = screen(at: point) else {
            candidateEdge = nil
            return
        }
        candidateEdge = CastEdgeGeometry.nearestEdge(to: point, in: screen.visibleFrame, flipped: false, keeping: candidateEdge)
    }

    func endDrag(_ point: CGPoint, canDock: Bool, aspect: CGFloat, reduceMotion: Bool, onWillPreview: () -> Void) {
        guard let drag else { return }
        let previousCandidate = candidateEdge
        self.drag = nil
        isDraggingWindow = false
        candidateEdge = nil
        if let position {
            finishPreviewDrag(drag, position: position, at: point, reduceMotion: reduceMotion)
            return
        }
        guard drag.moved, canDock, let screen = screen(at: point),
              let edge = CastEdgeGeometry.nearestEdge(to: point, in: screen.visibleFrame, flipped: false, keeping: previousCandidate)
        else { return }
        let target = CastDockPosition(edge: edge, point: point, in: screen.visibleFrame)
        park(at: target, on: screen, originalFrame: drag.frame, aspect: aspect,
             reduceMotion: reduceMotion, onWillPreview: onWillPreview)
    }

    func dockNearest(aspect: CGFloat, reduceMotion: Bool, onWillPreview: () -> Void) {
        guard let window, let screen = window.screen ?? NSScreen.main, !window.styleMask.contains(.fullScreen) else { return }
        let center = CGPoint(x: window.frame.midX, y: window.frame.midY)
        let edge = CastEdgeGeometry.closestEdge(to: center, in: screen.visibleFrame, flipped: false)
        park(at: CastDockPosition(edge: edge, point: center, in: screen.visibleFrame), on: screen,
             originalFrame: window.frame, aspect: aspect, reduceMotion: reduceMotion, onWillPreview: onWillPreview)
    }

    func cancelDrag() {
        guard let drag else { return }
        self.drag = nil
        isDraggingWindow = false
        candidateEdge = nil
        if drag.moved { window?.setFrameOrigin(drag.frame.origin) }
    }

    func restore(reduceMotion: Bool, near point: CGPoint? = nil) {
        cancelDrag()
        guard let state = restoreState else { return }
        guard let window else {
            clearPreview()
            return
        }
        let originalCenter = CGPoint(x: state.frame.midX, y: state.frame.midY)
        let targetScreen = screen(at: point ?? originalCenter)
        let target = targetScreen.map { CastEdgeGeometry.restoreFrame(state.frame, in: $0.visibleFrame, near: point) } ?? state.frame
        setFrame(target, in: window, animated: !reduceMotion) { [weak self, weak window] in
            guard let self, let window else { return }
            state.restoreChrome(to: window)
            self.clearPreview()
        }
    }

    func updatePreviewAspect(_ aspect: CGFloat) {
        guard isPreview, aspect.isFinite, aspect > 0, abs(aspect - previewAspect) > 0.002 else { return }
        previewAspect = aspect
        screenParametersChanged()
    }

    func screenParametersChanged() {
        guard let window, let position, drag == nil, !isAnimatingFrame,
              let screen = NSScreen.screens.first(where: { displayID($0) == previewDisplay }) ?? window.screen ?? NSScreen.main
        else { return }
        previewDisplay = displayID(screen)
        let target = previewFrame(at: position, on: screen)
        if window.frame.integral != target.integral { window.setFrame(target, display: true) }
    }

    private func finishPreviewDrag(_ drag: Drag, position: CastDockPosition, at point: CGPoint, reduceMotion: Bool) {
        guard drag.moved else {
            restore(reduceMotion: reduceMotion)
            return
        }
        guard let window, let screen = screen(at: point) else {
            restore(reduceMotion: reduceMotion, near: point)
            return
        }
        let safe = screen.visibleFrame
        let inward = position.edge.distance(from: point, in: safe, flipped: false)
            - position.edge.distance(from: drag.startPoint, in: safe, flipped: false)
        if inward >= CastEdgeGeometry.detachDistance || displayID(screen) != previewDisplay {
            restore(reduceMotion: reduceMotion, near: point)
        } else {
            let target = CastDockPosition(edge: position.edge, point: point, in: safe)
            self.position = target
            setFrame(previewFrame(at: target, on: screen), in: window, animated: !reduceMotion)
        }
    }

    private func park(
        at position: CastDockPosition, on screen: NSScreen, originalFrame: CGRect, aspect: CGFloat,
        reduceMotion: Bool, onWillPreview: () -> Void
    ) {
        guard let window, !isPreview, !isAnimatingFrame else { return }
        restoreState = RestoreState(window: window, frame: originalFrame)
        previewDisplay = displayID(screen)
        previewAspect = aspect
        self.position = position
        onWillPreview()
        restoreState?.applyPreviewChrome(to: window)
        setFrame(previewFrame(at: position, on: screen), in: window, animated: !reduceMotion) { [weak self] in
            self?.screenParametersChanged()
        }
    }

    private func previewFrame(at position: CastDockPosition, on screen: NSScreen) -> CGRect {
        CastEdgeGeometry.previewFrame(at: position, aspect: previewAspect, in: screen.visibleFrame)
    }

    private func screen(at point: CGPoint) -> NSScreen? {
        NSScreen.screens.first { $0.frame.contains(point) } ?? window?.screen ?? NSScreen.main
    }

    private func displayID(_ screen: NSScreen) -> NSNumber? {
        screen.deviceDescription[NSDeviceDescriptionKey("NSScreenNumber")] as? NSNumber
    }

    private func clearPreview() {
        position = nil
        restoreState = nil
        previewDisplay = nil
        isAnimatingFrame = false
    }

    private func setFrame(
        _ frame: CGRect, in window: NSWindow, animated: Bool, completion: @escaping @MainActor () -> Void = {}
    ) {
        frameGeneration &+= 1
        let generation = frameGeneration
        guard animated && window.isVisible && window.frame != frame else {
            window.setFrame(frame, display: true)
            isAnimatingFrame = false
            completion()
            return
        }
        isAnimatingFrame = true
        NSAnimationContext.runAnimationGroup { context in
            context.duration = Layout.animationSeconds
            context.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
            window.animator().setFrame(frame, display: true)
        } completionHandler: { [weak self] in
            Task { @MainActor in
                guard let self, self.frameGeneration == generation else { return }
                self.isAnimatingFrame = false
                completion()
            }
        }
    }
}
