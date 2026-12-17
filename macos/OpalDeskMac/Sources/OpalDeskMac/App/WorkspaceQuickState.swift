import Foundation
import Observation

struct WorkspaceQuickRequest: Encodable {
    enum Operation: String, Encodable {
        case snapshot, launch, focus
        case switchGroup = "switch_group"
        case restoreLayout = "restore_layout"
    }
    let action = "workspace_quick"
    let requestId = UUID().uuidString.lowercased()
    let op: Operation
    let scope: String?
    let id: String?
    var confirmed: Bool? { op == .restoreLayout ? true : nil }

    enum CodingKeys: CodingKey { case action, requestId, op, scope, id, confirmed }
    func encode(to encoder: Encoder) throws {
        var fields = encoder.container(keyedBy: CodingKeys.self)
        try fields.encode(action, forKey: .action)
        try fields.encode(requestId, forKey: .requestId)
        try fields.encode(op, forKey: .op)
        try fields.encodeIfPresent(scope, forKey: .scope)
        try fields.encodeIfPresent(id, forKey: .id)
        try fields.encodeIfPresent(confirmed, forKey: .confirmed)
    }
}

struct WorkspaceQuickSnapshot: Decodable {
    struct Row: Decodable, Identifiable {
        let id: String
        let label: String
        let detail: String?
        let active: Bool?
        private var rawDiagram: [[Double]]?
        private enum CodingKeys: String, CodingKey { case id, label, detail, active; case rawDiagram = "diagram" }

        init(from decoder: Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            id = try values.decode(String.self, forKey: .id)
            label = try values.decode(String.self, forKey: .label)
            detail = try values.decodeIfPresent(String.self, forKey: .detail)
            active = try values.decodeIfPresent(Bool.self, forKey: .active)
            rawDiagram = try? values.decode([[Double]].self, forKey: .rawDiagram)
        }

        var diagram: [[Double]] {
            Array((rawDiagram ?? []).prefix(10)).filter {
                $0.count == 4 && $0.allSatisfy { (0...1).contains($0) } && $0[2] > $0[0] && $0[3] > $0[1]
            }
        }
    }
    let scope: String
    let mode: String
    let slotLabel: String?
    let apps: [Row]
    let windows: [Row]
    let groups: [Row]
    let layouts: [Row]
}

private struct WorkspaceQuickEnvelope: Decodable {
    struct Reply: Decodable {
        let requestId: String
        let status: String
        let snapshot: WorkspaceQuickSnapshot?
    }

    let workspaceQuickVersion: Int?
    let workspaceQuick: Reply?
}

@MainActor
@Observable
final class WorkspaceQuickState {
    enum Surface { case floatingToolbar, castMenu }

    private(set) var available = false
    private(set) var surface: Surface?
    var isPanelOpen: Bool { surface != nil }
    private(set) var snapshot: WorkspaceQuickSnapshot?
    private(set) var waiting = false
    private(set) var status: String?
    private var pendingId: String?
    private var pendingOperation: WorkspaceQuickRequest.Operation?
    private var timeout: Task<Void, Never>?

    func receive(_ payload: Data, eligible: Bool) {
        guard eligible, let envelope = try? JSONDecoder().decode(WorkspaceQuickEnvelope.self, from: payload),
              envelope.workspaceQuickVersion == 1 else {
            reset()
            return
        }
        available = true
        guard let reply = envelope.workspaceQuick, reply.requestId == pendingId else { return }
        snapshot = reply.snapshot
        status = reply.status == "ok" && pendingOperation == .snapshot ? nil : reply.status
        clearPending()
    }

    func request(_ operation: WorkspaceQuickRequest.Operation, row: WorkspaceQuickSnapshot.Row? = nil,
                 send: (WorkspaceQuickRequest) -> Bool) {
        guard available, !waiting else { return }
        guard operation == .snapshot || (snapshot != nil && row != nil) else { return }
        let request = WorkspaceQuickRequest(op: operation, scope: operation == .snapshot ? nil : snapshot?.scope, id: row?.id)
        status = nil
        guard send(request) else { status = "failed"; return }
        pendingId = request.requestId
        pendingOperation = operation
        waiting = true
        timeout = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(15)) } catch { return }
            guard let self, self.pendingId == request.requestId else { return }
            self.snapshot = nil
            self.status = "timeout"
            self.clearPending()
        }
    }

    func present(from surface: Surface, send: (WorkspaceQuickRequest) -> Bool) {
        guard available, self.surface == nil else { return }
        self.surface = surface
        request(.snapshot, send: send)
    }

    func dismiss(from surface: Surface? = nil) {
        if let surface, surface != self.surface { return }
        self.surface = nil
        clearPending()
        snapshot = nil
        status = nil
    }

    func reset() {
        available = false
        dismiss()
    }

    private func clearPending() {
        timeout?.cancel()
        timeout = nil
        pendingId = nil
        pendingOperation = nil
        waiting = false
    }
}
