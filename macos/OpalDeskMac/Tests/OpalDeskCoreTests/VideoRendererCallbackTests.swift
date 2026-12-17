import Foundation
import Testing
import OpalDeskCore

@MainActor
private final class MetricsProbe {
    var widths: [Int] = []
}

@Suite("Video renderer callback isolation")
struct VideoRendererCallbackTests {
    private static func config(width: UInt16) -> VideoConfigPayload {
        VideoConfigPayload(codec: .h264, width: width, height: 240, dpi: 160,
                           rotation: 0, fpsX100: 6000, displayMode: .dex, csd: Data())
    }

    @Test("Metrics are delivered on MainActor and can reconfigure the renderer")
    @MainActor
    func metricsReconfigure() async throws {
        let renderer = VideoDisplayRenderer()
        let probe = MetricsProbe()
        renderer.setCallbacks(onRequestIDR: nil, onMetricsUpdate: { [weak renderer] metrics in
            MainActor.preconditionIsolated()
            probe.widths.append(metrics.width)
            if metrics.width == 320 {
                renderer?.configure(Self.config(width: 640))
            }
        })
        renderer.configure(Self.config(width: 320))
        #expect(probe.widths.isEmpty)
        for _ in 0..<200 where probe.widths.count < 2 {
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(probe.widths == [320, 640])
    }

    @Test("Reset invalidates metrics queued by the previous stream generation")
    @MainActor
    func staleMetrics() async throws {
        let renderer = VideoDisplayRenderer()
        let probe = MetricsProbe()
        renderer.setCallbacks(onRequestIDR: nil, onMetricsUpdate: { metrics in
            MainActor.preconditionIsolated()
            probe.widths.append(metrics.width)
        })
        renderer.configure(Self.config(width: 320))
        renderer.reset()
        renderer.configure(Self.config(width: 640))
        for _ in 0..<200 where probe.widths.isEmpty {
            try await Task.sleep(for: .milliseconds(10))
        }
        #expect(probe.widths == [640])
    }
}
