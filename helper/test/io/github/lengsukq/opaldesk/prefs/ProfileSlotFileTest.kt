package io.github.lengsukq.opaldesk.prefs

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileSlotFileTest {
    @get:Rule val storage = TemporaryFolder()
    private val before = ProfileStoreState()
    private val after = before.copy(activeSlotId = 2, workingConfig = before.slots[2])

    @Test fun aChangedWorkspaceNeverReplacesAnExistingProfile() {
        val file = storage.newFile("profile.json")
        persistProfileFile(file, before)
        val original = file.readText()
        assertThrows(IllegalStateException::class.java) {
            persistProfileFile(file, after) { error("workspace changed before rename") }
        }
        assertEquals(original, file.readText())
        assertFalse(File(storage.root, "profile.json.tmp").exists())
    }

    @Test fun aFailedStrictWriteIsNotReportedAsSuccessful() {
        val file = storage.newFolder("profile.json")
        val old = File(file, "sentinel").apply { writeText("previous") }
        assertThrows(IOException::class.java) { persistProfileFile(file, after) {} }
        assertEquals("previous", old.readText())
        assertFalse(File(storage.root, "profile.json.tmp").exists())
    }

    @Test fun aSuccessfulStrictWriteCanBeReadInANewProcess() {
        val file = storage.newFile("profile.json")
        persistProfileFile(file, after) {}
        assertEquals(2, ProfileConfigStore.fromJson(file.readText())?.activeSlotId)
    }
}
