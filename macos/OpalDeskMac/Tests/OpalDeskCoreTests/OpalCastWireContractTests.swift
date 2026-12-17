import Foundation
import Testing
@testable import OpalDeskCore

struct OpalCastWireContractTests {
    @Test func sharedFrameBytesEncodeAndDecodeExactly() throws {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        let url = root.appendingPathComponent("shared/opalcast/test-vectors/frames.tsv")
        let fixture = try String(contentsOf: url, encoding: .utf8)
        let rows = fixture.split(separator: "\n").filter { !$0.hasPrefix("#") }
        #expect(!rows.isEmpty)
        for row in rows {
            let fields = row.split(separator: "\t").map(String.init)
            try #require(fields.count == 6)
            let code = try #require(UInt8(fields[1]))
            let type = try #require(OpalCastFrameType(rawValue: code))
            let flags = try #require(UInt8(fields[2]))
            let timestamp = try #require(Int64(fields[3]))
            let body = fields[4] == "-" ? "" : fields[4]
            let payload = try #require(Data(base64Encoded: body))
            let golden = try #require(Data(base64Encoded: fields[5]))
            let frame = OpalCastFrame(type: type, flags: flags, timestampUs: timestamp, payload: payload)
            let encoded = try frame.encode()
            #expect(encoded == golden)
            var decoder = OpalCastStreamDecoder()
            decoder.append(golden)
            let decoded = try decoder.decodeAvailableFrames()
            #expect(decoded == [frame])
            #expect(decoder.bufferedByteCount == 0)
        }
    }

    @Test func splitFrameAndInvalidLengths() throws {
        let bytes = try #require(Data(base64Encoded: "T1BEMSIBAAAAAAAAAAAAAAAA"))
        var decoder = OpalCastStreamDecoder()
        decoder.append(Data(bytes.dropLast()))
        #expect(try decoder.decodeAvailableFrames().isEmpty)
        decoder.append(Data(bytes.suffix(1)))
        #expect(try decoder.decodeAvailableFrames().count == 1)
        for offset in [0, 4, 6] {
            var invalid = bytes
            invalid[offset] = 0xff
            decoder.append(invalid)
            #expect(throws: OpalCastCodecError.self) { try decoder.decodeAvailableFrames() }
            #expect(decoder.bufferedByteCount == 0)
        }
    }
}
