package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.BackupFormat.json
import io.github.lengsukq.opaldesk.prefs.BackupFormat.objectValue
import io.github.lengsukq.opaldesk.prefs.BackupFormat.parse
import io.github.lengsukq.opaldesk.prefs.BackupFormat.validLabel
import io.github.lengsukq.opaldesk.prefs.BackupFormat.validPackage

/** Project only the portable part of each saved slot. Never copy a binding, input backend or launch policy. */
internal object BackupProfiles {
    private const val MAX_APPS = 512
    private val geometryKey = Regex("([A-Za-z0-9_.]+)(?:#w[1-9][0-9]{0,3})?")
    private val fields = mapOf(
        BackupType.STARTUP to setOf("name", "startupMode"),
        BackupType.DISPLAY to setOf("globalCustomDpi", "windowDpiScalePct", "targetFps", "maxVdCount",
            "desktopUiScale", "windowSupersampleMode"),
        BackupType.SOUND_AND_TOUCH to setOf("audioBitrate", "trackpadSensitivity"),
        BackupType.APPEARANCE to setOf("windowChromeStyle", "slotBarIcons", "slotWallpaper", "slotOnlineWallpaper"),
        BackupType.STAGE_RAIL to setOf("top", "dock", "autoHideRail", "railPosition", "railDensity"),
        BackupType.MULTITASK_GRID to setOf("multitaskLayouts"),
        BackupType.SAVED_DESKTOP to setOf("savedLayout"),
        BackupType.SAVED_STAGE to setOf("groups", "activeGroupId"),
        BackupType.APP_DPI to setOf("appCustomDpis"),
        BackupType.APP_CROP to setOf("appTopCropDps"),
        BackupType.WINDOW_POSITIONS to setOf("appWindowBounds"),
    )

    private fun slotMap(slot: WorkspaceProfileConfig): BackupFields {
        val encoded = ProfileConfigCodec.toJson(ProfileStoreState(slots = listOf(slot)))
        return objectValue((parse(encoded)["profiles"] as List<*>).single())
    }

    fun manualMode(type: BackupType) = when (type) {
        BackupType.SAVED_DESKTOP -> WorkspaceLaunchMode.DESKTOP
        BackupType.SAVED_STAGE -> WorkspaceLaunchMode.STAGE
        else -> null
    }

    fun collect(slot: WorkspaceProfileConfig, memory: WorkspaceMemoryState): Map<BackupKey, BackupFields> {
        // Manual saves are independent of "last used". Never resurrect a cleared slot on export.
        fun manual(mode: WorkspaceLaunchMode) = if (memory.entry(slot.id, mode).cleared) null
            else slot.savedSnapshot(mode)?.let(BackupLayouts::portable)
        val stage = manual(WorkspaceLaunchMode.STAGE)?.stage
        // Filter non-primary Android users before building a portable map.
        val safe = slot.copy(
            appCustomDpis = slot.appCustomDpis.filterKeys(::validPackage),
            appTopCropDps = slot.appTopCropDps.filterKeys(::validPackage),
            appWindowBounds = slot.appWindowBounds.filter { (key, bounds) -> validBounds(key, bounds) },
            stageWorkspace = stage ?: slot.stageWorkspace?.let { SavedStageWorkspace(config = it.config) },
            savedLayout = manual(WorkspaceLaunchMode.DESKTOP)?.windows.orEmpty(),
            boundTargets = emptyList(), customResolution = null,
        )
        val raw = slotMap(safe)
        return buildMap {
            for (type in fields.keys) {
                val section = project(raw, type)
                if (section.isEmpty() || !portable(type, safe)) continue
                put(BackupKey(type, slot.id), section)
            }
        }
    }

    private fun project(raw: BackupFields, type: BackupType): BackupFields {
        val source = if (type == BackupType.STAGE_RAIL || type == BackupType.SAVED_STAGE) {
            raw["stageWorkspace"]?.let { objectValue(it) } ?: return emptyMap()
        } else raw
        return source.filterKeys { it in fields.getValue(type) }
    }

    private fun validBounds(key: String, bounds: SavedAppWindowBounds): Boolean {
        if (key.length > 261) return false
        val pkg = geometryKey.matchEntire(key)?.groupValues?.get(1) ?: return false
        if (!validPackage(pkg)) return false
        val window = SavedLayoutWindow(pkg, "", bounds.leftRatio, bounds.topRatio,
            bounds.rightRatio, bounds.bottomRatio, bounds.presentation)
        return WorkspaceSnapshot(WorkspaceLaunchMode.DESKTOP, windows = listOf(window)).checked() != null
    }

