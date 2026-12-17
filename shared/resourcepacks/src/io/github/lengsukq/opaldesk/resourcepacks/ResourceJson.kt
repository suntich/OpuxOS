package io.github.lengsukq.opaldesk.resourcepacks

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

internal const val MAX_ENVELOPE_BYTES = 512 * 1024
internal const val MAX_PAYLOAD_BYTES = 360 * 1024

/** Check syntax and duplicate keys before platform JSONObject parsing. */
internal object ResourceJson {
    private const val MAX_NESTING = 12
    private const val MAX_TOKENS = 40_000

    fun parse(bytes: ByteArray, limit: Int = MAX_PAYLOAD_BYTES): JSONObject {
        require(bytes.size in 1..limit) { "Resource size is invalid" }
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        Scanner(text).check()
        return JSONObject(text)
    }

    private class Scanner(private val source: String) {
        private var position = 0
        private var tokens = 0

        fun check() {
            require(peek() == '{')
            value(0)
            require(peek() == null)
        }

        private fun value(depth: Int) {
            require(depth < MAX_NESTING && ++tokens <= MAX_TOKENS)
            when (peek()) {
                '{' -> fields(depth + 1)
                '[' -> items(depth + 1)
                '"' -> quoted()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }

        private fun fields(depth: Int) {
            expect('{')
            if (take('}')) return
            val keys = HashSet<String>()
            do {
                require(keys.add(quoted()))
                expect(':')
                value(depth)
            } while (take(','))
            expect('}')
        }

        private fun items(depth: Int) {
            expect('[')
            if (take(']')) return
            do value(depth) while (take(','))
            expect(']')
        }

        private fun quoted(): String {
            expect('"')
            val text = StringBuilder()
            while (position < source.length) {
                val next = source[position++]
                if (next == '"') return text.toString().also { require(wellFormedUtf16(it)) }
                require(next >= ' ')
                text.append(if (next == 92.toChar()) escaped() else next)
            }
            error("Unclosed JSON string")
        }

        private fun escaped(): Char {
            require(position < source.length)
            return when (val next = source[position++]) {
                '"', '/', 92.toChar() -> next
                'b' -> 8.toChar()
                'f' -> 12.toChar()
                'n' -> 10.toChar()
                'r' -> 13.toChar()
                't' -> 9.toChar()
                'u' -> {
                    val end = position + 4
                    require(end <= source.length)
                    val hex = source.substring(position, end)
                    require(hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
                    position = end
                    hex.toInt(16).toChar()
                }
                else -> error("Invalid JSON escape")
            }
        }

        private fun number() {
            if (source.getOrNull(position) == '-') position++
            if (source.getOrNull(position) == '0') {
                position++
            } else {
                require(source.getOrNull(position)?.let { it in '1'..'9' } == true)
                digits()
            }
            // Resource schema purposely accepts only exact integral values.
        }

        private fun digits() {
            while (source.getOrNull(position)?.let { it in '0'..'9' } == true) position++
        }

        private fun literal(literal: String) {
            require(source.startsWith(literal, position))
            position += literal.length
        }

        private fun expect(char: Char) = require(take(char))
        private fun take(char: Char): Boolean {
            if (peek() != char) return false
            position++
            return true
        }

        private fun peek(): Char? {
            while (true) when (source.getOrNull(position)) {
                ' ', 9.toChar(), 10.toChar(), 13.toChar() -> position++
                else -> break
            }
            return source.getOrNull(position)
        }
    }

    private fun wellFormedUtf16(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (char.isLowSurrogate()) return false
            if (char.isHighSurrogate() && text.getOrNull(index++)?.isLowSurrogate() != true) return false
        }
        return true
    }
}

internal fun JSONObject.fields(required: Set<String>, optional: Set<String> = emptySet()) {
    val actual = keys().asSequence().toSet()
    require(actual.containsAll(required) && (actual - required).all { it in optional }) { "Unknown or incomplete fields" }
}

internal fun JSONObject.integer(key: String, range: LongRange): Long {
    val value = get(key)
    require(value is Int || value is Long)
    return (value as Number).toLong().also { require(it in range) }
}

internal fun JSONObject.text(key: String, maximum: Int, empty: Boolean = false): String =
    (get(key) as? String ?: error("Expected text for $key")).also {
        require(it.length <= maximum && (empty || it.isNotBlank()) && it.none(::unsafeText))
    }

private fun unsafeText(char: Char): Boolean =
    (char.isISOControl() && char != 10.toChar()) || char in '\u202a'..'\u202e' || char in '\u2066'..'\u2069'

internal fun JSONArray.objects(max: Int): List<JSONObject> {
    require(length() <= max)
    return (0 until length()).map(::getJSONObject)
}

fun canonicalResourceLocale(tag: String): String? = runCatching {
    require(tag.length in 2..35 && tag.matches(Regex("[A-Za-z0-9-]+")))
    val locale = Locale.Builder().setLanguageTag(tag).build()
    require(locale.language.isNotEmpty() && locale.extensionKeys.isEmpty())
    locale.toLanguageTag()
}.getOrNull()
