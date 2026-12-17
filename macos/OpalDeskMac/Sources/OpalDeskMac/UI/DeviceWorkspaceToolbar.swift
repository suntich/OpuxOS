import OpalDeskCore
import SwiftUI

/// Keep a single, stable search field while the layout picker adapts to its remaining width.
struct DeviceWorkspaceToolbar: View {
    @Binding var query: String
    @Binding var selection: String

    private let minimumSearchWidth: CGFloat = 154

    var body: some View {
        HStack(spacing: OpalSpacing.md) {
            OpalSearchField(placeholder: OpalL10n.text("workspace.device_search"), text: $query)
                .frame(minWidth: minimumSearchWidth, maxWidth: .infinity)
            ViewThatFits(in: .horizontal) {
                picker(showLabels: true)
                picker(showLabels: false)
            }
            .layoutPriority(1)
            .accessibilityElement(children: .contain)
            .accessibilityLabel(OpalL10n.text("workspace.layout"))
        }
    }

    private func picker(showLabels: Bool) -> some View {
        OpalSegmentedControl(
            selection: $selection,
            options: Self.options(showLabels: showLabels),
            compact: true,
            equalWidths: true
        )
    }

    static func options(showLabels: Bool, language: AppLanguage? = nil) -> [OpalSegmentOption<String>] {
        [
            ("list", "workspace.list", "list.bullet"),
            ("grid", "workspace.grid", "square.grid.2x2"),
            ("large", "workspace.large", "rectangle.grid.1x2"),
        ].map { value, key, icon in
            let title = OpalL10n.text(key, language: language)
            return OpalSegmentOption(
                value: value,
                label: showLabels ? title : "",
                icon: icon,
                accessibilityLabel: title
            )
        }
    }
}