    private fun portable(type: BackupType, slot: WorkspaceProfileConfig) = when (type) {
        BackupType.APP_CROP -> slot.appTopCropDps.size in 1..MAX_APPS && slot.appTopCropDps.keys.all(::validPackage)
        BackupType.APP_DPI -> slot.appCustomDpis.size in 1..MAX_APPS && slot.appCustomDpis.keys.all(::validPackage)
        BackupType.WINDOW_POSITIONS -> slot.appWindowBounds.size in 1..MAX_APPS &&
            slot.appWindowBounds.all { (key, bounds) -> validBounds(key, bounds) }
        BackupType.SAVED_DESKTOP, BackupType.SAVED_STAGE -> {
            val snapshot = slot.savedSnapshot(requireNotNull(manualMode(type)))
            snapshot != null && BackupLayouts.portable(snapshot) == snapshot &&
                (type != BackupType.SAVED_STAGE || slot.stageWorkspace == snapshot.stage)
        }
        BackupType.STARTUP -> validLabel(slot.name, 64)
        BackupType.MULTITASK_GRID -> slot.multitaskLayouts.layouts.all {
            validLabel(it.name, MultitaskLayoutBook.MAX_NAME_LENGTH)
        }
        BackupType.APPEARANCE -> slot.appearance != WorkspaceSlotAppearance()
        else -> true
    }

    fun decode(key: BackupKey, data: BackupFields): WorkspaceProfileConfig {
        require(data.isNotEmpty() && fields.getValue(key.type).containsAll(data.keys))
        val raw = when (key.type) {
            BackupType.STAGE_RAIL, BackupType.SAVED_STAGE -> mapOf("stageWorkspace" to data)
            else -> data
        }
        val single = mapOf("profiles" to listOf(raw + ("id" to key.slot)))
        val decoded = requireNotNull(ProfileConfigCodec.fromJson(json(single))).slots[key.slot]
        // Normalizing a damaged or out-of-range value to a default is not an acceptable import.
        require(portable(key.type, decoded) && project(slotMap(decoded), key.type) == data)
        return decoded
    }

    /** Assign just the selected properties, not a round-tripped whole profile (would quantize unrelated windows). */
    fun apply(target: WorkspaceProfileConfig, key: BackupKey, source: WorkspaceProfileConfig): WorkspaceProfileConfig {
        require(target.id == key.slot && source.id == key.slot)
        val display = source.displayPreferences
        val current = target.displayPreferences
        return when (key.type) {
            BackupType.SAVED_DESKTOP -> target.copy(savedLayout = source.savedLayout)
            BackupType.SAVED_STAGE -> {
                val groups = requireNotNull(source.stageWorkspace)
                target.copy(stageWorkspace = (target.stageWorkspace ?: SavedStageWorkspace())
                    .copy(groups = groups.groups, activeGroupId = groups.activeGroupId))
            }
            BackupType.STARTUP -> target.copy(name = source.name, startupMode = source.startupMode)
            BackupType.DISPLAY -> target.copy(
                globalCustomDpi = source.globalCustomDpi, targetFps = source.targetFps,
                maxVdCount = source.maxVdCount, windowDpiScalePct = source.windowDpiScalePct,
                displayPreferences = current.copy(
                    desktopUiScale = display.desktopUiScale, windowSupersampleMode = display.windowSupersampleMode,
                ),
            )
            BackupType.SOUND_AND_TOUCH -> target.copy(displayPreferences = current.copy(
                audioBitrate = display.audioBitrate, trackpadSensitivity = display.trackpadSensitivity,
            ))
            BackupType.APPEARANCE -> target.copy(appearance = source.appearance)
            BackupType.STAGE_RAIL -> target.copy(stageWorkspace = (target.stageWorkspace ?: SavedStageWorkspace())
                .copy(config = requireNotNull(source.stageWorkspace).config))
            BackupType.MULTITASK_GRID -> target.copy(multitaskLayouts = source.multitaskLayouts)
            BackupType.APP_DPI -> target.copy(appCustomDpis = merge(target.appCustomDpis, source.appCustomDpis))
            BackupType.APP_CROP -> target.copy(appTopCropDps = merge(target.appTopCropDps, source.appTopCropDps))
            BackupType.WINDOW_POSITIONS -> target.copy(appWindowBounds = merge(target.appWindowBounds, source.appWindowBounds))
            else -> error("Not a slot setting")
        }
    }

    private fun <T> merge(target: Map<String, T>, source: Map<String, T>): Map<String, T> =
        (target + source).also { if (it.size > maxOf(MAX_APPS, target.size)) throw BackupFull() }
}
