import Foundation
import SwiftUI
import Testing
@testable import OpalDeskMac

struct FeedbackReplyTextTests {
    private let release = "https://github.com/Su163/OpalDesk/releases/tag/beta-v1.0.43-r4"

    @Test func linksVisibleAddressesWithoutRewritingTheReply() {
        let other = "http://[::1]:8080/path(a)?x=1&y=2#ok"
        let reply = "开发者回复：✅ 请升级（\(release)）。另见 (\(other)),\(release)！"
        let result = FeedbackReplyText.attributed(reply)
        #expect(String(result.characters) == reply)
        #expect(result.runs.compactMap { $0.link?.absoluteString } == [release, other, release])
        #expect(result.runs.filter { $0.link != nil }.allSatisfy { $0.underlineStyle == .single })
    }

    @Test func unsafeAndTruncatedAddressesStayLiteral() {
        let reply = """
            javascript:alert(1) file:///tmp/test custom:https://example.com intent://send mailto:abc@example.com
            https://user:pass@example.com https://example.com:99999 http://bad\\file https://bad/%zz https://host/path…
            [\(release)](javascript:alert(1))
            """
        let result = FeedbackReplyText.attributed(reply)
        #expect(String(result.characters) == reply)
        #expect(result.runs.compactMap { $0.link?.absoluteString } == [release])
    }
}
