import Foundation
import Testing
@testable import OpalDeskMac

@MainActor
@Test("Frame rate preferences survive relaunch without confusing Auto with an absent key")
func targetFPSPersistence() throws {
    let suite = "fps-test-" + UUID().uuidString
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    let prefs = PreferencesStore(defaults: defaults)
    #expect(prefs.targetFPS == 60)
    for fps in [120, 144, 165, 174, 185, 0] {
        prefs.targetFPS = fps
        #expect(PreferencesStore(defaults: defaults).targetFPS == fps)
    }
    defaults.set(186, forKey: "opaldesk.pref.fps")
    #expect(PreferencesStore(defaults: defaults).targetFPS == 60)
}
