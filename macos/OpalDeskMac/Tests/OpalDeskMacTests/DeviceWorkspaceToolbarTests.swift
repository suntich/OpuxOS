import AppKit
import OpalDeskCore
import SwiftUI
import Testing
@testable import OpalDeskMac

@MainActor
struct DeviceWorkspaceToolbarTests {
    @Test(arguments: [AppLanguage.zhHans, .en])
    func bothPresentationsPreserveStoredLayoutAndAccessibleNames(_ language: AppLanguage) throws {
        let full = DeviceWorkspaceToolbar.options(showLabels: true, language: language)
        let compact = DeviceWorkspaceToolbar.options(showLabels: false, language: language)
        #expect(full.map(\.value) == ["list", "grid", "large"])
        #expect(compact.map(\.value) == full.map(\.value))
        #expect(compact.allSatisfy { $0.label.isEmpty })
        let labels = language == .en ? ["List", "Grid", "Large cards"] : ["列表", "网格", "大图卡片"]
        #expect(full.map(\.label) == labels)
        #expect(compact.compactMap(\.accessibilityLabel) == labels)
        #expect(Set(compact.compactMap(\.icon)).count == compact.count)
        for option in compact {
            let symbol = try #require(option.icon)
            #expect(NSImage(systemSymbolName: symbol, accessibilityDescription: nil) != nil)
        }
    }

    @Test(arguments: [AppLanguage.zhHans, .en])
    func changingLayoutDoesNotMoveSearchOrChangeTheWidthBreakpoint(_ language: AppLanguage) throws {
        for showLabels in [true, false] {
            let options = DeviceWorkspaceToolbar.options(showLabels: showLabels, language: language)
            let sizes = options.map { option in
                NSHostingView(rootView: OpalSegmentedControl(
                    selection: .constant(option.value), options: options, compact: true, equalWidths: true
                )).fittingSize
            }
            let first = try #require(sizes.first)
            #expect(first.width >= CGFloat(options.count) * OpalControlSize.iconButtonCompact)
            #expect(sizes.allSatisfy { $0 == first })
            let searchSizes = ["", "OpalDesk"].map { query in
                NSHostingView(rootView: OpalSearchField(placeholder: "Search", text: .constant(query))).fittingSize
            }
            #expect(searchSizes.allSatisfy { $0.height == first.height })
        }
    }

    @Test func arrowNavigationRespectsReadingDirectionAndSystemShortcuts() {
        let control = OpalSegmentedControl(
            selection: .constant("grid"),
            options: DeviceWorkspaceToolbar.options(showLabels: false)
        )
        func next(_ value: String, _ key: KeyEquivalent, _ modifiers: EventModifiers = [], rtl: Bool = false) -> String? {
            control.navigationTarget(from: value, key: key, modifiers: modifiers, direction: rtl ? .rightToLeft : .leftToRight)
        }
        #expect(next("grid", .leftArrow) == "list")
        #expect(next("grid", .rightArrow, .numericPad) == "large")
        #expect(next("grid", .rightArrow, rtl: true) == "list")
        #expect(next("list", .leftArrow) == nil)
        #expect(next("large", .rightArrow) == nil)
        #expect(next("grid", .leftArrow, .command) == nil)
        #expect(next("grid", .rightArrow, [.option, .shift]) == nil)
    }
}
