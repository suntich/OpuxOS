import OpalDeskCore
import SwiftUI

/// Fractions of the available *travel*, not of the video or of the full screen.
/// A narrow window with no horizontal travel must not erase the previous horizontal anchor.
struct HUDPlacement: Equatable {
    static let initial = HUDPlacement(x: 1, y: 0)
    static let key = "cast.display.hudPlacement"
    let x: CGFloat
    let y: CGFloat

    func moved(by translation: CGSize, travel: CGSize) -> Self {
        HUDPlacement(
            x: travel.width > 0 ? CastEdgeGeometry.unit(x * travel.width + translation.width, over: travel.width) : x,
            y: travel.height > 0 ? CastEdgeGeometry.unit(y * travel.height + translation.height, over: travel.height) : y
        )
    }

    func offset(travel: CGSize) -> CGSize {
        CGSize(width: x * max(0, travel.width), height: y * max(0, travel.height))
    }

    static func load(from defaults: UserDefaults) -> Self {
        guard let saved = defaults.dictionary(forKey: key),
              let x = saved["x"] as? Double, let y = saved["y"] as? Double,
              (0...1).contains(x), (0...1).contains(y) else { return .initial }
        return Self(x: x, y: y)
    }

    func save(in defaults: UserDefaults) {
        if self == .initial { defaults.removeObject(forKey: Self.key) }
        else { defaults.set(["x": Double(x), "y": Double(y)], forKey: Self.key) }
    }
}

/// Keep the gesture local to the capsule. Neither the video view nor the toolbar
/// participates in movement, and cancelled gestures never write preferences.
struct CastPerformanceHUD<Content: View>: View {
    var defaults: UserDefaults = .standard
    @ViewBuilder let content: () -> Content
    @State private var placement = HUDPlacement.initial
    @State private var footprint = CGSize.zero
    @GestureState private var translation = CGSize.zero

    var body: some View {
        GeometryReader { proxy in
            let travel = CGSize(width: proxy.size.width - footprint.width, height: proxy.size.height - footprint.height)
            let position = placement.moved(by: translation, travel: travel)
            content()
                .contentShape(Rectangle())
                .onGeometryChange(for: CGSize.self) { $0.size } action: { footprint = $0 }
                .gesture(DragGesture(minimumDistance: CastEdgeGeometry.dragThreshold, coordinateSpace: .global)
                    .updating($translation) { value, current, transaction in
                        transaction.animation = nil
                        current = value.translation
                    }
                    .onEnded { commit(placement.moved(by: $0.translation, travel: travel)) }
                )
                .onTapGesture(count: 2) { commit(.initial) }
                .help(OpalL10n.text("settings.hud.sub"))
                .accessibilityElement(children: .combine)
                .accessibilityHint(OpalL10n.text("settings.hud.sub"))
                .accessibilityAction { commit(.initial) }
                .accessibilityIdentifier("cast.performance.hud")
                .focusable()
                .onKeyPress(keys: [.leftArrow, .rightArrow, .upArrow, .downArrow, .return, .space]) { event in
                    let step: CGFloat = 12
                    var delta = CGSize.zero
                    switch event.key {
                    case .leftArrow: delta.width = -step
                    case .rightArrow: delta.width = step
                    case .upArrow: delta.height = -step
                    case .downArrow: delta.height = step
                    default: commit(.initial); return .handled
                    }
                    commit(placement.moved(by: delta, travel: travel))
                    return .handled
                }
                .offset(position.offset(travel: travel))
                .opacity(footprint == .zero ? 0 : 1)
        }
        .onAppear { placement = HUDPlacement.load(from: defaults) }
    }

    private func commit(_ next: HUDPlacement) {
        guard placement != next else { return }
        placement = next
        next.save(in: defaults)
    }
}
