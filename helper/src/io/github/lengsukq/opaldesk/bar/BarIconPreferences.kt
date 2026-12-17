package io.github.lengsukq.opaldesk.bar

import org.json.JSONObject

/** Persist the names, not UI order or translated labels. */
enum class BarIconStyle { CLASSIC, ROUND, SOLID, DUO }

/**
 * Icon choices are global, like the menu bar itself. A component's place in a layout or its
 * current visibility never changes its key. User app icons and titles are deliberately excluded.
 */
data class BarIconPreferences private constructor(
    val preset: BarIconStyle,
    private val overrides: Map<String, BarIconStyle>,
) {
    constructor(preset: BarIconStyle = BarIconStyle.CLASSIC) : this(preset, emptyMap())

    val customCount: Int get() = overrides.size

    fun style(kind: BarKind, id: String): BarIconStyle = overrides[key(kind, id)] ?: preset

    fun withStyle(kind: BarKind, id: String, style: BarIconStyle): BarIconPreferences {
        val key = key(kind, id)
        if (key !in supported) return this
        return copy(overrides = if (style == preset) overrides - key else overrides + (key to style))
    }

    internal fun encode(): String = JSONObject()
        .put("preset", preset.name)
        .put("items", JSONObject().apply { overrides.forEach { (key, style) -> put(key, style.name) } })
        .toString()

    companion object {
        private fun key(kind: BarKind, id: String) = "${kind.name}:$id"

        internal fun items(kind: BarKind) = BarComponentRegistry.items(kind).filter { item ->
            when (kind) {
                BarKind.TOP -> item.id == "battery" || item.id == "wifi" || topActionGlyph(item.id) != null
                BarKind.DOCK -> dockActionGlyph(item.id) != null
                BarKind.WINDOW -> false
            }
        }

        private val supported = listOf(BarKind.TOP, BarKind.DOCK).flatMap { kind ->
            items(kind).map { key(kind, it.id) }
        }.toSet()

        private fun named(name: String?) = BarIconStyle.entries.firstOrNull { it.name == name }

        internal fun decode(raw: String?): BarIconPreferences {
            if (raw.isNullOrBlank()) return BarIconPreferences()
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return BarIconPreferences()
            val preset = named(json.optString("preset")) ?: BarIconStyle.CLASSIC
            val items = json.optJSONObject("items") ?: return BarIconPreferences(preset)
            val overrides = buildMap {
                for (key in supported) {
                    val style = named(items.optString(key)) ?: continue
                    if (style != preset) put(key, style)
                }
            }
            return BarIconPreferences(preset, overrides)
        }
    }
}
