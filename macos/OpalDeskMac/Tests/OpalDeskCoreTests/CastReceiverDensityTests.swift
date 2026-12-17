import CoreGraphics
import Foundation
import Testing
@testable import OpalDeskCore

struct CastReceiverDensityTests {
    @Test func sharedViewportDensityVectors() throws {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { root.deleteLastPathComponent() }
        let path = root.appendingPathComponent("shared/opalcast/test-vectors/receiver-density.tsv")
        let rows = try String(contentsOf: path, encoding: .utf8).split(whereSeparator: \.isNewline)
        for row in rows where !row.hasPrefix("#") {
            let fields = row.split(whereSeparator: \.isWhitespace).map(String.init)
            try #require(fields.count == 6)
            let width = try #require(Int(fields[1]))
            let height = try #require(Int(fields[2]))
            let size = CGSize(width: try #require(Double(fields[3])), height: try #require(Double(fields[4])))
            let expected = try #require(Int(fields[5]))
            #expect(CoordinateMapper.castReceiverDPI(width: width, height: height, canvasSize: size) == expected,
                    Comment(rawValue: fields[0]))
        }
    }

    @Test func receiverDPIKeepsAspectFittedInputCoordinates() throws {
        let canvas = CGSize(width: 1000, height: 800)
        let width = 1920
        let height = 1080
        let visible = CoordinateMapper.aspectFitRect(videoWidth: width, videoHeight: height, in: canvas)
        let dpi = CoordinateMapper.castReceiverDPI(width: width, height: height, canvasSize: canvas)
        #expect(abs(Double(width) * 160 / Double(dpi) - visible.width) < 1)
        #expect(abs(Double(height) * 160 / Double(dpi) - visible.height) < 1)
        let center = try #require(CoordinateMapper.mapViewPointToDisplay(
            viewPoint: CGPoint(x: visible.midX, y: visible.midY), viewSize: canvas, videoWidth: width, videoHeight: height
        ))
        #expect(center == CGPoint(x: 959.5, y: 539.5))
    }
}
