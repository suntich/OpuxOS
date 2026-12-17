import OpalDeskCore
import SwiftUI

enum CastToolbarLayout {
    static let edgeMargin: CGFloat = 7
    static let topHitPadding: CGFloat = 4
    static let controlSize = OpalControlSize.iconButtonCompact
    static let spacing = OpalSpacing.xxs
    static let insets = OpalSpacing.sm

    static func controlsWidth(in availableWidth: CGFloat, canCollapse: Bool) -> CGFloat {
        let fixedControls: CGFloat = canCollapse ? 2 : 1
        return max(0, availableWidth - (controlSize + spacing) * fixedControls - insets * 2)
    }
    static let gripDotSize: CGFloat = 2
    static let gripDotGap: CGFloat = 2
    static let grabberLength: CGFloat = 50
    static let grabberTouchThickness: CGFloat = 28
    static let grabberBodyThickness: CGFloat = 18
    static let edgeBodyThickness: CGFloat = 12
}

/// The toolbar and its collapsed handle share one portable anchor. Only the actual chrome
/// is hit-testable, so the transparent overlay remains a normal remote input surface.
struct CastFloatingToolbar<Controls: View>: View {
    let controller: HoverToolbarController
    let isExpanded: Bool
    let topPadding: CGFloat
    var canCollapse = true
    @ViewBuilder let controls: (CGFloat) -> Controls

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var expandedSize: CGSize = .zero
    @GestureState private var dragTranslation: CGSize?

    var body: some View {
        GeometryReader { proxy in
            let bounds = availableSpace(in: proxy.size)
            if isExpanded {
                let element = expandedSize == .zero ? CGSize(width: bounds.width, height: 36) : expandedSize
                HStack(spacing: CastToolbarLayout.spacing) {
                    dragGrip(bounds: bounds, element: element)
                    controls(CastToolbarLayout.controlsWidth(in: bounds.width, canCollapse: canCollapse))
                    if canCollapse {
                        OpalGlassIconButton(
                            systemName: "chevron.down",
                            tint: .white,
                            size: CastToolbarLayout.controlSize,
                            iconSize: 10,
                            helpText: OpalL10n.text("cast.edge.toolbar_collapse")
                        ) { controller.collapse() }
                    }
                }
                .padding(.horizontal, CastToolbarLayout.insets)
                .padding(.vertical, OpalSpacing.xxs)
                .opalFloatingGlassCapsule()
                .onGeometryChange(for: CGSize.self) { $0.size } action: { expandedSize = $0 }
                .onHover { controller.handleToolbarHover($0) }
                .position(renderedCenter(in: bounds, element: element))
                .transition(.opacity)
            } else {
                let edge = controller.position.edge
                let size = hitSize(along: edge)
                let previewEdge = dragTranslation.flatMap { translation in
                    CastEdgeGeometry.nearestEdge(
                        to: translatedCenter(in: bounds, element: size, by: translation),
                        in: bounds, flipped: true, keeping: edge
                    )
                }
                Button(action: controller.revealFromHandle) {
                    collapsedGlass(along: edge, highlight: previewEdge != nil)
                        .frame(width: size.width, height: size.height, alignment: glassAlignment(along: edge))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help(OpalL10n.text("cast.edge.toolbar_show"))
                .accessibilityLabel(OpalL10n.text("cast.edge.toolbar_show"))
                .highPriorityGesture(positionDrag(in: bounds, element: size))
                .position(renderedCenter(in: bounds, element: size))
                .transition(.opacity)
            }
        }
        .onChange(of: dragTranslation != nil) { _, dragging in
            controller.setToolbarDragging(dragging && isExpanded)
        }
        .onDisappear { controller.setToolbarDragging(false) }
    }

    private func availableSpace(in size: CGSize) -> CGRect {
        let top = min(max(topPadding, CastToolbarLayout.topHitPadding), max(0, size.height - 1))
        let side = min(CastToolbarLayout.edgeMargin, max(0, (size.width - 1) / 2))
        return CGRect(x: side, y: top, width: max(0, size.width - side * 2), height: max(0, size.height - top - CastToolbarLayout.edgeMargin))
    }

    private func dragGrip(bounds: CGRect, element: CGSize) -> some View {
        VStack(spacing: CastToolbarLayout.gripDotGap) {
            ForEach(0..<3) { _ in
                HStack(spacing: CastToolbarLayout.gripDotGap) {
                    gripDot
                    gripDot
                }
            }
        }
        .foregroundStyle(.white.opacity(0.86))
        .frame(width: CastToolbarLayout.controlSize, height: CastToolbarLayout.grabberTouchThickness)
        .contentShape(Rectangle())
        .help(OpalL10n.text("display.toolbar_drag"))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(OpalL10n.text("display.toolbar_drag"))
        .gesture(positionDrag(in: bounds, element: element))
    }

    private var gripDot: some View {
        Circle().frame(width: CastToolbarLayout.gripDotSize, height: CastToolbarLayout.gripDotSize)
    }

    private func collapsedGlass(along edge: CastDockEdge?, highlight: Bool) -> some View {
        let vertical = edge?.isVertical == true
        let thickness = edge == nil ? CastToolbarLayout.grabberBodyThickness : CastToolbarLayout.edgeBodyThickness
        return Image(systemName: edge?.inwardSymbol ?? "ellipsis")
            .font(.system(size: 8, weight: .bold))
            .foregroundStyle(.white.opacity(0.92))
            .frame(width: vertical ? thickness : CastToolbarLayout.grabberLength,
                   height: vertical ? CastToolbarLayout.grabberLength : thickness)
            .opalFloatingGlassCapsule(strokeColor: highlight ? .accentColor : nil)
            .accessibilityHidden(true)
    }

    private func hitSize(along edge: CastDockEdge?) -> CGSize {
        let vertical = edge?.isVertical == true
        return CGSize(width: vertical ? CastToolbarLayout.grabberTouchThickness : CastToolbarLayout.grabberLength,
                      height: vertical ? CastToolbarLayout.grabberLength : CastToolbarLayout.grabberTouchThickness)
    }

    private func glassAlignment(along edge: CastDockEdge?) -> Alignment {
        switch edge {
        case .left: .leading
        case .right: .trailing
        case .top: .top
        case .bottom: .bottom
        case nil: .center
        }
    }

    private func positionDrag(in bounds: CGRect, element: CGSize) -> some Gesture {
        DragGesture(minimumDistance: CastEdgeGeometry.dragThreshold, coordinateSpace: .global)
            .updating($dragTranslation) { value, state, transaction in
                transaction.animation = nil
                state = value.translation
            }
            .onEnded { value in
                let point = translatedCenter(in: bounds, element: element, by: value.translation)
                withAnimation(OpalMotion.animation(OpalMotion.quick, reduceMotion: reduceMotion)) {
                    controller.place(at: CastToolbarPosition(releasedAt: point, in: bounds, keeping: controller.position.edge))
                }
            }
    }

    private func translatedCenter(in bounds: CGRect, element: CGSize, by translation: CGSize) -> CGPoint {
        let origin = controller.position.center(in: bounds, element: element)
        return CGPoint(x: origin.x + translation.width, y: origin.y + translation.height)
    }

    private func renderedCenter(in bounds: CGRect, element: CGSize) -> CGPoint {
        if let dragTranslation {
            return CastEdgeGeometry.center(translatedCenter(in: bounds, element: element, by: dragTranslation),
                                           fitting: element, inside: bounds)
        }
        return controller.position.center(in: bounds, element: element)
    }
}
