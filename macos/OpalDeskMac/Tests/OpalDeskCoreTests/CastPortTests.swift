import Foundation
import Testing
@testable import OpalDeskCore

struct CastPortTests {
    @Test func sharedDestinations() throws {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        let url = root.appendingPathComponent("shared/opalcast/test-vectors/cast-ports.tsv")
        let fixture = try String(contentsOf: url, encoding: .utf8)
        for row in fixture.split(separator: "\n") where !row.hasPrefix("#") {
            let fields = row.split(separator: "\t", omittingEmptySubsequences: false)
            try #require(fields.count == 2)
            let port = OpalCastProtocol.castPort(fields[0] == "absent" ? nil : String(fields[0]))
            #expect(port == UInt16(fields[1]))
        }
        let zero = OpalCastEndpoint(target: .hostPort(host: "localhost", port: 0), security: .wiredLocalhostPlaintext)
        #expect(zero.nwEndpoint == nil)
    }
}
