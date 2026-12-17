import Foundation

/// Keep the last committed canvas during a native drag. Mac draws the received
/// picture at its new size locally; Android sees only a settled final geometry.
@MainActor
final class PopoutCanvasResize {
    struct Sample: Equatable {
        let viewSize: CGSize
        let backingScale: CGFloat
    }

    private static let minimumCanvasDimension: CGFloat = 200
    private static let layoutSettleNs: UInt64 = 260_000_000
    private static let liveResizeEndSettleNs: UInt64 = 50_000_000
    private(set) var committed: Sample
    private var pending: Sample?
    private var settle: Task<Void, Never>?
    private var isLiveResizing = false

    init(initialSize: CGSize) {
        committed = Sample(viewSize: initialSize, backingScale: 2)
    }

    func liveResize(_ event: CanvasLiveResize, onSettled: @escaping (Sample) -> Void) {
        switch event {
        case .began:
            cancelPending()
            isLiveResizing = true
        case let .ended(viewSize, backingScale):
            isLiveResizing = false
            schedule(viewSize, backingScale: backingScale, delayNs: Self.liveResizeEndSettleNs, onSettled: onSettled)
        }
    }

    func update(_ viewSize: CGSize, backingScale: CGFloat, onSettled: @escaping (Sample) -> Void) {
        guard !isLiveResizing else { return }
        schedule(viewSize, backingScale: backingScale, delayNs: Self.layoutSettleNs, onSettled: onSettled)
    }

    func cancelPending() {
        settle?.cancel()
        settle = nil
        pending = nil
    }

    private func schedule(_ size: CGSize, backingScale: CGFloat, delayNs: UInt64, onSettled: @escaping (Sample) -> Void) {
        guard size.width.isFinite, size.height.isFinite, backingScale.isFinite, backingScale > 0,
              size.width >= Self.minimumCanvasDimension, size.height >= Self.minimumCanvasDimension else { return }
        let sample = Sample(viewSize: size, backingScale: backingScale)
        guard sample != pending else { return }
        cancelPending()
        guard sample != committed else { return }
        pending = sample
        settle = Task { [weak self] in
            guard await sleepCancellable(nanoseconds: delayNs), let self else { return }
            self.pending = nil
            self.settle = nil
            self.committed = sample
            onSettled(sample)
        }
    }
}
