import OpalDeskCore
import SwiftUI

struct WorkspaceQuickButton: View {
    let state: WorkspaceQuickState
    let target: String
    let send: (WorkspaceQuickRequest) -> Bool
    private var shown: Binding<Bool> {
        Binding(
            get: { state.surface == .floatingToolbar },
            set: { if !$0 { state.dismiss(from: .floatingToolbar) } }
        )
    }

    var body: some View {
        let isOpen = shown.wrappedValue
        OpalGlassIconButton(systemName: "square.grid.2x2", tint: isOpen ? OpalFluidPalette.brandCyan : .white,
                            isActive: isOpen, helpText: OpalL10n.text("quick.title")) {
            state.present(from: .floatingToolbar, send: send)
        }
        .accessibilityIdentifier("cast.display.toolbar.workspace")
        .popover(isPresented: shown, arrowEdge: .top) {
            WorkspaceQuickPanel(state: state, target: target, send: send)
        }
        .onDisappear { state.dismiss(from: .floatingToolbar) }
    }
}

struct WorkspaceQuickPanel: View {
    let state: WorkspaceQuickState
    let target: String
    let send: (WorkspaceQuickRequest) -> Bool
    var onClose: (() -> Void)? = nil

    @State private var search = ""
    @State private var layout: WorkspaceQuickSnapshot.Row?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    Text(OpalL10n.text("quick.title")).font(.headline)
                    Text(subtitle).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if state.waiting { ProgressView().controlSize(.small) }
                Button { state.request(.snapshot, send: send) } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .help(OpalL10n.text("quick.refresh"))
                .disabled(state.waiting)
                if let onClose {
                    Button(action: onClose) { Image(systemName: "xmark") }
                        .help(OpalL10n.text("common.close"))
                        .accessibilityLabel(OpalL10n.text("common.close"))
                        .keyboardShortcut(.cancelAction)
                }
            }
            Divider()
            if let status = state.status {
                Text(OpalL10n.text("quick.status." + status)).font(.caption).foregroundStyle(.secondary)
            }
            if let snapshot = state.snapshot {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        section("quick.windows", icon: "macwindow", rows: snapshot.windows, operation: .focus)
                        if snapshot.mode == "stage" {
                            section("quick.groups", icon: "rectangle.stack", rows: snapshot.groups, operation: .switchGroup)
                        }
                        section("quick.layouts", icon: "rectangle.split.2x1", rows: snapshot.layouts, operation: .restoreLayout)
                        appSearch(snapshot.apps)
                        if snapshot.windows.isEmpty && snapshot.apps.isEmpty && snapshot.groups.isEmpty && snapshot.layouts.isEmpty {
                            Text(OpalL10n.text("quick.empty")).foregroundStyle(.secondary)
                        }
                    }
                }
                .frame(maxHeight: 320)
                .disabled(state.waiting)
            }
        }
        .padding(16)
        .frame(width: 320)
        .alert(OpalL10n.text("quick.restore"), isPresented: Binding(get: { layout != nil }, set: { if !$0 { layout = nil } }), presenting: layout) { row in
            Button(OpalL10n.text("quick.restore")) { state.request(.restoreLayout, row: row, send: send) }
            Button(role: .cancel) { layout = nil } label: { Text(OpalL10n.text("quick.cancel")) }
        } message: { row in Text(OpalL10n.format("quick.restore_message", row.label)) }
    }

    @ViewBuilder
    private func appSearch(_ rows: [WorkspaceQuickSnapshot.Row]) -> some View {
        if !rows.isEmpty {
            if rows.count > 6 { TextField(OpalL10n.text("quick.search"), text: $search) }
            let query = search.trimmingCharacters(in: .whitespacesAndNewlines)
            let visible = query.isEmpty ? Array(rows.prefix(6)) : Array(rows.filter {
                $0.label.localizedCaseInsensitiveContains(query) ||
                    ($0.detail?.localizedCaseInsensitiveContains(query) ?? false)
            }.prefix(12))
            if visible.isEmpty {
                Text(OpalL10n.text("quick.no_results")).font(.caption).foregroundStyle(.secondary)
            } else {
                section("quick.apps", icon: "square.grid.2x2", rows: visible, operation: .launch)
            }
        }
    }

    private var subtitle: String {
        guard let snapshot = state.snapshot else { return target }
        let mode = OpalL10n.text("quick.mode." + snapshot.mode)
        return [target, mode, snapshot.slotLabel ?? ""].filter { !$0.isEmpty }.joined(separator: " · ")
    }

    @ViewBuilder
    private func section(_ heading: String, icon: String, rows: [WorkspaceQuickSnapshot.Row],
                         operation: WorkspaceQuickRequest.Operation) -> some View {
        if !rows.isEmpty {
            Text(OpalL10n.text(heading)).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            ForEach(rows) { row in
                Button {
                    if operation == .restoreLayout { layout = row }
                    else { state.request(operation, row: row, send: send) }
                } label: {
                    HStack {
                        if row.diagram.isEmpty { Image(systemName: icon).foregroundStyle(.tint) }
                        else {
                            Canvas { context, size in
                                for box in row.diagram {
                                    let rect = CGRect(x: box[0] * size.width, y: box[1] * size.height,
                                        width: (box[2] - box[0]) * size.width, height: (box[3] - box[1]) * size.height)
                                    context.stroke(Path(rect), with: .color(.accentColor), lineWidth: 1)
                                }
                            }
                            .frame(width: 32, height: 24)
                            .accessibilityHidden(true)
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row.label)
                            if let detail = row.detail, !detail.isEmpty {
                                Text(detail).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                        Spacer()
                        if row.active == true { Image(systemName: "checkmark.circle.fill").foregroundStyle(.tint) }
                    }
                    .frame(minHeight: 28)
                    .padding(.horizontal, 6)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
    }
}
