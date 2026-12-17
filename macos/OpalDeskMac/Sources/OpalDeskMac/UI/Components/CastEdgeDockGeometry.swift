import Foundation

enum CastDockEdge: String, CaseIterable, Codable {
    case left, right, top, bottom

    var isVertical: Bool { self == .left || self == .right }

    var inwardSymbol: String {
        switch self {
        case .left: "chevron.right"
        case .right: "chevron.left"
        case .top: "chevron.down"
        case .bottom: "chevron.up"
        }
    }

    func distance(from point: CGPoint, in bounds: CGRect, flipped: Bool) -> CGFloat {
        switch self {
        case .left: point.x - bounds.minX
        case .right: bounds.maxX - point.x
        case .top: flipped ? point.y - bounds.minY : bounds.maxY - point.y
        case .bottom: flipped ? bounds.maxY - point.y : point.y - bounds.minY
        }
    }
}

struct CastDockPosition: Equatable {
    let edge: CastDockEdge
    let fraction: CGFloat

    init(edge: CastDockEdge, point: CGPoint, in bounds: CGRect) {
        self.edge = edge
        let offset = edge.isVertical ? point.y - bounds.minY : point.x - bounds.minX
        let length = edge.isVertical ? bounds.height : bounds.width
        fraction = CastEdgeGeometry.unit(offset, over: length)
    }

    func center(in bounds: CGRect, flipped: Bool) -> CGPoint {
        let x = bounds.minX + fraction * bounds.width
        let y = bounds.minY + fraction * bounds.height
        switch edge {
        case .left: return CGPoint(x: bounds.minX, y: y)
        case .right: return CGPoint(x: bounds.maxX, y: y)
        case .top: return CGPoint(x: x, y: flipped ? bounds.minY : bounds.maxY)
        case .bottom: return CGPoint(x: x, y: flipped ? bounds.maxY : bounds.minY)
        }
    }
}

struct CastToolbarPosition: Codable, Equatable {
    let x: CGFloat
    let y: CGFloat
    let edge: CastDockEdge?

    static let initial = CastToolbarPosition(x: 0.5, y: 0, edge: nil)

    init(x: CGFloat, y: CGFloat, edge: CastDockEdge?) {
        self.x = x
        self.y = y
        self.edge = edge
    }

    init(releasedAt point: CGPoint, in bounds: CGRect, keeping currentEdge: CastDockEdge?) {
        x = CastEdgeGeometry.unit(point.x - bounds.minX, over: bounds.width)
        y = CastEdgeGeometry.unit(point.y - bounds.minY, over: bounds.height)
        edge = CastEdgeGeometry.nearestEdge(to: point, in: bounds, flipped: true, keeping: currentEdge)
    }

    var isValid: Bool { (0...1).contains(x) && (0...1).contains(y) }

    func center(in bounds: CGRect, element: CGSize) -> CGPoint {
        let anchor = CGPoint(
            x: bounds.minX + (edge == .left ? 0 : edge == .right ? 1 : x) * bounds.width,
            y: bounds.minY + (edge == .top ? 0 : edge == .bottom ? 1 : y) * bounds.height
        )
        return CastEdgeGeometry.center(anchor, fitting: element, inside: bounds)
    }
}

enum CastEdgeGeometry {
    static let snapDistance: CGFloat = 24
    static let detachDistance: CGFloat = 36
    static let dragThreshold: CGFloat = 4
    private static let edgeRetentionMargin: CGFloat = 4
    private static let previewInset: CGFloat = 6
    private static let maxPreviewWidth: CGFloat = 258
    private static let maxPreviewHeight: CGFloat = 254
    private static let previewScreenFraction: CGFloat = 0.34
    private static let restoreCursorHeightFraction: CGFloat = 0.8

    static func unit(_ offset: CGFloat, over length: CGFloat) -> CGFloat {
        guard offset.isFinite, length.isFinite, length > 0 else { return 0.5 }
        return min(max(offset / length, 0), 1)
    }

    static func closestEdge(to point: CGPoint, in bounds: CGRect, flipped: Bool) -> CastDockEdge {
        CastDockEdge.allCases.min {
            $0.distance(from: point, in: bounds, flipped: flipped) < $1.distance(from: point, in: bounds, flipped: flipped)
        } ?? .right
    }

    static func nearestEdge(
        to point: CGPoint,
        in bounds: CGRect,
        flipped: Bool,
        keeping existing: CastDockEdge? = nil
    ) -> CastDockEdge? {
        guard bounds.width > 0 && bounds.height > 0 else { return nil }
        let nearest = closestEdge(to: point, in: bounds, flipped: flipped)
        let distance = nearest.distance(from: point, in: bounds, flipped: flipped)
        if let existing {
            let previous = existing.distance(from: point, in: bounds, flipped: flipped)
            if previous <= snapDistance && previous <= distance + edgeRetentionMargin { return existing }
        }
        return distance <= snapDistance ? nearest : nil
    }

    static func center(_ target: CGPoint, fitting size: CGSize, inside bounds: CGRect) -> CGPoint {
        let halfWidth = min(max(size.width, 0), bounds.width) / 2
        let halfHeight = min(max(size.height, 0), bounds.height) / 2
        return CGPoint(
            x: min(max(target.x, bounds.minX + halfWidth), bounds.maxX - halfWidth),
            y: min(max(target.y, bounds.minY + halfHeight), bounds.maxY - halfHeight)
        )
    }

    static func previewFrame(at placement: CastDockPosition, aspect: CGFloat, in visibleFrame: CGRect) -> CGRect {
        let safe = visibleFrame.insetBy(dx: previewInset, dy: previewInset)
        let limit = CGSize(
            width: min(maxPreviewWidth, max(0, safe.width * previewScreenFraction)),
            height: min(maxPreviewHeight, max(0, safe.height * previewScreenFraction))
        )
        let validAspect = aspect.isFinite && aspect > 0 ? aspect : 1
        let height = min(limit.height, limit.width / validAspect)
        let size = CGSize(width: height * validAspect, height: height)
        let dockCenter = center(placement.center(in: safe, flipped: false), fitting: size, inside: safe)
        return CGRect(x: dockCenter.x - size.width / 2, y: dockCenter.y - size.height / 2, width: size.width, height: size.height)
    }

    static func restoreFrame(_ original: CGRect, in visibleFrame: CGRect, near pointer: CGPoint? = nil) -> CGRect {
        let width = min(original.width, visibleFrame.width)
        let height = min(original.height, visibleFrame.height)
        let candidate = pointer.map { CGPoint(x: $0.x - width / 2, y: $0.y - height * restoreCursorHeightFraction) }
            ?? original.origin
        return CGRect(
            x: min(max(candidate.x, visibleFrame.minX), visibleFrame.maxX - width),
            y: min(max(candidate.y, visibleFrame.minY), visibleFrame.maxY - height),
            width: width,
            height: height
        )
    }
}
