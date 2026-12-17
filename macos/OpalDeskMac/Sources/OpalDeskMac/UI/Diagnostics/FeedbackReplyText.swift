import Foundation
import OpalDeskCore
import SwiftUI

/// A literal reply, not Markdown: only the visible, validated web address can become a destination.
enum FeedbackReplyText {
    private static let candidate = #"(?<![A-Za-z0-9_./+@%:-])https?://(?:(?![,;]https?://|\]\()[^\s\p{Z}<>"“”‘’「」『』《》【】（），。！？；：、…])+"#

    static func attributed(_ text: String) -> AttributedString {
        var result = AttributedString(text)
        var remaining = text.startIndex..<text.endIndex
        while let range = text.range(of: candidate, options: [.regularExpression, .caseInsensitive], range: remaining) {
            remaining = range.upperBound..<text.endIndex
            let token = withoutProseSuffix(text[range])
            guard text[remaining].first != "…", // Don't turn a truncated address into a different link.
                  token.range(of: #"%(?![\da-fA-F]{2})"#, options: .regularExpression) == nil,
                  let url = HostFileInvitation.validatedWebLink(String(token)),
                  let span = Range(token.startIndex..<token.endIndex, in: result) else { continue }
            result[span].link = url
            result[span].underlineStyle = .single
        }
        return result
    }

    private static func withoutProseSuffix(_ raw: Substring) -> Substring {
        var token = raw
        while let last = token.last, ".,;!?'".contains(last) { token.removeLast() }
        while let last = token.last, last == ")" || last == "]" {
            let opening: Character = last == ")" ? "(" : "["
            guard token.filter({ $0 == opening }).count < token.filter({ $0 == last }).count else { break }
            token.removeLast()
        }
        return token
    }
}
