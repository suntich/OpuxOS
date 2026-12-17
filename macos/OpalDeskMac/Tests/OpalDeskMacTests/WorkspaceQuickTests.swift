import Foundation
import Testing
@testable import OpalDeskMac

@MainActor
struct WorkspaceQuickTests {
    @Test func capabilityAndReplyAreScopedToActiveRequest() throws {
        let state = WorkspaceQuickState()
        var sent: WorkspaceQuickRequest?
        func capture(_ request: WorkspaceQuickRequest) -> Bool { sent = request; return true }

        state.receive(Data("{}".utf8), eligible: true)
        state.request(.snapshot, send: capture)
        #expect(sent == nil)
        state.receive(Data(#"{"workspaceQuickVersion":1}"#.utf8), eligible: true)
        state.request(.snapshot, send: capture)
        let requestId = try #require(sent?.requestId)
        state.receive(Data(#"{"workspaceQuickVersion":1,"workspaceQuick":{"requestId":"stale","status":"ok"}}"#.utf8), eligible: true)
        #expect(state.waiting)
        let reply = #"{"workspaceQuickVersion":1,"workspaceQuick":{"requestId":"\#(requestId)","status":"ok","snapshot":{"scope":"s1","mode":"stage","apps":[],"windows":[],"groups":[],"layouts":[{"id":"l1","label":"Work"}]}}}"#
        state.receive(Data(reply.utf8), eligible: true)
        #expect(!state.waiting)
        let row = try #require(state.snapshot?.layouts.first)
        state.request(.restoreLayout, row: row, send: capture)
        let bytes = try JSONEncoder().encode(try #require(sent))
        let json = try #require(try JSONSerialization.jsonObject(with: bytes) as? [String: Any])
        #expect(json["confirmed"] as? Bool == true)
        #expect(json["scope"] as? String == "s1")
        state.receive(Data(reply.utf8), eligible: false)
        #expect(!state.available)
        #expect(!state.waiting)
        #expect(state.snapshot == nil)
    }
}
