import AppKit
import Foundation
import OpalDeskCore
import Testing
@testable import OpalDeskMac

@MainActor
struct NativeCastCommandsTests {
    @Test func twoStandaloneWindowsAndUtilitiesCannotFallThroughToMainCast() {
        _ = NSApplication.shared
        let display = makeWindow()
        let first = makeWindow()
        let second = makeWindow()
        let utility = makeWindow()
        defer { [display, first, second, utility].forEach { $0.close() } }

        let firstID = UUID()
        let secondID = UUID()
        let windows: [(UUID, NSWindow?)] = [(firstID, first), (secondID, second)]
        #expect(CastMenuWindowScope.resolve(key: display, desktop: display, standalones: windows) == .desktop)
        #expect(CastMenuWindowScope.resolve(key: first, desktop: display, standalones: windows) == .standalone(firstID))
        #expect(CastMenuWindowScope.resolve(key: second, desktop: display, standalones: windows) == .standalone(secondID))
        #expect(CastMenuWindowScope.resolve(key: utility, desktop: display, standalones: windows) == nil)
        #expect(CastMenuWindowScope.resolve(key: nil, desktop: display, standalones: windows) == nil)
        #expect(CastMenuWindowScope.resolve(key: display, desktop: nil, standalones: windows) == nil)
    }

    @Test func reopeningOrDroppingAuthInvalidatesRetainedMenuOwnership() {
        let marker = ObjectIdentifier(NSObject())
        let first = CastMenuOwnership(scope: .desktop, sessionGeneration: 1, authenticated: true, window: marker)
        #expect(first != CastMenuOwnership(scope: .desktop, sessionGeneration: 2, authenticated: true, window: marker))
        #expect(first != CastMenuOwnership(scope: .desktop, sessionGeneration: 1, authenticated: false, window: marker))
        #expect(first != CastMenuOwnership(scope: .standalone(UUID()), sessionGeneration: 1, authenticated: true, window: marker))
    }

    @Test func quickWorkspaceSurfacesShareOneNonReplayableRequest() {
        let state = WorkspaceQuickState()
        state.receive(Data(#"{"workspaceQuickVersion":1}"#.utf8), eligible: true)
        var requests = 0
        let send: (WorkspaceQuickRequest) -> Bool = { _ in requests += 1; return true }
        state.present(from: .castMenu, send: send)
        #expect(state.surface == .castMenu)
        state.present(from: .floatingToolbar, send: send)
        #expect(state.surface == .castMenu)
        #expect(requests == 1)
        state.dismiss(from: .floatingToolbar)
        #expect(state.surface == .castMenu && state.waiting)
        state.reset()
        #expect(!state.isPanelOpen && !state.waiting)
    }

    @Test func appKitMenuRoutesClicksAndRetainsStandardKeyEquivalents() throws {
        _ = NSApplication.shared
        var clicks = 0
        let menu = NSMenu()
        let enabled = NativeCastMenuAction.make("Back", icon: "chevron.backward", enabled: true, checked: false,
                                                shortcut: "[", modifiers: [.command]) { clicks += 1 }
        let disabled = NativeCastMenuAction.make("No cast", icon: nil, enabled: false, checked: false,
                                                 shortcut: "+", modifiers: [.command]) { clicks += 100 }
        menu.items = [enabled, disabled]
        menu.update()
        #expect(enabled.isEnabled && !disabled.isEnabled)
        menu.performActionForItem(at: 0)
        #expect(clicks == 1)
        let event = try #require(NSEvent.keyEvent(with: .keyDown, location: .zero, modifierFlags: .command,
                                                timestamp: 0, windowNumber: 0, context: nil,
                                                characters: "[", charactersIgnoringModifiers: "[",
                                                isARepeat: false, keyCode: 33))
        #expect(menu.performKeyEquivalent(with: event))
        #expect(clicks == 2)
        menu.performActionForItem(at: 1)
        #expect(clicks == 2)
    }

    @Test func nativeMenuUsesBothLanguagesAndFullscreenExitLabelsAreDistinct() {
        for language: AppLanguage in [.en, .zhHans] {
            #expect(OpalL10n.text("cast.edge.menu_open_quick", language: language) != "cast.edge.menu_open_quick")
            #expect(OpalL10n.text("display.exit_fullscreen", language: language) !=
                    OpalL10n.text("cast.edge.exit_local_fullscreen", language: language))
            #expect(OpalL10n.text("cast.edge.show_fullscreen_exits", language: language) != "cast.edge.show_fullscreen_exits")
        }
    }

    private func makeWindow() -> NSWindow {
        let window = NSWindow(contentRect: CGRect(x: 0, y: 0, width: 400, height: 360),
                              styleMask: [.titled, .closable, .miniaturizable, .resizable],
                              backing: .buffered, defer: false)
        window.isReleasedWhenClosed = false
        return window
    }
}
