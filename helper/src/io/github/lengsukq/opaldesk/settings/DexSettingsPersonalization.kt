package io.github.lengsukq.opaldesk.settings

import android.content.Context
import io.github.lengsukq.opaldesk.prefs.AppPrefs

/** Use enum names, never ordinals or translated labels, in persisted navigation preferences. */
internal data class DexSettingsPersonalization(
    val categories: List<DexSettingsCategory> = DexSettingsPersonalizationPolicy.defaultCategories,
    val shortcuts: List<SettingId> = DexSettingsPersonalizationPolicy.defaultShortcuts,
) {
    fun pin(id: SettingId): DexSettingsPersonalization {
        val target = id.anchor
        if (shortcuts.size >= DexSettingsPersonalizationPolicy.MAX_SHORTCUTS ||
            target !in DexSettingsPersonalizationPolicy.pinnable || target in shortcuts) return this
        return copy(shortcuts = shortcuts + target)
    }

    fun unpin(id: SettingId) = copy(shortcuts = shortcuts - id.anchor)

    fun reorderCategories(source: Int, target: Int) = copy(categories = moveTo(categories, source, target))
    fun reorderShortcuts(source: Int, target: Int) = copy(shortcuts = moveTo(shortcuts, source, target))

    private fun <T> moveTo(values: List<T>, source: Int, target: Int): List<T> {
        if (source !in values.indices || target !in values.indices || source == target) return values
        return values.toMutableList().apply { add(target, removeAt(source)) }
    }

    fun moveCategory(index: Int, direction: Int) = copy(categories = move(categories, index, direction))
    fun moveShortcut(index: Int, direction: Int) = copy(shortcuts = move(shortcuts, index, direction))

    private fun <T> move(values: List<T>, index: Int, direction: Int): List<T> {
        return if (direction in -1..1 && index in values.indices) moveTo(values, index, index + direction) else values
    }
}

internal object DexSettingsPersonalizationPolicy {
    const val MAX_SHORTCUTS = 8
    val defaultCategories = listOf(
        DexSettingsCategory.APPEARANCE, DexSettingsCategory.THEME, DexSettingsCategory.DOCK,
        DexSettingsCategory.WINDOWS, DexSettingsCategory.DISPLAY_CAST, DexSettingsCategory.INPUT_IME,
        DexSettingsCategory.AUDIO, DexSettingsCategory.LABS, DexSettingsCategory.PLUGINS, DexSettingsCategory.SYSTEM_DIAG,
        DexSettingsCategory.ABOUT,
    )
    val defaultShortcuts = listOf(SettingId.DISPLAY, SettingId.DOCK_EDGE, SettingId.KEY_BINDINGS)
    /** Only anchored destinations. Pinning navigates to the row; it never executes its action. */
    val pinnable = listOf(
        SettingId.THEME_WALLPAPER, SettingId.ACCENT, SettingId.CHROME_SPEED, SettingId.CHROME_GLASS,
        SettingId.PROFILE_SLOTS, SettingId.STARTUP_MODE, SettingId.WIDGET_STORE, SettingId.LANGUAGE, SettingId.DOCK_EDGE,
        SettingId.BAR_LAYOUT, SettingId.DOCK_SIZE, SettingId.DOCK_HIDE, SettingId.DISPLAY, SettingId.DESKTOP_SCALE,
        SettingId.FPS, SettingId.WIFI, SettingId.BITRATE, SettingId.HOST_SCREEN_POWER, SettingId.AUDIO_OUTPUT,
        SettingId.IME_LOCATION, SettingId.KEY_BINDINGS, SettingId.TRACKPAD_SPEED, SettingId.SHORTCUTS,
        SettingId.MULTI_TOUCH, SettingId.WINDOW_SIZE, SettingId.WINDOW_MEMORY, SettingId.STAGE, SettingId.MULTITASK,
        SettingId.PLUGIN_CENTER, SettingId.VERSION, SettingId.UPDATES,
        SettingId.AUTO_RESTORE, SettingId.KEEP_LAYOUT, SettingId.CURRENT_MODE, SettingId.STAGE_RAIL,
        SettingId.BAR_APPEARANCE, SettingId.TOP_VISIBLE, SettingId.DOCK_VISIBLE, SettingId.ORB,
        SettingId.BLACKOUT_MODE, SettingId.WIRED_ROTATION, SettingId.GLOBAL_PERIPHERAL_BINDING,
        SettingId.MOUSE_INPUT, SettingId.INPUT_BACKEND, SettingId.WINDOW_QUOTA, SettingId.LABS_OVERVIEW,
    )

