package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.MiniJson
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.arr
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.long
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.str
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import java.util.concurrent.atomic.AtomicInteger

/**
 * Saved multi-window task workspace preset captured from Mission Control (调度中心),
 * letting users launch and arrange the exact group of apps back into their saved bounds in 1 tap.
 */
data class SavedTaskLayoutPreset(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val windows: List<SavedLayoutWindow>,
    val sourceSlot: Int? = null,
    val snapshot: WorkspaceSnapshot = WorkspaceSnapshot(WorkspaceLaunchMode.DESKTOP, windows, savedAtMs = createdAtMs),
)

internal object TaskLayoutPresetCodec {
    const val MAX_PRESETS = 16
    const val MAX_NAME_LEN = 32
    private val seq = AtomicInteger(1)

    fun buildDefaultPresetName(
        windows: List<SavedLayoutWindow>,
        resolveAppLabel: (pkg: String, userId: Int) -> String,
    ): String {
        val labels = windows
            .sortedByDescending { it.zOrder }
            .map { w ->
                resolveAppLabel(w.pkg, w.userId)
                    .trim()
                    .ifEmpty { w.pkg.substringAfterLast('.').ifEmpty { w.pkg } }
            }
            .distinct()
        return when {
            labels.isEmpty() -> "Workspace"
            labels.size <= 2 -> labels.joinToString(" · ").take(MAX_NAME_LEN)
            else -> "${labels[0]} · ${labels[1]} +${labels.size - 2}".take(MAX_NAME_LEN)
        }
    }

    fun captureFromScene(
        scene: CompositorScene?,
        resolveAppLabel: (pkg: String, userId: Int) -> String,
        customName: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        presetId: String? = null,
    ): SavedTaskLayoutPreset? {
        val captured = ProfileConfigCodec.captureSceneLayoutWindows(scene)
        if (captured.isEmpty()) return null
        val cleanedName = customName?.trim()?.take(MAX_NAME_LEN)?.takeIf { it.isNotEmpty() }
            ?: buildDefaultPresetName(captured, resolveAppLabel)
        val id = presetId?.trim()?.takeIf { it.isNotEmpty() }
            ?: "task_${nowMs}_${seq.getAndIncrement()}"
        return SavedTaskLayoutPreset(
            id = id,
            name = cleanedName,
            createdAtMs = nowMs,
            windows = captured,
        )
    }

    fun addOrPrepend(
        existing: List<SavedTaskLayoutPreset>,
        preset: SavedTaskLayoutPreset,
        maxPresets: Int = MAX_PRESETS,
    ): List<SavedTaskLayoutPreset> =
        (listOf(preset) + existing.filterNot { it.id == preset.id }).take(maxPresets.coerceAtLeast(1))

    fun toJson(presets: List<SavedTaskLayoutPreset>): String = buildString(512) {
        append("{\"version\":1,\"presets\":[")
        presets.forEachIndexed { idx, p ->
            if (idx > 0) append(',')
            append("{\"id\":").append(MiniJson.quote(p.id))
            append(",\"name\":").append(MiniJson.quote(p.name))
            append(",\"createdAtMs\":").append(p.createdAtMs)
            append(",\"windows\":")
            ProfileConfigCodec.appendSavedLayoutJsonArray(this, p.windows)
            append('}')
        }
        append("]}")
    }

    fun fromJson(raw: String?): List<SavedTaskLayoutPreset> {
        if (raw.isNullOrBlank() || raw.length > WorkspaceMemoryCodec.MAX_BYTES || !StageTemplateJson(raw).valid())
            return emptyList()
        return try {
            val root = MiniJson.parseObject(raw) ?: return emptyList()
            val arr = root.arr("presets") ?: return emptyList()
            val out = ArrayList<SavedTaskLayoutPreset>(arr.size)
            for (item in arr) {
                val po = item as? Map<*, *> ?: continue
                val id = po.str("id", "").trim()
                if (id.length !in 1..128 || out.any { it.id == id }) continue
                val rawWindows = po.arr("windows") ?: continue
                if (rawWindows.size !in 1..StageWorkspaceCodec.MAX_WINDOWS) continue
                val windows = ProfileConfigCodec.parseSavedLayoutJsonArray(rawWindows)
                if (windows.size != rawWindows.size) continue
                val name = po.str("name", "").trim().take(MAX_NAME_LEN)
                    .ifEmpty { buildDefaultPresetName(windows) { pkg, _ -> pkg.substringAfterLast('.') } }
                out.add(
                    SavedTaskLayoutPreset(
                        id = id,
                        name = name,
                        createdAtMs = po.long("createdAtMs", 0L),
                        windows = windows,
                    ),
                )
            }
            out.take(MAX_PRESETS)
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
