import Foundation
import Testing
@testable import OpalDeskMac

struct CastPerformanceHUDTests {
    @Test func freeMovementIsBoundedAndPreservesPositionThroughNarrowResizes() {
        let travel = CGSize(width: 640, height: 360)
        let center = HUDPlacement.initial.moved(by: CGSize(width: -320, height: 180), travel: travel)
        #expect(center.offset(travel: CGSize(width: 360, height: 640)) == CGSize(width: 180, height: 320))
        let lower = center.moved(by: CGSize(width: -90, height: 600), travel: CGSize(width: 0, height: 360))
        #expect(lower.offset(travel: travel) == CGSize(width: 320, height: 360))
        #expect(lower.moved(by: CGSize(width: 500, height: -500), travel: travel) == .initial)
    }

    @Test func resetAndInvalidDataAreLocalToTheHUD() throws {
        let suite = "CastHUDTests.\(UUID())"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let sentinel = "toolbar"
        defaults.set(sentinel, forKey: "cast.display.toolbarPlacement")
        defaults.set(["x": -1, "y": 1], forKey: HUDPlacement.key)
        #expect(HUDPlacement.load(from: defaults) == .initial)
        let position = HUDPlacement(x: 0.33, y: 0.85)
        position.save(in: defaults)
        #expect(HUDPlacement.load(from: defaults) == position)
        HUDPlacement.initial.save(in: defaults)
        #expect(defaults.object(forKey: HUDPlacement.key) == nil)
        #expect(defaults.string(forKey: "cast.display.toolbarPlacement") == sentinel)
    }
}
