package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCatalogChangesTest {
    private val icons = linkedSetOf("app", "app#u10", "app#u999", "other#u10", "app.tools", "keep")
    private var clearCount = 0
    private var snapshots = 0
    private val changes = AppCatalogChanges(
        clearApps = { clearCount++ },
        snapshotIconKeys = { snapshots++; icons.toSet() },
        removeIcon = { icons.remove(it) },
    )

    @Test
    fun workProfileBatchScansOnceAndEvictsOnlyExactPackagesAcrossProfiles() {
        changes.invalidate(arrayOf("app", "other", "app", "not.cached"))
        assertEquals(setOf("app.tools", "keep"), icons)
        assertEquals(1, clearCount)
        assertEquals(1, snapshots)
        assertEquals(1L, changes.revision.value)
    }

    @Test
    fun unchangedAppMetadataStillAdvancesRevisionAndRejectsOldIconDecode() {
        val before = changes.revision.value
        changes.invalidate(arrayOf("app"))
        val after = changes.revision.value
        assertEquals(before + 1L, after)
        val published = mutableListOf<String>()
        changes.publishIfCurrent(before) { published += "old icon" }
        changes.publishIfCurrent(after) { published += "new icon" }
        assertEquals(listOf("new icon"), published)
    }

    @Test
    fun uncachedPackageAlsoRefreshesLauncherAndEmptyBatchIsIgnored() {
        val initial = icons.toSet()
        changes.invalidate(emptyArray())
        assertEquals(0, snapshots)
        changes.invalidate(arrayOf("new.app"))
        assertEquals(initial, icons)
        assertEquals(1, clearCount)
        assertEquals(1L, changes.revision.value)
    }

    @Test
    fun unknownPackageStillClearsAllProfilesOnce() {
        changes.invalidate(arrayOf("other", null))
        assertTrue(icons.isEmpty())
        assertEquals(1, snapshots)
        assertEquals(1L, changes.revision.value)
    }
}
