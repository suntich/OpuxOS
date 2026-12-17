package io.github.lengsukq.opaldesk.l10n

import java.util.IllformedLocaleException
import java.util.Locale

/** An empty selection follows the OS; explicit selections survive pack removal. */
@ConsistentCopyVisibility
data class LanguagePriority private constructor(val tags: List<String>) {
    val followsSystem: Boolean get() = tags.isEmpty()

    fun requested(system: List<String>): List<String> = if (followsSystem) normalize(system) else tags

    fun add(tag: String): LanguagePriority = of(tags + tag)

    fun remove(tag: String): LanguagePriority = of(tags - tag)

    fun move(index: Int, offset: Int): LanguagePriority {
        val target = index + offset
        if (index !in tags.indices || target !in tags.indices || index == target) return this
        return of(tags.toMutableList().apply { add(target, removeAt(index)) })
    }

    companion object {
        const val MAX = 3
        private val tagPattern = Regex("[a-zA-Z]{2,8}(?:[-_][a-zA-Z0-9]{1,8})*")

        fun canonical(tag: String?): String? {
            val trimmed = tag?.trim() ?: return null
            if (trimmed.length > 80 || trimmed.equals("system", true) || !tagPattern.matches(trimmed)) return null
            val locale = try {
                Locale.Builder().setLanguageTag(trimmed.replace('_', '-')).clearExtensions().build()
            } catch (_: IllformedLocaleException) {
                return null
            }
            return locale.toLanguageTag().takeUnless { locale.language.isEmpty() || it == "und" }
        }

        fun normalize(tags: List<String>): List<String> =
            tags.asSequence().mapNotNull(::canonical).distinct().take(MAX).toList()

        fun of(tags: List<String>): LanguagePriority = LanguagePriority(normalize(tags))

        fun migrate(stored: String?, legacy: String?): LanguagePriority =
            if (stored != null) of(stored.split(','))
            else of(listOfNotNull(canonical(legacy)))

        /**
         * Try exact locale before a compatible base. Do not jump across scripts or between peer
         * regions (pt-BR can fall back to pt but not pt-PT). Treat Chinese legacy region tags as
         * their corresponding written script; do not fold Traditional into Simplified.
         */
        fun variants(tag: String): List<String> {
            val canonical = canonical(tag) ?: return emptyList()
            val locale = Locale.forLanguageTag(canonical)
            val language = locale.language
            val script = locale.script.ifEmpty {
                if (language != "zh") ""
                else if (locale.country in setOf("TW", "HK", "MO")) "Hant" else "Hans"
            }
            return if (script.isNotEmpty()) listOf(canonical, "$language-$script").distinct()
            else listOf(canonical, language).distinct()
        }

        /** Null means there is no compatible trusted translation before the final fallback. */
        fun builtin(tag: String): String? = when {
            tag == "en" -> "en"
            tag == "zh-Hans" || tag == "zh-CN" -> "zh-CN"
            else -> null
        }

        fun fallback(requested: List<String>): List<String> =
            if (requested.firstOrNull()?.let { Locale.forLanguageTag(it).language == "zh" } == true)
                listOf("zh-CN", "en") else listOf("en")
    }
}
