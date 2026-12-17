import AppKit
import Observation

/// Shared `@MainActor @Observable` auto-hide hover timer controller used by both
/// `DisplayWindowView` and `PopoutAppWindowView` floating control bars.
@MainActor
@Observable
public final class HoverToolbarController {
    public var isRevealed: Bool = true
    public var isPinned: Bool = false
    public var isHovering: Bool = false
    public var isLockedOpen: Bool = false
    public private(set) var isMenuTracking: Bool = false
    private(set) var position: CastToolbarPosition
    private var isExplicitlyCollapsed = false
    private var isToolbarDragging = false
    @ObservationIgnored private let positionKey: String?
    @ObservationIgnored private let defaults: UserDefaults

    static let displayPositionKey = "cast.display.toolbarPlacement"
    static let appPositionKey = "cast.popout.toolbarPlacement"

    private let initialRevealSeconds: Double
    private let topHoverRevealSeconds: Double
    private let leaveHideDelaySeconds: Double
    private let clearZoneHideDelaySeconds: Double

    @ObservationIgnored
    private var autoHideTask: Task<Void, Never>?
    @ObservationIgnored
    nonisolated(unsafe) private var menuObservers: [NSObjectProtocol] = []

    public init(
        initialRevealSeconds: Double = 2.0,
        topHoverRevealSeconds: Double = 1.8,
        leaveHideDelaySeconds: Double = 0.4,
        clearZoneHideDelaySeconds: Double = 0.28,
        positionKey: String? = nil,
        defaults: UserDefaults = .standard
    ) {
        self.initialRevealSeconds = initialRevealSeconds
        self.topHoverRevealSeconds = topHoverRevealSeconds
        self.leaveHideDelaySeconds = leaveHideDelaySeconds
        self.clearZoneHideDelaySeconds = clearZoneHideDelaySeconds
        self.positionKey = positionKey
        self.defaults = defaults
        self.position = Self.storedPosition(key: positionKey, defaults: defaults)
    }

    deinit {
        for observer in menuObservers {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    private var isKeptOpen: Bool { isPinned || isLockedOpen || isMenuTracking || isToolbarDragging }
    private var followsTopHover: Bool { position == .initial && !isExplicitlyCollapsed }

    func place(at newPosition: CastToolbarPosition) {
        guard newPosition.isValid, newPosition != position else { return }
        position = newPosition
        guard let positionKey else { return }
        var stored: [String: Any] = ["x": Double(newPosition.x), "y": Double(newPosition.y)]
        stored["edge"] = newPosition.edge?.rawValue
        defaults.set(stored, forKey: positionKey)
    }

    private static func storedPosition(key: String?, defaults: UserDefaults) -> CastToolbarPosition {
        guard let key, let stored = defaults.dictionary(forKey: key),
              let x = stored["x"] as? Double, let y = stored["y"] as? Double
        else { return .initial }
        let position = CastToolbarPosition(x: x, y: y, edge: (stored["edge"] as? String).flatMap(CastDockEdge.init))
        return position.isValid ? position : .initial
    }

    func collapse() {
        autoHideTask?.cancel()
        isExplicitlyCollapsed = true
        isPinned = false
        isHovering = false
        isRevealed = false
    }

    func revealFromHandle() {
        isExplicitlyCollapsed = false
        revealTemporarily()
    }

    func setToolbarDragging(_ active: Bool) {
        guard active != isToolbarDragging else { return }
        isToolbarDragging = active
        syncRetentionState()
    }

    public func isVisible(forceVisible: Bool) -> Bool {
        isKeptOpen || isRevealed || isHovering || forceVisible
    }

    public func onAppear() {
        installMenuObserversIfNeeded()
        revealTemporarily(hideAfter: initialRevealSeconds)
    }

    public func onDisappear() {
        removeMenuObservers()
        autoHideTask?.cancel()
        autoHideTask = nil
        isMenuTracking = false
        isToolbarDragging = false
        isHovering = false
    }

    public func togglePinned() {
        isPinned.toggle()
        syncRetentionState()
    }

    public func setLockedOpen(_ locked: Bool) {
        isLockedOpen = locked
        syncRetentionState()
    }

    /// Keeps the floating bar open while a toolbar `Menu` (bitrate, aspect preset, DPI) is tracking,
    /// without revealing an already-collapsed bar when external macOS menu bar items open.
    public func handleMenuTrackingChanged(_ isTracking: Bool) {
        if isTracking {
            guard isKeptOpen || isRevealed || isHovering else { return }
            isMenuTracking = true
            autoHideTask?.cancel()
            isRevealed = true
        } else {
            guard isMenuTracking else { return }
            isMenuTracking = false
            syncRetentionState()
        }
    }

    public func revealTemporarily(hideAfter seconds: Double? = nil) {
        autoHideTask?.cancel()
        isRevealed = true
        if !isKeptOpen { scheduleHide(after: seconds ?? topHoverRevealSeconds) }
    }

    public func handleTopEdgeHover(_ nearTop: Bool) {
        guard followsTopHover else { return }
        if nearTop {
            revealTemporarily(hideAfter: topHoverRevealSeconds)
        } else if !isHovering && !isKeptOpen {
            scheduleHide(after: leaveHideDelaySeconds)
        }
    }

    public func handleToolbarHover(_ hovering: Bool) {
        isHovering = hovering
        if hovering {
            autoHideTask?.cancel()
        } else if !isKeptOpen {
            scheduleHide(after: leaveHideDelaySeconds)
        }
    }

    public func handleCursorClearedTopZone() {
        guard followsTopHover && !isKeptOpen && !isHovering && isRevealed else { return }
        scheduleHide(after: clearZoneHideDelaySeconds)
    }

    public func handleCanvasInteract() {
        guard !isKeptOpen && (isRevealed || isHovering) else { return }
        autoHideTask?.cancel()
        isHovering = false
        isRevealed = false
    }

    private func installMenuObserversIfNeeded() {
        guard menuObservers.isEmpty else { return }
        let center = NotificationCenter.default
        menuObservers = [
            center.addObserver(forName: NSMenu.didBeginTrackingNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in self?.handleMenuTrackingChanged(true) }
            },
            center.addObserver(forName: NSMenu.didEndTrackingNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor [weak self] in self?.handleMenuTrackingChanged(false) }
            },
        ]
    }

    private func removeMenuObservers() {
        for observer in menuObservers {
            NotificationCenter.default.removeObserver(observer)
        }
        menuObservers.removeAll()
    }

    private func syncRetentionState() {
        if isKeptOpen {
            autoHideTask?.cancel()
            isRevealed = true
        } else if !isHovering {
            scheduleHide(after: leaveHideDelaySeconds)
        }
    }

    private func scheduleHide(after seconds: Double) {
        autoHideTask?.cancel()
        autoHideTask = Task { [weak self] in
            guard await sleepCancellable(nanoseconds: UInt64(seconds * 1_000_000_000)), let self else { return }
            if !self.isKeptOpen && !self.isHovering {
                self.isRevealed = false
            }
        }
    }
}
