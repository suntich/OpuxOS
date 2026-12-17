import OpalDeskCore
import SwiftUI

struct DeviceDashboardControls: View {
    let data: DeviceDashboardData
    let onAction: (DeviceDashboardAction) -> Void
    @State private var dialTicket: DialTicket?

    private struct DialTicket: Identifiable { let id: UInt64 }

    var body: some View {
        VStack(alignment: .leading, spacing: OpalSpacing.md) {
            DeviceDashboardSectionTitle(icon: "square.grid.2x2", title: OpalL10n.text("hub.dashboard.quick_actions"))
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 136), spacing: OpalSpacing.sm)], spacing: OpalSpacing.sm) {
                tile(
                    data.projection?.isRunning == true ? "hub.dashboard.cast_return" : "hub.dashboard.cast_start",
                    hint: data.projection?.isRunning == true ? "hub.dashboard.cast_return_hint" :
                        data.projection != nil ? "hub.dashboard.cast_start_hint" : "hub.dashboard.cast_unavailable",
                    icon: "display", tint: OpalFluidPalette.brandBlue, available: data.projection != nil
                ) { onAction(.projection) }

                tile("hub.dashboard.files",
                     hint: data.hasCompanion ? "hub.dashboard.files_hint" : "hub.dashboard.requires_companion",
                     icon: "folder.fill", tint: OpalFluidPalette.brandCyan, available: data.hasCompanion
                ) { onAction(.files) }

                tile("hub.dashboard.apps",
                     hint: data.canOpenApps ? "hub.dashboard.apps_hint" : "hub.dashboard.apps_unavailable",
                     icon: "macwindow.on.rectangle", tint: OpalFluidPalette.brandIndigo, available: data.canOpenApps
                ) { onAction(.apps) }

                tile("hub.dashboard.notifications",
                     hint: notificationHint, icon: "bell.badge", tint: OpalFluidPalette.brandViolet,
                     available: notificationsAvailable
                ) { onAction(.notifications) }

                tile("hub.dashboard.clipboard", hint: clipboardHint, icon: "clipboard",
                     tint: OpalFluidPalette.brandAmber, available: data.canClipboard
                ) { onAction(.clipboard) }

                tile("hub.dashboard.phone",
                     hint: data.canDial == true ? "hub.dashboard.phone_hint" :
                        data.hasCompanion ? "hub.dashboard.phone_unavailable" : "hub.dashboard.requires_companion",
                     icon: "phone", tint: OpalFluidPalette.brandEmerald, available: data.canDial == true
                ) {
                    if let generation = data.dialGeneration { dialTicket = DialTicket(id: generation) }
                }
                .popover(item: $dialTicket, arrowEdge: .bottom) { ticket in
                    OpalQuickDialPopoverView(deviceName: data.row.name) { number in
                        dialTicket = nil
                        onAction(.dial(number: number, generation: ticket.id))
                    }
                }
            }
        }
        .padding(OpalSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .opalGlassSurface(.panel, cornerRadius: OpalRadius.panel)
    }

    private var clipboardHint: String {
        if !data.clipboardPreference { return "hub.dashboard.disabled_in_settings" }
        return data.canClipboard ? "hub.dashboard.clipboard_hint" : "hub.dashboard.requires_companion"
    }

    private var notificationsAvailable: Bool {
        switch data.notifications {
        case .disabled, .requiresConnection: false
        case .waiting, .synchronized: true
        }
    }

    private var notificationHint: String {
        switch data.notifications {
        case .disabled: "hub.dashboard.disabled_in_settings"
        case .requiresConnection: "hub.dashboard.requires_companion"
        case .waiting: "hub.dashboard.notifications_waiting"
        case .synchronized: "hub.dashboard.notifications_hint"
        }
    }

    private func tile(_ title: String, hint: String, icon: String, tint: Color, available: Bool,
                      action: @escaping () -> Void) -> some View {
        let label = OpalL10n.text(title)
        let description = OpalL10n.text(hint)
        let accent = available ? tint : OpalFluidPalette.tertiaryText
        return Button(action: action) {
            VStack(alignment: .leading, spacing: OpalSpacing.xs) {
                HStack {
                    OpalIconBadge(systemName: icon, tint: accent, size: 30, iconSize: 14, cornerRadius: 9)
                    Spacer(minLength: 0)
                    if available {
                        Image(systemName: "arrow.up.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(OpalFluidPalette.tertiaryText)
                    }
                }
                Text(label).font(.subheadline.weight(.semibold)).lineLimit(2)
                Text(description)
                    .font(.caption)
                    .foregroundStyle(OpalFluidPalette.secondaryText)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(10)
            .frame(maxWidth: .infinity, minHeight: 90, alignment: .topLeading)
            .opalGlassSurface(.inset, cornerRadius: OpalRadius.control, tint: available ? tint : nil)
            .opalInteractiveHover(cornerRadius: OpalRadius.control, tint: available ? tint : nil, lift: false)
            .contentShape(RoundedRectangle(cornerRadius: OpalRadius.control, style: .continuous))
        }
        .buttonStyle(.plain)
        .disabled(!available)
        .accessibilityLabel(label)
        .accessibilityHint(description)
        .help(description)
    }
}

struct DeviceDashboardNotifications: View {
    let state: DeviceDashboardData.NotificationState
    let onOpen: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: OpalSpacing.md) {
            HStack {
                DeviceDashboardSectionTitle(icon: "bell", title: OpalL10n.text("hub.dashboard.notifications"))
                Spacer(minLength: OpalSpacing.xs)
                if case let .synchronized(count, _) = state, count > 0 {
                    StatusBadgeView(text: "\(count)", color: OpalFluidPalette.brandViolet)
                        .accessibilityLabel(OpalL10n.format("hub.dashboard.notifications_count", count))
                }
            }
            stateContent
            if isAvailable {
                Button(action: onOpen) {
                    Label(OpalL10n.text("hub.dashboard.notifications_open"), systemImage: "arrow.up.right")
                }
                .buttonStyle(OpalLiquidButtonStyle(variant: .secondary, size: .small, isPill: true))
            }
        }
        .padding(OpalSpacing.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .opalGlassSurface(.panel, cornerRadius: OpalRadius.panel)
    }

    @ViewBuilder
    private var stateContent: some View {
        switch state {
        case .disabled:
            stateMessage("hub.dashboard.notifications_disabled", icon: "bell.slash")
        case .requiresConnection:
            stateMessage("hub.dashboard.notifications_requires_companion", icon: "link")
        case .waiting:
            stateMessage("hub.dashboard.notifications_no_payload", icon: "bell")
        case let .synchronized(count, previews):
            if previews.isEmpty {
                stateMessage(count > 0 ? "hub.dashboard.notifications_private" : "hub.dashboard.notifications_empty", icon: "bell")
            } else {
                ForEach(previews) { item in notificationPreview(item) }
            }
        }
    }

    private var isAvailable: Bool {
        switch state {
        case .disabled, .requiresConnection: false
        case .waiting, .synchronized: true
        }
    }

    private func stateMessage(_ key: String, icon: String) -> some View {
        Label(OpalL10n.text(key), systemImage: icon)
            .font(.callout)
            .foregroundStyle(OpalFluidPalette.secondaryText)
            .fixedSize(horizontal: false, vertical: true)
            .padding(OpalSpacing.md)
            .frame(maxWidth: .infinity, minHeight: 63, alignment: .leading)
            .opalGlassSurface(.inset, cornerRadius: OpalRadius.control)
    }

    private func notificationPreview(_ item: RemoteNotificationItem) -> some View {
        HStack(alignment: .top, spacing: OpalSpacing.sm) {
            OpalIconBadge(systemName: "app.fill", tint: OpalPalette.monogramColor(for: item.pkg),
                          size: 29, iconSize: 12, cornerRadius: 8)
            VStack(alignment: .leading, spacing: 3) {
                if !item.displayAppLabel.isEmpty {
                    Text(item.displayAppLabel).font(.caption.weight(.semibold))
                        .foregroundStyle(OpalFluidPalette.secondaryText).lineLimit(1)
                }
                if !item.title.isEmpty {
                    Text(item.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                }
                if !item.text.isEmpty {
                    Text(item.text).font(.caption)
                        .foregroundStyle(OpalFluidPalette.secondaryText).lineLimit(2)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(10)
        .opalGlassSurface(.inset, cornerRadius: OpalRadius.control)
        .accessibilityElement(children: .combine)
    }
}

private struct DeviceDashboardSectionTitle: View {
    let icon: String
    let title: String

    var body: some View {
        Label {
            Text(title).font(.headline)
        } icon: {
            Image(systemName: icon).font(.subheadline.weight(.semibold))
                .foregroundStyle(OpalFluidPalette.brandBlue)
        }
        .accessibilityAddTraits(.isHeader)
    }
}
