import AppKit
import OpalDeskCore

/// AppKit owns validation, menu bar rendering, keyboard equivalents and focus.
@MainActor
final class NativeCastMenuController: NSObject, NSMenuDelegate {
    private weak var model: AppModel?
    private let openWindow: (String, String?) -> Void
    private let root = NSMenuItem()

    init(model: AppModel, openWindow: @escaping (String, String?) -> Void) {
        self.model = model
        self.openWindow = openWindow
        super.init()
        let menu = NSMenu()
        menu.delegate = self
        root.submenu = menu
    }

    func install(in application: NSApplication = .shared) {
        guard let bar = application.mainMenu else { return }
        root.title = OpalL10n.text("cast.edge.menu_title")
        if root.menu !== bar {
            root.menu?.removeItem(root)
            let beforeWindow = application.windowsMenu.flatMap { windows in
                bar.items.firstIndex { $0.submenu === windows }
            } ?? max(1, bar.numberOfItems - 1)
            bar.insertItem(root, at: min(beforeWindow, bar.numberOfItems))
        }
        if let submenu = root.submenu { menuNeedsUpdate(submenu) }
    }

    func menuNeedsUpdate(_ menu: NSMenu) {
        guard let model else { return }
        let commands = NativeCastMenuItems(model: model, openWindow: openWindow)
        menu.items = commands.makeItems()
    }
}

@MainActor
final class NativeCastMenuAction: NSObject, NSMenuItemValidation {
    private let enabled: Bool
    private let perform: () -> Void

    init(enabled: Bool, perform: @escaping () -> Void) {
        self.enabled = enabled
        self.perform = perform
    }

    static func make(
        _ title: String, icon: String?, enabled: Bool, checked: Bool,
        shortcut: String, modifiers: NSEvent.ModifierFlags, perform: @escaping () -> Void
    ) -> NSMenuItem {
        let handler = NativeCastMenuAction(enabled: enabled, perform: perform)
        let item = NSMenuItem(title: title, action: #selector(invoke(_:)), keyEquivalent: shortcut)
        item.representedObject = handler // NSMenuItem.target is weak.
        item.target = handler
        item.keyEquivalentModifierMask = modifiers
        item.isEnabled = enabled
        item.state = checked ? .on : .off
        if let icon { item.image = NSImage(systemSymbolName: icon, accessibilityDescription: nil) }
        return item
    }

    func validateMenuItem(_ menuItem: NSMenuItem) -> Bool { enabled }

    @objc private func invoke(_ item: NSMenuItem) {
        if enabled && item.isEnabled { perform() }
    }
}
