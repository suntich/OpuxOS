import OpalDeskCore
import SwiftUI

/// The native menu stays on top of video, uses standard keyboard and VoiceOver semantics,
/// and is retained by HoverToolbarController during AppKit menu tracking.
struct CastToolbarMoreMenu<Actions: View>: View {
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        Menu(content: actions) {
            Image(systemName: "ellipsis")
                .font(.system(size: 14, weight: .semibold))
                .frame(width: CastToolbarLayout.controlSize, height: CastToolbarLayout.controlSize)
                .contentShape(Rectangle())
        }
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .frame(width: CastToolbarLayout.controlSize, height: CastToolbarLayout.controlSize)
        .help(OpalL10n.text("cast.edge.toolbar_more"))
        .accessibilityLabel(OpalL10n.text("cast.edge.toolbar_more"))
        .accessibilityIdentifier("cast.toolbar.more")
    }
}
