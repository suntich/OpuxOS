package io.github.lengsukq.opaldesk.resourcepacks

import org.json.JSONObject

internal object ResourceContentPolicy {
    private val accents = setOf("default", "violet", "teal", "rose", "amber", "graphite")
    private val metrics = setOf("clock", "date", "battery")
    private val templates = mapOf("metric" to 1, "paired_metrics" to 2, "shortcut" to 0)
    private val actions = setOf("launch_app", "launch_group", "open_settings")
    private val pluralCategories = setOf("zero", "one", "two", "few", "many", "other")
    private val namePattern = Regex("[a-zA-Z][a-zA-Z0-9_]{0,47}")
    private val messageKey = Regex("[a-zA-Z][a-zA-Z0-9_.-]{1,159}")
    private val componentId = Regex("[a-z][a-z0-9_]{0,47}")
    private val placeholder = Regex("\\{([a-zA-Z][a-zA-Z0-9_]{0,47})\\}")

    fun validate(type: String, content: JSONObject) {
        when (type) {
            "component" -> component(content)
            "theme" -> theme(content)
            "language" -> language(content)
            else -> error("Unsupported resource type")
        }
    }

    private fun component(content: JSONObject) {
        content.fields(setOf("components"))
        val specs = content.getJSONArray("components").objects(24)
        require(specs.isNotEmpty())
        val ids = HashSet<String>()
        specs.forEach { spec ->
            spec.fields(setOf("id", "title", "template", "placements", "bindings", "action", "accent"))
            val id = spec.text("id", 48)
            require(componentId.matches(id) && ids.add(id))
            spec.text("title", 80)
            require(spec.text("accent", 12) in accents)
            val template = spec.text("template", 24)
            val count = templates[template] ?: error("Unsupported component template")
            require(choices(spec, "bindings", metrics).size == count)
            val placements = choices(spec, "placements", setOf("desktop", "dock"))
            require(placements.isNotEmpty())
            val action = spec.text("action", 20)
            if (template == "shortcut") require(placements == setOf("desktop") && action in actions)
            else require(action == "none")
        }
    }

    private fun choices(json: JSONObject, key: String, allowed: Set<String>): Set<String> {
        val list = json.getJSONArray(key)
        require(list.length() <= allowed.size)
        return (0 until list.length()).map {
            (list.get(it) as? String ?: error("Invalid component option")).also { value -> require(value in allowed) }
        }.toSet().also { require(it.size == list.length()) }
    }

    private fun theme(content: JSONObject) {
        content.fields(setOf("accent", "glass", "icons"))
        require(content.text("accent", 12) in accents)
        require(content.text("glass", 12) in setOf("minimal", "balanced", "frosted"))
        require(content.text("icons", 12) in setOf("classic", "round", "solid", "duo"))
    }

    private fun language(content: JSONObject) {
        content.fields(setOf("locale", "nativeName", "messages"))
        require(canonicalResourceLocale(content.text("locale", 35)) != null)
        content.text("nativeName", 56)
        val messages = content.getJSONObject("messages")
        require(messages.length() in 1..8000)
        for (key in messages.keys()) {
            require(messageKey.matches(key))
            if (messages.get(key) is String) template(messages.text(key, 2048)) else plural(messages.getJSONObject(key))
        }
    }

    private fun plural(value: JSONObject) {
        value.fields(setOf("arg", "forms"))
        require(namePattern.matches(value.text("arg", 48)))
        val forms = value.getJSONObject("forms")
        forms.fields(setOf("other"), pluralCategories)
        for (category in forms.keys()) template(forms.text(category, 2048))
    }

    private fun template(text: String) {
        require(placeholder.findAll(text).take(17).count() <= 16)
        val literal = placeholder.replace(text, "")
        require('{' !in literal && '}' !in literal)
    }
}
