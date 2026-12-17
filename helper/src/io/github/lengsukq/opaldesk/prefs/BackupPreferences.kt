package io.github.lengsukq.opaldesk.prefs

import android.content.Context
import io.github.lengsukq.opaldesk.compositor.DockAppearancePolicy as Dock
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.l10n.LanguagePriority
import io.github.lengsukq.opaldesk.prefs.DisplayAndInputPrefs as Display
import io.github.lengsukq.opaldesk.prefs.DockCustomizationStore as DockStore

/** A whitelist is the only mapping from a portable setting to local storage. Never read SharedPreferences.all. */
internal object BackupPreferences {
    internal data class Field(
        val store: String,
        val key: String,
        val default: Any,
        val accepts: (Any) -> Boolean = { true },
    ) {
        fun read(context: Context): Any? {
            val p = context.getSharedPreferences(store, Context.MODE_PRIVATE)
            if (!p.contains(key)) return null
            return when (default) {
                is Int -> p.getInt(key, default)
                is Float -> p.getFloat(key, default)
                is Boolean -> p.getBoolean(key, default)
                is String -> p.getString(key, null)
                else -> error("Unknown type")
            }
        }

        fun local(value: Any?): Any {
            val typed: Any = when (default) {
                is Int -> Math.toIntExact(value as Long)
                is Float -> (value as Double).toFloat().also { require(it.toString().toDouble() == value) }
                is Boolean -> value as Boolean
                is String -> value as String
                else -> error("Unknown type")
            }
            require(accepts(typed))
            return typed
        }
    }

    private const val APP = AppPrefs.PREFS_NAME
    private const val THEME = DesktopThemePrefs.PREFS_NAME
    private const val DOCK = DockStore.PREFS_NAME
    private const val LANGUAGE = "opaldesk_language_priority_v1"
    private const val MAX_PACKAGES = 256

    private fun packages(value: String) = value.split(',').filter(BackupFormat::validPackage).distinct()

    private fun packageField(key: String) = Field(APP, key, Display.DEFAULT_PINNED.joinToString(",")) {
        val raw = it as String
        val apps = packages(raw)
        raw.length <= 8192 && apps.size in 1..MAX_PACKAGES && apps.joinToString(",") == raw
    }

    private fun language(raw: String): LanguagePriority {
        require(raw.length <= 255)
        val tags = if (raw.isEmpty()) emptyList() else raw.split(',')
        return LanguagePriority.of(tags).also { require(it.tags == tags) }
    }

    private val rules = mapOf(
        BackupType.THEME to listOf(
            Field(APP, Display.KEY_THEME_MODE, AppPrefs.THEME_LIGHT) { it as Int in AppPrefs.THEME_LIGHT..AppPrefs.THEME_DARK },
            Field(APP, Display.KEY_WALLPAPER_PRESET, 0) { it as Int in 0..3 },
            Field(THEME, "accent", DesktopAccent.DEFAULT.name) { value -> DesktopAccent.entries.any { it.name == value } },
            Field(THEME, "iconStyle", DesktopIconStyle.NATIVE.name) { value -> DesktopIconStyle.entries.any { it.name == value } },
            Field(THEME, "localUiScale", 1f) { it as Float in DesktopScalePolicy.localRange },
        ),
        BackupType.MOTION to listOf(
            Field(THEME, "windowMotionSpeed", 100) { DesktopChromeAppearance(speed = it as Int).normalized().speed == it },
            Field(THEME, "floatingCloseShrink", 2) { DesktopChromeAppearance(shrink = it as Int).normalized().shrink == it },
            Field(THEME, "chromeGlass", 100) { DesktopChromeAppearance(glass = it as Int).normalized().glass == it },
        ),
        BackupType.DOCK to listOf(
            Field(APP, Display.KEY_DOCK_OPACITY, Dock.DEFAULT_OPACITY) { Dock.clampOpacity(it as Float) == it },
            Field(APP, Display.KEY_DOCK_SCALE, Dock.DEFAULT_SCALE) { Dock.clampScale(it as Float) == it },
            Field(DOCK, DockStore.KEY_SIZE_PRESET, DockSizePreset.STANDARD.name) { v -> DockSizePreset.entries.any { it.name == v } },
            Field(DOCK, DockStore.KEY_GLASS_STYLE, DockGlassStyle.BALANCED.name) { v -> DockGlassStyle.entries.any { it.name == v } },
            Field(DOCK, DockStore.KEY_FLOATING_STYLE, true),
            Field(DOCK, DockStore.KEY_AUTO_HIDE, false),
            Field(DOCK, DockStore.KEY_AUTO_HIDE_DELAY_SEC, Dock.DEFAULT_AUTO_HIDE_DELAY_SEC) {
                it as Int in Dock.MIN_AUTO_HIDE_DELAY_SEC..Dock.MAX_AUTO_HIDE_DELAY_SEC
            },
            Field(DOCK, DockStore.KEY_SHOW_RUNNING_APPS, true),
            Field(DOCK, DockStore.KEY_SHOW_RUNNING_DOTS, true),
        ),
        BackupType.DESKTOP to listOf(
            Field(APP, Display.KEY_SHOW_DESKTOP_GUIDE_ICON, true),
            Field(APP, Display.KEY_SHOW_DESKTOP_DEX_SETTINGS_ICON, true),
            Field(APP, Display.KEY_SWAP_WINDOW_HEADER_BUTTONS, false),
        ),
        BackupType.CAST_VIDEO to listOf(Field(APP, CastAndCompanionPrefs.KEY_CAST_BITRATE_KBPS, 0) {
            CastAndCompanionPrefs.normalizeCastBitrateKbps(it as Int) == it
        }),
        BackupType.SHORTCUTS to listOf(packageField(Display.KEY_DESKTOP_SHORTCUTS)),
        BackupType.PINNED to listOf(packageField(Display.KEY_DOCK_PINNED)),
        BackupType.LANGUAGE to listOf(Field(LANGUAGE, "tags", "") { language(it as String); true }),
    )