    fun decode(categoryNames: String?, shortcutNames: String?): DexSettingsPersonalization {
        val categoriesByName = DexSettingsCategory.entries.associateBy { it.name }
        val idsByName = SettingId.entries.associateBy { it.name }
        val stored = categoryNames.orEmpty().split(',').mapNotNull(categoriesByName::get).distinct()
        val shortcuts = if (shortcutNames == null) defaultShortcuts else shortcutNames.split(',')
            .mapNotNull(idsByName::get).map { it.anchor }.filter { it in pinnable }
            .distinct().take(MAX_SHORTCUTS)
        // Insert new pages in the standard group for users who only changed their shortcuts.
        val order = if (stored == defaultCategories.filter { it in stored }) defaultCategories
            else (stored + defaultCategories).distinct()
        return DexSettingsPersonalization(order, shortcuts)
    }

    fun availableToPin(personalization: DexSettingsPersonalization, query: String, connected: Boolean): List<SettingId> {
        val matches = if (query.isBlank()) pinnable else DexSettingsSearchIndex.search(query, connected).map { it.anchor }
        return matches.distinct().filter { it in pinnable && it !in personalization.shortcuts && it.available(connected) }
    }
}

internal object DexSettingsDragPolicy {
    /** Center thresholds are measured in root coordinates, including scrolled-off rows. */
    fun targetIndex(source: Int, pointerY: Float, centers: List<Float>): Int? {
        if (source !in centers.indices || !pointerY.isFinite() || centers.any { !it.isFinite() } ||
            centers.zipWithNext().any { (a, b) -> a >= b }) return null
        return centers.withIndex().count { (index, center) -> index != source && pointerY >= center }
    }

    /** Scroll only inside the viewport; an outside release must not save an order. */
    fun edgeScroll(y: Float, top: Float, bottom: Float, edge: Float, maxStep: Float): Float {
        if (!y.isFinite() || !top.isFinite() || !bottom.isFinite() ||
            !edge.isFinite() || !maxStep.isFinite() || y < top || y > bottom ||
            edge <= 0f || maxStep <= 0f || bottom <= top) return 0f
        val zone = minOf(edge, (bottom - top) / 2f)
        return when {
            y < top + zone -> -maxStep * (1f - (y - top) / zone)
            y > bottom - zone -> maxStep * (1f - (bottom - y) / zone)
            else -> 0f
        }
    }
}

internal object DexSettingsPersonalizationStore {
    private const val CATEGORY_KEY = "dex_settings_category_order"
    private const val SHORTCUT_KEY = "dex_settings_quick_links"

    fun read(ctx: Context): DexSettingsPersonalization {
        val prefs = AppPrefs.sharedPrefs(ctx)
        return DexSettingsPersonalizationPolicy.decode(prefs?.getString(CATEGORY_KEY, null), prefs?.getString(SHORTCUT_KEY, null))
    }

    fun write(ctx: Context, value: DexSettingsPersonalization) {
        AppPrefs.sharedPrefs(ctx)?.edit()
            ?.putString(CATEGORY_KEY, value.categories.joinToString(",") { it.name })
            ?.putString(SHORTCUT_KEY, value.shortcuts.joinToString(",") { it.name })?.apply()
    }
}
