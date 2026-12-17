import Foundation

extension OpalCastSession {
    public func connect(
        to endpoint: OpalCastEndpoint,
        onEvent: @escaping @Sendable (OpalCastSessionEvent) -> Void
    ) {
        connect(to: endpoint, acceptsDesktopEnd: false, onEvent: onEvent)
    }

    public static func isFinalDesktopState(_ payload: Data) -> Bool {
        struct DesktopEnd: Decodable {
            let displayMode: Int
            let sessionEndReason: String
        }
        guard let end = try? JSONDecoder().decode(DesktopEnd.self, from: payload) else { return false }
        return end.displayMode == Int(OpalCastDisplayMode.dex.rawValue) && end.sessionEndReason == "dex_user_exit"
    }
}
