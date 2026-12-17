import AppKit
import Foundation
import OpalDeskCore
import Testing
@testable import OpalDeskMac

struct CastEdgeDockGeometryTests {
    private let canvas = CGRect(x: 10, y: 40, width: 800, height: 520)

    @Test("A collapsed handle parks at center and snaps to each safe edge on release")
    func toolbarDockTargets() {
        let free = CastToolbarPosition(releasedAt: CGPoint(x: 260, y: 200), in: canvas, keeping: nil)
        #expect(free.edge == nil)
        let points: [(CGPoint, CastDockEdge)] = [
            (CGPoint(x: 19, y: 180), .left),
            (CGPoint(x: 807, y: 180), .right),
            (CGPoint(x: 320, y: 62), .top),
            (CGPoint(x: 320, y: 546), .bottom)
        ]
        for (point, side) in points {
            #expect(CastToolbarPosition(releasedAt: point, in: canvas, keeping: nil).edge == side)
        }
    }

    @Test("Expanded controls grow inward from the same persisted edge and stay inside the safe area")
    func expandInward() {
        let anchor = CastToolbarPosition(x: 0, y: 0.25, edge: .left)
        let expanded = CGSize(width: 320, height: 38)
        let collapsed = CGSize(width: 28, height: 50)
        let expandedCenter = anchor.center(in: canvas, element: expanded)
        let collapsedCenter = anchor.center(in: canvas, element: collapsed)
        #expect(expandedCenter.x - expanded.width / 2 == canvas.minX)
        #expect(collapsedCenter.x - collapsed.width / 2 == canvas.minX)
        #expect(expandedCenter.y == collapsedCenter.y)
        let narrow = CGRect(x: 0, y: 34, width: 145, height: 200)
        #expect(anchor.center(in: narrow, element: expanded).x == narrow.midX)
    }

    @Test("A previous side remains stable at a corner but the remaining interior is not a snap target")
    func cornerStability() {
        let corner = CGPoint(x: 28, y: 56)
        #expect(CastEdgeGeometry.nearestEdge(to: corner, in: canvas, flipped: true) == .top)
        #expect(CastEdgeGeometry.nearestEdge(to: corner, in: canvas, flipped: true, keeping: .left) == .left)
        #expect(CastEdgeGeometry.nearestEdge(to: CGPoint(x: 500, y: 355), in: canvas, flipped: true) == nil)
    }

    @Test("Edge preview geometry preserves portrait and landscape video within an offset external screen")
    func previewIsInSafeFrame() {
        let screen = CGRect(x: -1800, y: 48, width: 1800, height: 950)
        for edge in CastDockEdge.allCases {
            let position = CastDockPosition(edge: edge, point: CGPoint(x: -800, y: 475), in: screen)
            for aspect in [CGFloat(9) / 16, CGFloat(16) / 9, CGFloat(1)] {
                let frame = CastEdgeGeometry.previewFrame(at: position, aspect: aspect, in: screen)
                #expect(screen.contains(frame))
                #expect(abs(frame.width / frame.height - aspect) < 0.001)
                #expect(frame.width <= 258 && frame.height <= 254)
                let midpoint = CGPoint(x: frame.midX, y: frame.midY)
                let thickness = edge.isVertical ? frame.width : frame.height
                #expect(abs(edge.distance(from: midpoint, in: screen, flipped: false) - thickness / 2 - 6) < 0.001)
            }
        }
    }

    @Test("Restore is exact on the original screen and stays reachable if a display is removed")
    func restoreAfterDisplayChange() {
        let original = CGRect(x: -1300, y: 140, width: 810, height: 660)
        let external = CGRect(x: -1600, y: 42, width: 1600, height: 900)
        #expect(CastEdgeGeometry.restoreFrame(original, in: external) == original)
        let remaining = CGRect(x: 0, y: 52, width: 1400, height: 880)
        let clamped = CastEdgeGeometry.restoreFrame(original, in: remaining)
        #expect(remaining.contains(clamped))
        #expect(clamped.size == original.size)
        let drop = CGPoint(x: 850, y: 560)
        let atPointer = CastEdgeGeometry.restoreFrame(original, in: remaining, near: drop)
        #expect(atPointer.midX == drop.x)
        #expect(remaining.contains(atPointer))
    }
}

@MainActor
struct CastEdgeDockPresentationTests {
    @Test("Toolbar position persists per window type and explicit collapse survives canvas edge hover")
    func toolbarStateAndPersistence() throws {
        let domain = "opalcast.tests.edge.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: domain))
        defer { defaults.removePersistentDomain(forName: domain) }
        let display = HoverToolbarController(positionKey: HoverToolbarController.displayPositionKey, defaults: defaults)
        let popup = HoverToolbarController(positionKey: HoverToolbarController.appPositionKey, defaults: defaults)
        display.collapse()
        display.handleTopEdgeHover(true)
        #expect(!display.isVisible(forceVisible: false))
        display.revealFromHandle()
        #expect(display.isVisible(forceVisible: false))
        let parked = CastToolbarPosition(x: 1, y: 0.72, edge: .right)
        display.place(at: parked)
        #expect(popup.position == .initial)
        let nextDisplay = HoverToolbarController(positionKey: HoverToolbarController.displayPositionKey, defaults: defaults)
        #expect(nextDisplay.position == parked)
        nextDisplay.handleCanvasInteract()
        nextDisplay.handleTopEdgeHover(true)
        #expect(!nextDisplay.isVisible(forceVisible: false))
        display.onDisappear()
        popup.onDisappear()
        nextDisplay.onDisappear()
    }

