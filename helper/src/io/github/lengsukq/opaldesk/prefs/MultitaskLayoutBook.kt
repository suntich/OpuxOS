package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.compositor.MultitaskPreset
import java.util.UUID

enum class MultitaskRailEdge { LEFT, RIGHT, TOP, BOTTOM }

data class MultitaskGrid(
    val mainRows: Int = 1,
    val mainColumns: Int = 2,
    val railRows: Int = 4,
    val railColumns: Int = 2,
    val edge: MultitaskRailEdge = MultitaskRailEdge.RIGHT,
) {
    internal fun isValid(): Boolean =
        validArea(mainRows, mainColumns) && validArea(railRows, railColumns)

    fun key(): String {
        require(isValid()) { "Invalid multitask grid dimensions" }
        return "CUSTOM_${mainRows}_${mainColumns}_${railRows}_${railColumns}_${edge.name}"
    }

    companion object {
        private val keyPattern = Regex("CUSTOM_([1-5])_([1-5])_([1-5])_([1-5])_(LEFT|RIGHT|TOP|BOTTOM)")

        private fun validArea(rows: Int, columns: Int) =
            rows in 1..5 && columns in 1..5 && rows * columns <= 10

        fun fromKey(key: String?): MultitaskGrid? {
            val match = key?.let(keyPattern::matchEntire) ?: return null
            val (mainRows, mainColumns, railRows, railColumns, edge) = match.destructured
            return MultitaskGrid(
                mainRows.toInt(), mainColumns.toInt(),
                railRows.toInt(), railColumns.toInt(), MultitaskRailEdge.valueOf(edge),
            ).takeIf { it.isValid() }
        }
    }
}

data class MultitaskNamedLayout(val id: String, val name: String, val grid: MultitaskGrid)

data class MultitaskLayoutBook(
    val selected: String? = null,
    val layouts: List<MultitaskNamedLayout> = emptyList(),
    val stackedPermille: Int = 0,
    val stackedRightPermille: Int = 0,
) {
    internal fun splitFor(preset: MultitaskPreset): Int = when (preset) {
        MultitaskPreset.STACKED -> stackedPermille
        MultitaskPreset.STACKED_RIGHT -> stackedRightPermille
        else -> 0
    }

    internal fun withSplit(preset: MultitaskPreset, permille: Int): MultitaskLayoutBook = when (preset) {
        MultitaskPreset.STACKED -> copy(stackedPermille = splitOrAuto(permille))
        MultitaskPreset.STACKED_RIGHT -> copy(stackedRightPermille = splitOrAuto(permille))
        else -> this
    }

    fun selectedKey(legacy: String?): String {
        val grid = layouts.firstOrNull { it.id == selected }?.grid
        return grid?.takeIf { it.isValid() }?.key()
            ?: selected?.takeIf(::isBuiltin)
            ?: legacy?.takeIf(::isBuiltin)
            ?: AUTO
    }

    fun save(id: String?, name: String, grid: MultitaskGrid): MultitaskLayoutBook? {
        val cleanName = name.trim()
        if (!validName(cleanName) || !grid.isValid() || duplicateName(cleanName, id)) return null
        if (id == null) {
            if (layouts.size >= MAX_LAYOUTS) return null
            val newId = "layout-${UUID.randomUUID()}"
            return copy(selected = newId, layouts = layouts + MultitaskNamedLayout(newId, cleanName, grid))
        }
        if (layouts.none { it.id == id }) return null
        return copy(selected = id, layouts = layouts.map {
            if (it.id == id) MultitaskNamedLayout(id, cleanName, grid) else it
        })
    }

    fun remove(id: String): MultitaskLayoutBook =
        if (layouts.none { it.id == id }) this
        else copy(selected = if (selected == id) AUTO else selected, layouts = layouts.filterNot { it.id == id })

    private fun duplicateName(name: String, exceptId: String?) =
        layouts.any { it.id != exceptId && it.name.equals(name, ignoreCase = true) }

    companion object {
        const val MAX_LAYOUTS = 12
        const val MAX_NAME_LENGTH = 20
        private const val AUTO = "AUTO"
        private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")

        /** 0 means the adaptive video-friendly ratio, not a collapsed pane. */
        internal fun splitOrAuto(value: Int) = if (value in 200..800) value else 0

        internal fun isBuiltin(key: String) = MultitaskPreset.entries.any { it.name == key }

        internal fun validId(id: String) = idPattern.matches(id) && !isBuiltin(id)

        internal fun validName(name: String) =
            name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name.none { it.isISOControl() }

        internal fun decode(selected: String?, items: Sequence<MultitaskNamedLayout>): MultitaskLayoutBook {
            val layouts = mutableListOf<MultitaskNamedLayout>()
            for (item in items) {
                if (layouts.size == MAX_LAYOUTS) break
                if (!validId(item.id) || !validName(item.name) || layouts.any {
                    it.id == item.id || it.name.equals(item.name, ignoreCase = true)
                }) continue
                layouts += item
            }
            val safeSelection = selected?.let {
                if (isBuiltin(it) || layouts.any { layout -> layout.id == it }) it else AUTO
            }
            return MultitaskLayoutBook(safeSelection, layouts.toList())
        }
    }
}
