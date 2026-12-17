import AppKit
import OpalDeskCore
import SwiftUI

/// Both the Devices tab and the floating window use the same view and routes.
struct DeviceDashboardView: View {
    let model: AppModel
    var fixedFingerprint: String? = nil
    @Environment(\.openWindow) private var openWindow
    @State private var selectedID: String?
    @State private var failedAction = false

    var body: some View {
        let rows = model.devicePresence.rows.filter { fixedFingerprint == nil || $0.id == fixedFingerprint }
        let preferredID = model.popoutManager.activeKeyController?.authenticatedFingerprint
            ?? model.activeConnection.map { FingerprintUtil.normalize($0.fingerprint) }
        let selected = DeviceDashboardData.selectedRow(from: rows, explicitID: selectedID, preferredID: preferredID)
        DeviceDashboardPage(
            rows: rows, data: selected.map { model.dashboardData(for: $0) },
            unavailableSelection: selectedID != nil && selected == nil,
            onSelect: { selectedID = $0 },
            onAction: { action in if let selected { handle(action, for: selected.id) } }
        )
        .alert(OpalL10n.text("hub.dashboard.command_failed"), isPresented: $failedAction) {
            Button(OpalL10n.text("common.ok"), role: .cancel) {}
        } message: {
            Text(OpalL10n.text("hub.dashboard.command_failed_hint"))
        }
    }

    private func handle(_ action: DeviceDashboardAction, for id: String) {
        switch action {
        case .projection: model.bringDashboardProjectionForward(for: id)
        case .apps: model.openDashboardApps(for: id)
        case .files, .notifications, .clipboard:
            guard let lease = model.deviceConnections.existing(id)?.captureDashboard(id),
                  action != .notifications || model.preferences.notificationsSyncEnabled,
                  action != .clipboard || (model.preferences.clipboardSyncEnabled && lease.clipboardAvailable) else {
                failedAction = true; return
            }
            let tool: DeviceDashboardToolRoute.Tool = action == .files ? .files :
                action == .notifications ? .notifications : .clipboard
            openWindow(id: WindowID.deviceDashboardTool, value: DeviceDashboardToolRoute(fingerprint: id, tool: tool))
            NSApp.activate(ignoringOtherApps: true)
        case .refresh:
            guard let manager = model.deviceConnections.existing(id), let lease = manager.captureDashboard(id),
                  manager.sendScopedNotification(.init(op: .deviceStatus), fingerprint: id, generation: lease.generation) else {
                failedAction = true; return
            }
        case .dial(let number, let generation):
            guard let manager = model.deviceConnections.existing(id),
                  manager.dialFromDashboard(number, fingerprint: id, generation: generation) else {
                failedAction = true; return
            }
        }
    }
}

/// Presentation shared by the receiver workspace, menu window and native layout verification.
struct DeviceDashboardPage: View {
    let rows: [DevicePresence.Row]
    let data: DeviceDashboardData?
    let unavailableSelection: Bool
    let onSelect: (String) -> Void
    let onAction: (DeviceDashboardAction) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: OpalSpacing.md) {
            dashboardHeader(rows: rows, selected: data?.row)
            if let data {
                DeviceDashboardContent(data: data, onAction: onAction)
                    .id(data.row.id)
            } else {
                OpalEmptyStateRow(
                    icon: "macbook.and.iphone",
                    title: OpalL10n.text(unavailableSelection ? "hub.dashboard.selected_unavailable" : "hub.dashboard.empty"),
                    subtitle: OpalL10n.text(unavailableSelection ? "hub.dashboard.selected_unavailable_hint" : "hub.dashboard.empty_hint")
                )
                .opalGlassSurface(.panel)
            }
        }
    }

    private func dashboardHeader(rows: [DevicePresence.Row], selected: DevicePresence.Row?) -> some View {
        VStack(alignment: .leading, spacing: OpalSpacing.xs) {
            HStack {
                Label(OpalL10n.text("hub.dashboard.title"), systemImage: "rectangle.connected.to.line.below")
                    .font(.title3.weight(.semibold))
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: OpalSpacing.sm)
                if rows.count > 1 || (selected == nil && !rows.isEmpty) {
                    Menu {
                        ForEach(rows) { row in
                            Button {
                                onSelect(row.id)
                            } label: {
                                Label(pickerTitle(row, rows: rows), systemImage: row.id == selected?.id ? "checkmark" : "iphone")
                            }
                        }
                    } label: {
                        Text(OpalL10n.text("hub.dashboard.switch"))
                    }
                    .menuStyle(.borderlessButton)
                    .fixedSize()
                    .accessibilityLabel(OpalL10n.text("hub.dashboard.switch"))
                }
            }
            Text(OpalL10n.text("hub.dashboard.subtitle"))
                .font(.callout)
                .foregroundStyle(OpalFluidPalette.secondaryText)
        }
    }

    private func pickerTitle(_ row: DevicePresence.Row, rows: [DevicePresence.Row]) -> String {
        let name = row.name.isEmpty ? OpalL10n.text("common.android_device") : row.name
        let duplicate = rows.filter { $0.name == row.name }.count > 1
        let disambiguated = duplicate ? "\(name) · \(row.id.suffix(8))" : name
        return "\(disambiguated) · \(row.label())"
    }
}

enum DeviceDashboardAction: Equatable {
    case projection, apps, files, notifications, clipboard, refresh
    case dial(number: String, generation: UInt64)
}

struct DeviceDashboardContent: View {
    let data: DeviceDashboardData
    let onAction: (DeviceDashboardAction) -> Void

    var body: some View {
        VStack(spacing: OpalSpacing.md) {
            DeviceDashboardHero(data: data, onRefresh: { onAction(.refresh) })
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top, spacing: OpalSpacing.md) {
                    controls.frame(minWidth: 384)
                    notifications.frame(minWidth: 274, idealWidth: 298, maxWidth: 370)
                }
                VStack(spacing: OpalSpacing.md) {
                    controls
                    notifications
                }
            }
        }
    }

    private var controls: some View {
        DeviceDashboardControls(data: data, onAction: onAction)
    }

    private var notifications: some View {
        DeviceDashboardNotifications(state: data.notifications) { onAction(.notifications) }
    }
}
