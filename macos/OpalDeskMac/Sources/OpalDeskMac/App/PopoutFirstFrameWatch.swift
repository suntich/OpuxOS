import Foundation

/// The timeout is measured from authentication, not added after the retries.
@MainActor
enum PopoutFirstFrameWatch {
    static let probeOffsets: [Duration] = [.milliseconds(650), .milliseconds(1_800)]
    static let timeoutOffset: Duration = .milliseconds(6_500)

    static func start(
        pending: @escaping () -> Bool,
        requestKeyframe: @escaping () -> Void,
        timeout: @escaping () -> Void
    ) -> Task<Void, Never> {
        let clock = ContinuousClock()
        let started = clock.now
        return Task {
            do {
                for offset in probeOffsets {
                    try await clock.sleep(until: started.advanced(by: offset), tolerance: .milliseconds(20))
                    guard !Task.isCancelled, pending() else { return }
                    requestKeyframe()
                }
                try await clock.sleep(until: started.advanced(by: timeoutOffset), tolerance: .milliseconds(20))
                guard !Task.isCancelled, pending() else { return }
                timeout()
            } catch is CancellationError {
                return
            } catch {
                return
            }
        }
    }
}
