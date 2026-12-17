import AppKit

enum CastMenuWindowScope: Equatable {
    case desktop
    case standalone(UUID)

    @MainActor
    static func resolve(key: NSWindow?, desktop: NSWindow?, standalones: [(UUID, NSWindow?)]) -> Self? {
        guard let key, key.attachedSheet == nil else { return nil }
        if key === desktop { return .desktop }
        return standalones.first { $0.1 === key }.map { .standalone($0.0) }
    }
}

/// Token keeps a queued menu action from following focus (or reconnection) to a new device.
struct CastMenuOwnership: Equatable {
    let scope: CastMenuWindowScope
    let sessionGeneration: UInt64
    let authenticated: Bool
    let window: ObjectIdentifier

    @MainActor
    static func current(model: AppModel, key: NSWindow? = NSApp?.keyWindow) -> Self? {
        let controllers = model.popoutManager.controllers
        guard let key, let scope = CastMenuWindowScope.resolve(
            key: key,
            desktop: model.isShowingDisplayCanvas ? model.mainDisplayWindow : nil,
            standalones: controllers.map { ($0.id, $0.hostWindow) }
        ) else { return nil }
        switch scope {
        case .desktop:
            return Self(scope: scope, sessionGeneration: model.activeSessionGeneration,
                        authenticated: model.isAuthenticated, window: ObjectIdentifier(key))
        case .standalone(let id):
            guard let controller = controllers.first(where: { $0.id == id }) else { return nil }
            return Self(scope: scope, sessionGeneration: controller.connectionGeneration,
                        authenticated: controller.isAuthenticated, window: ObjectIdentifier(key))
        }
    }
}