    private val byKey = rules.values.flatten().associateBy { it.key }
    fun field(key: String): Field = byKey.getValue(key)

    fun checked(type: BackupType, data: BackupFields): BackupFields {
        val schema = rules.getValue(type)
        require(data.size == schema.size)
        schema.forEach { it.local(data[it.key]) }
        return data
    }

    fun read(context: Context): Map<BackupType, BackupFields> = buildMap {
        for ((type, schema) in rules) {
            val values = schema.associate { field ->
                val raw = field.read(context)
                val value = when (type) {
                    BackupType.LANGUAGE -> LanguagePriority.migrate(raw as? String, AppPrefs.getLanguagePref(context))
                        .tags.joinToString(",")
                    BackupType.SHORTCUTS, BackupType.PINNED -> packages((raw ?: field.default) as String).joinToString(",")
                    else -> raw ?: field.default
                }
                field.key to value
            }
            // A legacy setting outside current bounds should not disable backup of unrelated data.
            if (schema.all { it.accepts(values.getValue(it.key)) }) {
                put(type, BackupFormat.parse(BackupFormat.json(values)))
            }
        }
    }

    fun changes(context: Context, document: BackupDocument): Map<String, Any> = buildMap {
        document.entries.forEach { (key, values) ->
            if (key.type !in rules) return@forEach
            checked(key.type, values).forEach { (name, value) ->
                val field = field(name)
                val restored = field.local(value)
                val next = if (key.type == BackupType.PINNED || key.type == BackupType.SHORTCUTS) {
                    val local = (field.read(context) ?: field.default) as String
                    val merged = (packages(restored as String) + local.split(',').filter(String::isNotBlank)).distinct()
                    if (merged.size > MAX_PACKAGES) throw BackupFull()
                    merged.joinToString(",")
                } else restored
                if (field.read(context) != next) put(name, next)
            }
        }
    }

    fun write(context: Context, values: Map<String, Any?>) {
        values.keys.groupBy { field(it).store }.forEach { (store, names) ->
            val editor = context.getSharedPreferences(store, Context.MODE_PRIVATE).edit()
            names.forEach { key ->
                when (val value = values[key]) {
                    null -> editor.remove(key)
                    is Boolean -> editor.putBoolean(key, value)
                    is String -> editor.putString(key, value)
                    is Int -> editor.putInt(key, value)
                    is Float -> editor.putFloat(key, value)
                    else -> error("Unsupported preference")
                }
            }
            check(editor.commit())
        }
    }

    fun publish(context: Context, changes: Map<String, Any>) {
        val stores = changes.keys.map { field(it).store }.toSet()
        if (APP in stores) {
            val p = requireNotNull(AppPrefs.sharedPrefs(context))
            Display.reloadPortable(p)
            CastAndCompanionPrefs.reloadPortable(p)
        }
        if (THEME in stores) DesktopThemePrefs.reloadAfterImport(context)
        if (DOCK in stores) DockStore.reloadAfterImport(context)
        if (LANGUAGE in stores) AndroidPackLocale.current()?.setPriority(language(changes.getValue("tags") as String))
    }
}
