package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.diagnostics.FeedbackReplyLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackReplyLinkTest {
    private val release = "https://github.com/Su163/OpalDesk/releases/tag/beta-v1.0.43-r4"
    private val apk = "https://github.com/Su163/OpalDesk/releases/download/beta-v1.0.43-r4/v1.0.43-r4-OpalDesk.apk"

    @Test fun keepsOriginalOffsetsForMultipleLinksInAChineseReply() {
        val reply = "✅ 请下载（$apk），详情见：$release。"
        val links = FeedbackReplyLink.find(reply)
        assertEquals(listOf(apk, release), links.map { it.url })
        assertEquals(listOf(apk, release), links.map { reply.substring(it.start, it.end) })
    }

    @Test fun keepsQueryFragmentIpv6AndBalancedParentheses() {
        val first = "http://[::1]:8080/path(a)?x=1&y=2#ok"
        val second = "HTTPS://example.com/a_(b)"
        val reply = "($first),$second;https://example.com/指南。"
        val links = FeedbackReplyLink.find(reply)
        assertEquals(listOf(first, second, "https://example.com/指南"), links.map { reply.substring(it.start, it.end) })
        assertEquals("https://example.com/%E6%8C%87%E5%8D%97", links.last().url)
    }

    @Test fun neverTurnsOtherSchemesCredentialsOrMalformedAuthoritiesIntoLinks() {
        val invalid = listOf(
            "javascript:alert(1)", "file:///tmp/demo", "intent://mail", "custom:https://example.com",
            "mailto:example@test.com", "https:///example.com", "http://user:pass@example.com",
            "https://example.com:99999/a", "https://example.com:/a", "http://bad\\path",
            "https://example.com/file%xx", "https://example.com/a\u202Eevil", "https://example.com/path…",
        )
        for (text in invalid) assertTrue(text, FeedbackReplyLink.find(text).isEmpty())
    }

    @Test fun ignoresPlainTextAndDoesNotDeduplicateRepeatedUrls() {
        assertTrue(FeedbackReplyLink.find("谢谢，建议升级到最新版本。").isEmpty())
        assertEquals(release, FeedbackReplyLink.find("[$release](javascript:alert(1))").single().url)
        assertEquals(listOf(release, release), FeedbackReplyLink.find("$release、$release").map { it.url })
    }
}
