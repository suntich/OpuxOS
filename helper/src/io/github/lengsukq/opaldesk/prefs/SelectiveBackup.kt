package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.MiniJson
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** These names are part of format 1. New settings must explicitly opt in, never dump an app store. */
internal enum class BackupType(val perSlot: Boolean = false, val personal: Boolean = false) {
    THEME, MOTION, DOCK, DESKTOP, LANGUAGE, CAST_VIDEO,
    SHORTCUTS(personal = true), PINNED(personal = true),
    STARTUP(true, true), DISPLAY(true), SOUND_AND_TOUCH(true), APPEARANCE(true),
    STAGE_RAIL(true), MULTITASK_GRID(true, true),
    APP_DPI(true, true), APP_CROP(true, true), WINDOW_POSITIONS(true, true),
    SAVED_DESKTOP(true, true), SAVED_STAGE(true, true),
    DESKTOP_LAYOUT(true, true), STAGE_GROUPS(true, true), MULTITASK_LAYOUT(true, true),
    TEMPLATES(personal = true),
}

internal data class BackupKey(val type: BackupType, val slot: Int = GLOBAL) {
    init {
        require(if (type.perSlot) slot in 0 until ProfileConfigStore.SLOT_COUNT else slot == GLOBAL)
    }
    val wire: String get() = if (slot == GLOBAL) type.name else type.name + ":" + slot

    companion object {
        const val GLOBAL = -1
        private val valid = BackupType.entries.flatMap { type ->
            if (type.perSlot) (0 until ProfileConfigStore.SLOT_COUNT).map { BackupKey(type, it) }
            else listOf(BackupKey(type))
        }.associateBy { it.wire }
        fun parse(wire: String) = requireNotNull(valid[wire])
    }
}

internal typealias BackupFields = Map<String, Any?>
internal data class BackupDocument(val entries: Map<BackupKey, BackupFields>) {
    fun selected(keys: Set<BackupKey>): BackupDocument {
        require(keys.isNotEmpty() && entries.keys.containsAll(keys))
        return BackupDocument(entries.filterKeys { it in keys })
    }
}

internal class BackupTooLarge : IllegalArgumentException()
internal class BackupIncompatible : IllegalArgumentException()
internal class BackupBusy : IllegalStateException()
internal class BackupFull : IllegalStateException()

/**
 * Only UTF-8 JSON, no archives, paths, serialized classes, or embedded binaries.
 * A checksum detects accidental edits, it is NOT authorization: validate all fields even when it matches.
 */
internal object BackupFormat {
    const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_NODES = 85_000
    private const val FORMAT = "OpalDesk.settings"
    private const val VERSION = 1L

    fun read(input: InputStream): BackupDocument {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            require(count > 0)
            if (bytes.size() + count > MAX_BYTES) throw BackupTooLarge()
            bytes.write(buffer, 0, count)
        }
        return decode(bytes.toByteArray())
    }

    fun encode(document: BackupDocument): ByteArray {
        require(document.entries.isNotEmpty())
        val sections = document.entries.mapKeys { it.key.wire }
        val payload = json(sections)
        val text = json(mapOf("format" to FORMAT, "version" to VERSION, "sections" to sections, "sha256" to digest(payload)))
        val bytes = text.toByteArray()
        if (bytes.size > MAX_BYTES || !StageTemplateJson(text, MAX_NODES).valid()) throw BackupTooLarge()
        return bytes
    }

    fun decode(bytes: ByteArray): BackupDocument {
        if (bytes.size > MAX_BYTES) throw BackupTooLarge()
        val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        require(StageTemplateJson(text, MAX_NODES).valid())
        val root = parse(text)
        require(root.keys == setOf("format", "version", "sections", "sha256") && root["format"] == FORMAT)
        if (root["version"] != VERSION) throw BackupIncompatible()
        val sections = objectValue(root["sections"])
        require(sections.isNotEmpty() && sections.size <= BackupType.entries.size * ProfileConfigStore.SLOT_COUNT)
        require(root["sha256"] == digest(json(sections)))
        val entries = sections.map { (wire, raw) ->
            val key = BackupKey.parse(wire)
            val fields = objectValue(raw)
            when {
                BackupLayouts.handles(key.type) -> BackupLayouts.decode(key, fields)
                key.type.perSlot -> BackupProfiles.decode(key, fields)
                else -> BackupPreferences.checked(key.type, fields)
            }
            key to fields
        }
        return BackupDocument(entries.toMap())
    }

    private fun digest(payload: String): String =
        MessageDigest.getInstance("SHA-256").digest(payload.toByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    @Suppress("UNCHECKED_CAST")
    fun objectValue(value: Any?): BackupFields = value as? BackupFields ?: error("Expected an object")
    fun parse(text: String): BackupFields = requireNotNull(MiniJson.parseObject(text))

    fun json(value: Any?): String = when (value) {
        is String -> {
            require(value.length <= 8192 && (value.none(Char::isSurrogate) || Charsets.UTF_8.newEncoder().canEncode(value)))
            MiniJson.quote(value)
        }
        is Map<*, *> -> objectValue(value).toSortedMap().entries.joinToString(",", "{", "}") { (key, v) ->
            json(key) + ":" + json(v)
        }
        is List<*> -> value.joinToString(",", "[", "]") { json(it) }
        is Long, is Int, is Boolean -> value.toString()
        is Float -> { require(value.isFinite()); value.toString() }
        is Double -> { require(value.isFinite()); value.toString() }
        else -> error("Unsupported value")
    }

    fun validLabel(label: String, max: Int) = label.length in 1..max && label.isNotBlank() &&
        label.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

    private val pkg = Regex("[a-zA-Z0-9_]+(?:[.][a-zA-Z0-9_]+)*")
    fun validPackage(value: String) = value.length in 1..255 && pkg.matches(value)
}
