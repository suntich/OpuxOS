package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.MiniJson
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.arr
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.bool
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.int
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.long
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.obj
import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.str

/** The file and each entry are bounded. An invalid record is never an implicit request to launch an app. */
internal object WorkspaceMemoryCodec {
    const val MAX_BYTES = 2 * 1024 * 1024

    private fun StringBuilder.field(key: String, value: String?) {
        if (value != null) append(",\"").append(key).append("\":").append(MiniJson.quote(value))
    }

    private fun StringBuilder.snapshot(value: WorkspaceSnapshot) {
        append("{\"mode\":").append(MiniJson.quote(value.mode.name))
        append(",\"savedAt\":").append(value.savedAtMs)
        field("focus", value.focusKey)
        if (value.stage != null) {
            append(",\"stage\":")
            StageWorkspaceCodec.append(this, value.stage)
        } else {
            append(",\"windows\":")
            ProfileConfigCodec.appendSavedLayoutJsonArray(this, value.windows)
        }
        if (value.mode == WorkspaceLaunchMode.MULTITASK) {
            field("preset", value.preset)
            if (value.splitPermille != 0) append(",\"splitPermille\":").append(value.splitPermille)
            field("anchor", value.pageAnchor)
            append(",\"page\":").append(value.page)
            append(",\"order\":").append(value.order.joinToString(",", "[", "]") { MiniJson.quote(it) })
        }
        append('}')
    }

    fun encode(state: WorkspaceMemoryState): String = buildString {
        append("{\"version\":1,\"records\":[")
        state.records.entries.forEachIndexed { index, (key, item) ->
            if (index > 0) append(',')
            append("{\"slot\":").append(key.slotId)
            field("mode", key.mode.name)
            field("policy", item.policy.name)
            field("templateId", item.templateId)
            if (item.cleared) append(",\"cleared\":true")
            if (item.skipOnce) append(",\"skipOnce\":true")
            item.snapshot?.let { append(",\"last\":"); snapshot(it) }
            item.draft?.let { append(",\"draft\":"); snapshot(it) }
            append('}')
        }
        append("],\"templates\":[")
        state.templates.forEachIndexed { index, item ->
            if (index > 0) append(',')
            append("{\"id\":").append(MiniJson.quote(item.id))
            field("name", item.name)
            append(",\"createdAt\":").append(item.createdAtMs)
            item.sourceSlot?.let { append(",\"sourceSlot\":").append(it) }
            append(",\"snapshot\":")
            snapshot(item.snapshot)
            append('}')
        }
        append("]}")
    }

    private fun Map<*, *>.snapshot(name: String): WorkspaceSnapshot? {
        if (!containsKey(name)) return null
        val obj = requireNotNull(obj(name))
        val mode = requireNotNull(WorkspaceLaunchMode.parse(obj.str("mode", "")))
        val raw = obj.arr("windows").orEmpty()
        require(raw.size <= StageWorkspaceCodec.MAX_WINDOWS)
        val windows = ProfileConfigCodec.parseSavedLayoutJsonArray(raw)
        require(raw.size == windows.size)
        val stageMap = obj.obj("stage")
        val stage = StageWorkspaceCodec.parse(stageMap)
        if (stageMap != null) {
            val groups = requireNotNull(stageMap.arr("groups"))
            require(groups.size == stage?.groups?.size)
            require(groups.sumOf { requireNotNull((it as? Map<*, *>)?.arr("windows")).size } == stage?.windowCount)
        }
        return requireNotNull(WorkspaceSnapshot(
            mode, windows, stage, obj["preset"] as? String,
            obj.arr("order").orEmpty().map { it as String },
            obj["focus"] as? String, obj.int("page", 0), obj["anchor"] as? String, obj.long("savedAt", 0),
            splitPermille = obj.int("splitPermille", 0),
        ).checked())
    }

    fun decode(raw: String): WorkspaceMemoryState? = runCatching {
        require(raw.length in 1..MAX_BYTES && StageTemplateJson(raw).valid())
        val root = requireNotNull(MiniJson.parseObject(raw))
        require(root["version"] == 1L)
        val presets = requireNotNull(root.arr("templates"))
        require(presets.size <= TaskLayoutPresetCodec.MAX_PRESETS)
        val templates = presets.map {
            val row = it as Map<*, *>
            val id = row.str("id", "")
            val name = row.str("name", "")
            require(id.length in 1..128 && name.length in 1..TaskLayoutPresetCodec.MAX_NAME_LEN)
            val slot = row.int("sourceSlot", -1).takeIf { s -> s in 0 until ProfileConfigStore.SLOT_COUNT }
            val snapshot = requireNotNull(row.snapshot("snapshot"))
            SavedTaskLayoutPreset(id, name, row.long("createdAt", 0), snapshot.members, slot, snapshot)
        }
        require(templates.distinctBy { it.id }.size == templates.size)
        val records = requireNotNull(root.arr("records"))
        require(records.size <= ProfileConfigStore.SLOT_COUNT * WorkspaceLaunchMode.entries.size)
        var result = WorkspaceMemoryState(templates = templates)
        for (item in records) {
            val row = item as Map<*, *>
            val mode = requireNotNull(WorkspaceLaunchMode.parse(row.str("mode", "")))
            val slot = requireNotNull(row["slot"] as? Long)
            require(slot >= 0 && slot < ProfileConfigStore.SLOT_COUNT)
            require(!row.containsKey("skipOnce") || row["skipOnce"] is Boolean)
            require(!row.containsKey("cleared") || row["cleared"] is Boolean)
            val key = WorkspaceMemoryKey(slot.toInt(), mode)
            require(key !in result.records)
            result = result.change(key) {
                WorkspaceMemoryEntry(
                    policy = WorkspaceMemoryPolicy.valueOf(row.str("policy", "")),
                    snapshot = row.snapshot("last"),
                    cleared = row.bool("cleared", false),
                    draft = row.snapshot("draft"),
                    skipOnce = row.bool("skipOnce", false),
                    templateId = row["templateId"] as? String,
                )
            }
        }
        result
    }.getOrNull()
}