    @Test("Native app window keeps identity, blocks preview resize publication, and restores original geometry")
    func nativeWindowRoundTrip() throws {
        _ = NSApplication.shared
        let safe = try #require(NSScreen.main?.visibleFrame)
        let seed = CGRect(x: safe.midX - 200, y: safe.midY - 180, width: 410, height: 360)
        let window = NSWindow(contentRect: seed, styleMask: [.titled, .resizable, .miniaturizable], backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        defer { window.close() }
        let dock = CastEdgeWindowController()
        dock.attach(to: window)
        let content = window.contentView
        let initial = window.frame
        let minimum = CGSize(width: 340, height: 260)
        window.minSize = minimum
        var pauses = 0

        let first = CGPoint(x: initial.midX, y: initial.maxY - 20)
        let target = CGPoint(x: safe.minX + 8, y: safe.midY)
        dock.beginDrag(first)
        #expect(dock.isDraggingWindow)
        dock.updateDrag(target, canDock: true)
        #expect(dock.candidateEdge == .left)
        #expect(!dock.isPreview)
        dock.endDrag(target, canDock: true, aspect: 9.0 / 16, reduceMotion: true) { pauses += 1 }

        #expect(dock.isPreview && dock.suppressesCanvasResize)
        #expect(!dock.isDraggingWindow)
        #expect(window.contentView === content)
        #expect(window.frame.width < initial.width)
        #expect(window.frame.height < initial.height)
        #expect(safe.contains(window.frame))
        #expect(pauses == 1)

        dock.updatePreviewAspect(16.0 / 9)
        #expect(abs(window.frame.width / window.frame.height - 16.0 / 9) < 0.03)
        #expect(dock.position?.edge == .left && dock.suppressesCanvasResize)
        #expect(window.contentView === content)
        #expect(pauses == 1)
        let click = CGPoint(x: window.frame.midX, y: window.frame.midY)
        dock.beginDrag(click)
        dock.endDrag(click, canDock: false, aspect: 1, reduceMotion: true) { Issue.record("Docked click never starts another preview") }
        #expect(!dock.isPreview && !dock.suppressesCanvasResize)
        #expect(window.frame == initial)
        #expect(window.minSize == minimum)
        #expect(window.contentView === content)
    }

    @Test("Dragging along an edge stays parked, while dragging inward restores near the drop point")
    func previewDragUsesInwardDisplacement() throws {
        _ = NSApplication.shared
        let safe = try #require(NSScreen.main?.visibleFrame)
        let start = CGRect(x: safe.minX + 80, y: safe.midY - 155, width: 300, height: 310)
        let window = NSWindow(contentRect: start, styleMask: [.titled, .resizable], backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        defer { window.close() }
        let original = window.frame
        let dock = CastEdgeWindowController()
        dock.attach(to: window)
        let origin = CGPoint(x: window.frame.midX, y: window.frame.midY)
        let park = CGPoint(x: safe.minX + 8, y: safe.midY)
        dock.beginDrag(origin)
        dock.updateDrag(park, canDock: true)
        dock.endDrag(park, canDock: true, aspect: 16.0 / 9, reduceMotion: true) {}
        #expect(dock.position?.edge == .left)

        let center = CGPoint(x: window.frame.midX, y: window.frame.midY)
        let along = CGPoint(x: center.x, y: center.y + 42)
        dock.beginDrag(center)
        dock.updateDrag(along, canDock: false)
        dock.endDrag(along, canDock: false, aspect: 1, reduceMotion: true) {}
        #expect(dock.isPreview)

        let moved = CGPoint(x: window.frame.midX, y: window.frame.midY)
        let inside = CGPoint(x: safe.midX + 32, y: moved.y)
        dock.beginDrag(moved)
        dock.updateDrag(inside, canDock: false)
        dock.endDrag(inside, canDock: false, aspect: 1, reduceMotion: true) {}
        #expect(!dock.isPreview)
        #expect(window.frame.size == original.size)
        #expect(abs(window.frame.midX - inside.x) <= 1)
    }

    @Test("Native preview strings are available in both app languages")
    func stringsAreBundled() {
        let key = "cast.edge.preview_enter"
        #expect(OpalL10n.text(key, language: .en) == "Park at the screen edge")
        #expect(OpalL10n.text(key, language: .zhHans) == "贴边缩成预览")
    }
}
