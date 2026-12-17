package io.github.lengsukq.opaldesk.diagnostics

import java.net.URI
import java.net.URISyntaxException

/** Offsets refer to the original reply; storage, copy and read receipts always use the plain text. */
internal class FeedbackReplyLink private constructor(val start: Int, val end: Int, val url: String) {
    companion object {
        private const val MAX_PORT = 65535
        private val candidate = Regex(
            """(?<![A-Za-z0-9_./+@%:-])https?://(?:(?![,;]https?://|\]\()[^\s\p{Z}<>"“”‘’「」『』《》【】（），。！？；：、…])+""",
            RegexOption.IGNORE_CASE,
        )

        fun find(text: String): List<FeedbackReplyLink> = candidate.findAll(text).mapNotNull { match ->
            val raw = withoutProseSuffix(match.value)
            if (text.getOrNull(match.range.last + 1) == '…') return@mapNotNull null // Worker truncation.
            val uri = try {
                URI(raw)
            } catch (_: URISyntaxException) {
                return@mapNotNull null
            }
            if (uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.port > MAX_PORT ||
                uri.rawAuthority.endsWith(':') || raw.any { it.category == CharCategory.FORMAT }
            ) return@mapNotNull null
            val start = match.range.first
            FeedbackReplyLink(start, start + raw.length, uri.toASCIIString())
        }.toList()

        private fun withoutProseSuffix(raw: String): String {
            var end = raw.trimEnd('.', ',', ';', '!', '?', '\'').length
            // Keep balanced parentheses in paths and brackets around IPv6 hosts.
            while (end > 0) {
                val closing = raw[end - 1]
                val opening = when (closing) {
                    ')' -> '('
                    ']' -> '['
                    else -> break
                }
                val token = raw.take(end)
                if (token.count { it == opening } >= token.count { it == closing }) break
                end--
            }
            return raw.take(end)
        }
    }
}
