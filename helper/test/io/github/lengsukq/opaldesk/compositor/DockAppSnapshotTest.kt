package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.bar.BarComponentId
import io.github.lengsukq.opaldesk.bar.DockLayoutEntry
import org.junit.Assert.*
import org.junit.Test

class DockAppSnapshotTest {
    private val primary = TaskbarAppSlot("app.chat", ".Personal", "Personal", 0, "")
    private val clone = TaskbarAppSlot("app.chat", ".Clone", "Clone", 999, "clone")
    private val running = TaskbarAppSlot("app.notes", ".Notes", "Notes", 0, "")

    @Test fun retainedLazyItemNoLongerResolvesAfterTheThirdAppExits() {
        val original = DockAppSnapshot(listOf(primary, clone, running))
        val retained = DockLayoutEntry(BarComponentId.PINNED, 48f, appKey = original.keys[2])
        val key = requireNotNull(retained.appKey)
        assertEquals(2, original[key]?.index)
        assertNull(DockAppSnapshot(listOf(primary, clone))[key])
    }

    @Test fun retainedLazyItemsResolveTheRightProfilesAfterReorderOrReplacement() {
        val snapshot = DockAppSnapshot(listOf(running, clone, primary))
        val primaryEntry = DockLayoutEntry(BarComponentId.PINNED, 48f, appKey = primary.appKey)
        val cloneEntry = DockLayoutEntry(BarComponentId.PINNED, 48f, appKey = clone.appKey)
        assertEquals("app:app.chat", primaryEntry.key)
        assertEquals("app:app.chat#u999", cloneEntry.key)
        assertEquals(IndexedValue(2, primary), snapshot[requireNotNull(primaryEntry.appKey)])
        assertEquals(IndexedValue(1, clone), snapshot[requireNotNull(cloneEntry.appKey)])
        assertNull(DockAppSnapshot(listOf(primary, running))[requireNotNull(cloneEntry.appKey)])
        assertEquals("component:apps", DockLayoutEntry(BarComponentId.APPS, 48f).key)
    }
}
