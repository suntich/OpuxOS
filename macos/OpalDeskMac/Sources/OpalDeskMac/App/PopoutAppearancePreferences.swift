import AppKit
import OpalDeskCore

/// Discrete user-driven preference mutations emitted by `PopoutAppController` for persistence in `PopoutAppPreferencesStore`.
public enum PopoutAppPreferenceChange: Sendable, Equatable {
    case favorite(Bool)
    case preset(String?)
    case customWindowSize(widthPt: Double, heightPt: Double)
    case pinnedOnTop(Bool)
    case customDpi(Int?)
    case compatibilityResolution(Bool)
}

extension PopoutAspectPreset {
    var preferenceKey: String {
        switch self {
        case .phone: return "phone"
        case .foldable: return "fold"
        case .tablet: return "tablet"
        }
    }

    @MainActor
    func clampedWindowFrame(for window: NSWindow, padding: CGFloat) -> NSRect {
        // Presets specify streamed content, not the native title bar.
        var size = window.frameRect(forContentRect: NSRect(origin: .zero, size: windowSize)).size
        let current = window.frame
        let visible = (window.screen ?? NSScreen.main)?.visibleFrame.insetBy(dx: padding, dy: padding)
        if let visible {
            size.width = min(size.width, max(window.minSize.width, visible.width))
            size.height = min(size.height, max(window.minSize.height, visible.height))
        }
        var origin = CGPoint(x: current.midX - size.width * 0.5, y: current.maxY - size.height)
        if let visible {
            origin.x = max(visible.minX, min(origin.x, visible.maxX - size.width))
            origin.y = max(visible.minY, min(origin.y, visible.maxY - size.height))
        }
        return NSRect(origin: origin, size: size)
    }

    static func fromPreferenceKey(_ raw: String?) -> PopoutAspectPreset? {
        switch raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "phone": return .phone
        case "fold", "foldable": return .foldable
        case "tablet": return .tablet
        default: return nil
        }
    }
}
