package io.github.lengsukq.opaldesk.settings

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf

/** One map for drill-in, search and pinned links. Never write UI expansion to profile preferences. */
internal val SettingId.disclosureGroup: SettingId?
    get() = when (anchor) {
        SettingId.BAR_LAYOUT, SettingId.DOCK_SEARCH, SettingId.DOCK_SETTINGS -> SettingId.BAR_LAYOUT
        SettingId.BAR_APPEARANCE -> SettingId.BAR_APPEARANCE
        SettingId.ORB, SettingId.ORB_ENABLE, SettingId.ORB_DIM, SettingId.ORB_HOVER,
        SettingId.ORB_OPACITY, SettingId.ORB_SNAP -> SettingId.ORB
        SettingId.WIRED, SettingId.WIRED_COMPAT, SettingId.WIRED_ROTATION,
        SettingId.NATIVE_OUTPUT, SettingId.AUTO_RESOLUTION -> SettingId.WIRED
        SettingId.STAGE_LAYOUT, SettingId.STAGE_TOP, SettingId.STAGE_DOCK,
        SettingId.STAGE_RAIL, SettingId.STAGE_AUTO_HIDE -> SettingId.STAGE_LAYOUT
        SettingId.RESOURCES, SettingId.WINDOW_QUOTA, SettingId.RESOURCE_MODE -> SettingId.RESOURCES
        SettingId.INPUT_COMPAT, SettingId.INPUT_BACKEND, SettingId.MOUSE_INPUT -> SettingId.INPUT_COMPAT
        else -> null
    }

internal class DexSettingsDisclosures(val isZh: Boolean) {
    private val overrides = mutableStateMapOf<SettingId, Boolean>()

    fun expanded(group: SettingId, initiallyExpanded: Boolean) = overrides[group] ?: initiallyExpanded

    fun setExpanded(group: SettingId, expanded: Boolean) {
        overrides[group] = expanded
    }

    fun reveal(target: SettingId) {
        target.disclosureGroup?.let { setExpanded(it, true) }
    }
}

internal val LocalDexSettingsDisclosures = compositionLocalOf<DexSettingsDisclosures?> { null }
