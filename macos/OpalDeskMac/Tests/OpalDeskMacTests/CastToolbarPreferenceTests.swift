import Foundation
import Testing
@testable import OpalDeskMac

@MainActor
struct CastToolbarPreferenceTests {
    @Test func missingValuePrefersNativeCommandsAndBothExplicitChoicesPersist() throws {
        let name = "CastToolbarPreferenceTests.\(UUID())"
        let defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let preferences = PreferencesStore(defaults: defaults)
        #expect(!preferences.showCastToolbar)
        #expect(defaults.object(forKey: "opaldesk.pref.showCastToolbar") == nil)
        defaults.set(true, forKey: "opaldesk.pref.showCastToolbar")
        #expect(PreferencesStore(defaults: defaults).showCastToolbar)
        preferences.showCastToolbar = false
        #expect(!PreferencesStore(defaults: defaults).showCastToolbar)
        preferences.showCastToolbar = true
        #expect(PreferencesStore(defaults: defaults).showCastToolbar)
    }
}
