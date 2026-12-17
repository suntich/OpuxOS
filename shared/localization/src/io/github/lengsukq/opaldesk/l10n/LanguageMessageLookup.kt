package io.github.lengsukq.opaldesk.l10n

/** Immutable in-memory snapshot; callers never do I/O on a text/layout or frame path. */
data class LanguageDictionary(
    val tag: String,
    val name: String,
    val packId: String,
    val messages: Map<String, NamedMessage>,
)

data class LanguageLookup(
    val requested: List<String>,
    private val dictionaries: Map<String, LanguageDictionary>,
) {
    val candidates = requested.flatMap(LanguagePriority::variants).distinct()
    private val fallback = LanguagePriority.fallback(requested)
    val primaryTag: String = candidates.firstOrNull {
        it in dictionaries || LanguagePriority.builtin(it) != null
    } ?: fallback.first()

    fun text(
        key: String,
        trustedOnly: Boolean,
        bundled: (String) -> String?,
        render: (NamedMessage, String) -> String?,
    ): String? {
        for (tag in candidates) {
            if (!trustedOnly) {
                val candidate = dictionaries[tag]?.messages?.get(key)
                if (candidate != null) render(candidate, tag)?.let { return it }
            }
            val fallback = LanguagePriority.builtin(tag)
            if (fallback != null) bundled(fallback)?.let { return it }
        }
        return fallback.firstNotNullOfOrNull(bundled)
    }
}
