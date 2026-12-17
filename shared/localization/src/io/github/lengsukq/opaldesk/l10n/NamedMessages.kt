package io.github.lengsukq.opaldesk.l10n

import java.util.Locale

/** The catalog controls words, not argument types, control flow, links or formatting operations. */
sealed interface NamedMessage {
    data class Plain(val text: String) : NamedMessage
    data class Plural(val selector: String, val forms: Map<String, String>) : NamedMessage
}

object NamedMessages {
    const val MESSAGE_LIMIT = 1_200
    private val placeholder = Regex("\\{([A-Za-z][A-Za-z0-9_]{0,31})\\}")
    private val pluralForms = setOf("zero", "one", "two", "few", "many", "other")
    private val bidiControls = setOf('\u061c', '\u200e', '\u200f', '\u202a', '\u202b', '\u202c',
        '\u202d', '\u202e', '\u2066', '\u2067', '\u2068', '\u2069')

    fun names(value: String): Set<String> = placeholder.findAll(value).map { it.groupValues[1] }.toSet()

    fun isPlainTemplate(value: String): Boolean {
        if (value.isBlank() || value.length > MESSAGE_LIMIT) return false
        if (value.any { it in bidiControls || (it.isISOControl() && it !in "\n\t") }) return false
        val remainder = placeholder.replace(value, "")
        return '{' !in remainder && '}' !in remainder
    }

    fun render(
        message: NamedMessage,
        expected: Set<String>,
        values: Map<String, Any>,
        tag: String,
        selectPlural: (Double, Locale) -> String,
        formatValue: (Any, Locale) -> String,
    ): String? {
        if (values.keys != expected || values.values.any { !validArgument(it) }) return null
        val locale = Locale.forLanguageTag(tag)
        val pattern = when (message) {
            is NamedMessage.Plain -> message.text
            is NamedMessage.Plural -> {
                val count = (values[message.selector] as? Number)?.toDouble() ?: return null
                val other = message.forms["other"] ?: return null
                if (!pluralForms.containsAll(message.forms.keys)) return null
                if (message.forms.values.any { !isPlainTemplate(it) || names(it) != expected }) return null
                message.forms[selectPlural(count, locale)] ?: other
            }
        }
        if (!isPlainTemplate(pattern) || names(pattern) != expected) return null
        return placeholder.replace(pattern) { formatValue(values.getValue(it.groupValues[1]), locale) }
    }

    private fun validArgument(value: Any): Boolean = when (value) {
        is String, is CharSequence, is Boolean -> true
        is Number -> value.toDouble().isFinite()
        else -> false
    }
}
