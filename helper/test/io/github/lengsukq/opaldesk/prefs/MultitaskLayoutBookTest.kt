package io.github.lengsukq.opaldesk.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultitaskLayoutBookTest {
    @Test
    fun gridKeyRoundTripsAllEdgesAndRejectsMalformedDimensions() {
        for (edge in MultitaskRailEdge.entries) {
            val grid = MultitaskGrid(mainRows = 5, railRows = 2, railColumns = 5, edge = edge)
            assertEquals(grid, MultitaskGrid.fromKey(grid.key()))
            assertTrue(grid.key().matches(Regex("[A-Z0-9_]{1,40}")))
        }
        for (key in listOf("CUSTOM_0_2_4_2_RIGHT", "CUSTOM_5_3_4_2_RIGHT",
            "CUSTOM_1_2_4_3_RIGHT", "CUSTOM_1_2_4_2_UNKNOWN", " CUSTOM_1_2_4_2_RIGHT")) {
            assertNull(key, MultitaskGrid.fromKey(key))
        }
        assertEquals("CUSTOM_1_2_4_2_RIGHT", MultitaskGrid().key())
    }

    @Test
    fun saveKeepsStableIdentityAndRejectsDuplicateInvalidAndExcessLayouts() {
        val grid = MultitaskGrid()
        val first = requireNotNull(MultitaskLayoutBook().save(null, "  阅读 ", grid))
        val id = requireNotNull(first.selected)
        assertEquals("阅读", first.layouts.single().name)
        assertEquals(grid.key(), first.selectedKey("LEFT"))
        assertNull(first.save(null, "阅读 ", grid))
        assertNull(first.save(null, "a".repeat(21), grid))
        assertNull(first.save(null, "a\nb", grid))
        assertNull(first.save(null, "   ", grid))
        assertNull(first.save(null, "bad grid", grid.copy(railRows = Int.MAX_VALUE)))
        assertNull(first.save("missing", "valid", grid))

        val full = (2..12).fold(first) { book, n -> requireNotNull(book.save(null, "Layout $n", grid)) }
        assertNull(full.save(null, "Thirteenth", grid))
        val edited = requireNotNull(full.save(id, "阅读和笔记", grid.copy(edge = MultitaskRailEdge.BOTTOM)))
        assertEquals(id, edited.selected)
        assertEquals(12, edited.layouts.size)
        assertEquals("CUSTOM_1_2_4_2_BOTTOM", edited.selectedKey(null))
        assertEquals("AUTO", edited.remove(id).selectedKey("LEFT"))
    }

    @Test
    fun oldProfilesUseLegacyAndNewProfilesRoundTripPerSlot() {
        val old = requireNotNull(ProfileConfigCodec.fromJson("""{"version":4,"profiles":[{"id":0}]}"""))
        assertNull(old.workingConfig.multitaskLayouts.selected)
        assertEquals("LEFT", old.workingConfig.multitaskLayouts.selectedKey("LEFT"))
        val book = requireNotNull(MultitaskLayoutBook().save(null, "工作 \"A\"", MultitaskGrid()))
        val slots = old.slots.map {
            when (it.id) {
                0 -> it.copy(multitaskLayouts = book)
                1 -> it.copy(multitaskLayouts = MultitaskLayoutBook("GRID6_RIGHT"))
                else -> it
            }
        }
        val restored = requireNotNull(ProfileConfigCodec.fromJson(ProfileConfigCodec.toJson(old.copy(slots = slots))))
        assertEquals(book, restored.workingConfig.multitaskLayouts)
        assertEquals("GRID6_RIGHT", restored.slots[1].multitaskLayouts.selectedKey("LEFT"))
        assertNull(restored.slots[2].multitaskLayouts.selected)
    }

    @Test
    fun malformedCustomEntriesDoNotDiscardSlotOrRestoreMissingSelection() {
        val raw = """{"profiles":[{"id":0,"targetFps":120,"multitaskLayouts":{"selected":"missing","layouts":[
            null, {"id":"AUTO","name":"Reserved","grid":"CUSTOM_1_2_4_2_RIGHT"},
            {"id":"bad","name":"Invalid dimensions","grid":"CUSTOM_4_4_4_2_RIGHT"},
            {"id":"one","name":"Valid","grid":"CUSTOM_1_2_4_2_RIGHT"},
            {"id":"two","name":"valid","grid":"CUSTOM_1_2_4_2_LEFT"}
        ]}}]}"""
        val restored = requireNotNull(ProfileConfigCodec.fromJson(raw)).workingConfig
        assertEquals(120, restored.targetFps)
        assertEquals("AUTO", restored.multitaskLayouts.selected)
        assertEquals(listOf("one"), restored.multitaskLayouts.layouts.map { it.id })
    }

    @Test
    fun scopedUpdateRejectsStaleSlotAndBookWithoutSavingWorkingEdits() {
        val state = ProfileStoreState()
        val inProgress = state.copy(
            workingConfig = state.workingConfig.copy(targetFps = 120),
            hasUnsavedChanges = true,
        )
        val expected = MultitaskLayoutBook()
        val next = MultitaskLayoutBook("TOP")
        assertNull(inProgress.withMultitaskLayouts(1, expected, next))
        assertNull(inProgress.withMultitaskLayouts(0, MultitaskLayoutBook("LEFT"), next))
        val updated = requireNotNull(inProgress.withMultitaskLayouts(0, expected, next))
        assertEquals(120, updated.workingConfig.targetFps)
        assertEquals(0, updated.activeSavedSlot.targetFps)
        assertEquals(next, updated.workingConfig.multitaskLayouts)
        assertEquals(next, updated.activeSavedSlot.multitaskLayouts)
        assertEquals(inProgress.slots.drop(1), updated.slots.drop(1))
        assertTrue(updated.hasUnsavedChanges)
    }
}
