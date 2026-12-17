package io.github.lengsukq.opaldesk.prefs

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class WorkspaceMemoryStoreTest {
    private val desk = WorkspaceLaunchMode.DESKTOP
    private val stage = WorkspaceLaunchMode.STAGE
    private val multi = WorkspaceLaunchMode.MULTITASK

    private inline fun isolated(test: (File, WorkspaceMemoryRepository) -> Unit) {
        val dir = Files.createTempDirectory("opaldesk-memory").toFile()
        try { test(dir, WorkspaceMemoryRepository(WorkspaceMemoryFile(dir))) }
        finally { dir.deleteRecursively() }
    }

    private fun layout(slot: Int = 0, mode: WorkspaceLaunchMode = desk): WorkspaceSnapshot {
        val primary = SavedLayoutWindow("org.test.app$slot", activityClass = ".Home", userId = 999,
            geometryInstanceSlot = 3, independentTask = true)
        val background = SavedLayoutWindow("org.test.app$slot", minimized = true, hibernated = true)
        val windows = listOf(primary, background)
        return when (mode) {
            WorkspaceLaunchMode.DESKTOP -> WorkspaceSnapshot(mode, windows, focusKey = primary.geometryMemoryKey, savedAtMs = 900)
            WorkspaceLaunchMode.MULTITASK -> WorkspaceSnapshot(mode, windows, preset = "GRID6_RIGHT",
                order = listOf(primary.geometryMemoryKey), page = 2, focusKey = primary.geometryMemoryKey,
                pageAnchor = primary.geometryMemoryKey, savedAtMs = 902)
            WorkspaceLaunchMode.STAGE -> WorkspaceSnapshot(mode, stage = SavedStageWorkspace(enabled = true,
                groups = listOf(SavedStageGroup(9, "Studio", windows, primary.pkg + "#u999")), activeGroupId = 9),
                savedAtMs = 901)
        }
    }

    @Test fun homeShortcutResolvesAcrossRenameButNotDeletionOrOtherSlot() = isolated { _, repo ->
        WorkspaceLaunchMode.entries.forEach { mode ->
            val template = requireNotNull(repo.saveTemplate(null, 1, layout(1, mode), "Original"))
            val choice = HomeWorkspaceChoice(1, mode, template.id)
            assertEquals(template.snapshot, choice.resolve(1, repo.stateFlow.value))
            assertNull(choice.resolve(0, repo.stateFlow.value))
            assertTrue(repo.renameTemplate(null, template.id, "Renamed"))
            assertEquals(template.snapshot, choice.resolve(1, repo.stateFlow.value))
            assertTrue(repo.deleteTemplate(null, template.id))
            assertNull(choice.resolve(1, repo.stateFlow.value))
        }
    }

    @Test fun staleHomeResumeDoesNotReplayAfterNewSaveOrClear() = isolated { _, repo ->
        val original = layout()
        assertTrue(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.saveLast(null, 0, original))
        val choice = HomeWorkspaceChoice(0, desk, expected = original)
        assertEquals(original, choice.resolve(0, repo.stateFlow.value))
        assertTrue(repo.saveLast(null, 0, layout(1)))
        assertNull(choice.resolve(0, repo.stateFlow.value))
        assertTrue(repo.clear(null, 0, desk))
        assertNull(HomeWorkspaceChoice.last(repo.stateFlow.value, 0, desk))
    }

    @Test fun fiveSlotsByThreeModesAreIndependentAfterColdRead() = isolated { dir, repo ->
        repeat(5) { slot ->
            WorkspaceLaunchMode.entries.forEach { mode ->
                assertNull(repo.stateFlow.value.automatic(slot, mode))
                assertEquals(WorkspaceMemoryPolicy.POSITION, repo.stateFlow.value.entry(slot, mode).policy)
                assertTrue(repo.setPolicy(null, slot, mode, WorkspaceMemoryPolicy.CONTINUE))
                assertTrue(repo.saveLast(null, slot, layout(slot, mode)))
            }
        }
        val loaded = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value
        assertEquals(15, loaded.records.size)
        repeat(5) { slot -> WorkspaceLaunchMode.entries.forEach { mode ->
            assertEquals(layout(slot, mode), loaded.automatic(slot, mode))
        } }
        assertFalse(repo.setPolicy(null, 5, desk, WorkspaceMemoryPolicy.CONTINUE))
        assertNull(loaded.automatic(-1, desk))
    }

    @Test fun missingClearedAndUnconfirmedDraftAreNotInterchangeable() = isolated { dir, repo ->
        val last = layout()
        val draft = layout(1)
        fun row() = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value.entry(0, desk)
        assertFalse(row().cleared)
        assertNull(row().snapshot)
        assertFalse(repo.saveDraft(null, 0, draft)) // Position-only is not implicit retention.
        assertTrue(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.saveLast(null, 0, last))
        assertFalse(repo.saveLast(null, 0, WorkspaceSnapshot(desk))) // An empty observation is not a clear.
        assertTrue(repo.saveDraft(null, 0, draft))
        assertEquals(last, row().snapshot)
        assertEquals(draft, row().draft)
        assertNull(repo.stateFlow.value.automatic(0, desk))
        assertTrue(repo.discardDraft(null, 0, desk))
        assertEquals(last, repo.stateFlow.value.automatic(0, desk))
        assertTrue(repo.saveDraft(null, 0, draft))
        assertTrue(repo.clear(null, 0, desk))
        assertTrue(row().cleared)
        assertNull(row().snapshot)
        assertNull(row().draft)
        assertTrue(repo.saveLast(null, 0, draft))
        assertFalse(row().cleared)
        assertEquals(draft, repo.stateFlow.value.automatic(0, desk))
    }

    @Test fun discardOnExitSkipsExactlyOneStartupWithoutErasingNamedLayouts() = isolated { dir, repo ->
        repo.setPolicy(null, 1, stage, WorkspaceMemoryPolicy.CONTINUE)
        repo.saveLast(null, 1, layout(1, stage))
        repo.saveDraft(null, 1, layout(4, stage))
        assertTrue(repo.skipOnce(null, 1, stage))
        val cold = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir))
        assertNull(cold.stateFlow.value.entry(1, stage).draft)
        assertNull(cold.stateFlow.value.automatic(1, stage))
        assertTrue(cold.consumeSkip(null, 1, stage))
        assertFalse(cold.consumeSkip(null, 1, stage))
        assertEquals(layout(1, stage), cold.stateFlow.value.automatic(1, stage))
    }

    @Test fun templateSelectionIsExplicitPerModeAndDeletionCannotSwitchToAnotherTemplate() = isolated { dir, repo ->
        val one = requireNotNull(repo.saveTemplate(null, 1, layout(1, stage), "Research"))
        val two = requireNotNull(repo.saveTemplate(null, 1, layout(1, multi), "Parallel"))
        assertFalse(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.TEMPLATE, one.id))
        assertTrue(repo.setPolicy(null, 0, stage, WorkspaceMemoryPolicy.TEMPLATE, one.id))
        assertTrue(repo.setPolicy(null, 3, multi, WorkspaceMemoryPolicy.TEMPLATE, two.id))
        assertTrue(repo.renameTemplate(null, one.id, "Reading"))
        val cold = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir))
        assertEquals(layout(1, stage), cold.stateFlow.value.automatic(0, stage))
        assertEquals("Reading", cold.stateFlow.value.templates.single { it.id == one.id }.name)
        assertTrue(cold.deleteTemplate(null, one.id))
        assertEquals(WorkspaceMemoryPolicy.POSITION, cold.stateFlow.value.entry(0, stage).policy)
        assertNull(cold.stateFlow.value.automatic(0, stage))
        assertEquals(layout(1, multi), cold.stateFlow.value.automatic(3, multi))
        assertNull(cold.stateFlow.value.automatic(1, multi))
    }

    @Test fun migrateV4ExactlyOnceAndNeverFallBackAfterAUserClearOrDamagedFile() = isolated { dir, _ ->
        val slot = WorkspaceProfileConfig(3, "Pad", autoRestoreLayout = true, savedLayout = layout().windows,
            stageWorkspace = layout(mode = stage).stage)
        val old = TaskLayoutPresetCodec.fromJson("""{"version":1,"presets":[{"id":"v1","name":"Desk","windows":[{"pkg":"app.legacy"}]}]}""")
        val migrated = WorkspaceMemoryState.legacy(listOf(slot), old)
        assertEquals(desk, migrated.templates.single().snapshot.mode)
        assertNull(migrated.templates.single().sourceSlot)
        assertEquals(layout().windows, migrated.automatic(3, desk)?.windows)
        assertEquals(slot.stageWorkspace, migrated.automatic(3, stage)?.stage)
        assertNull(migrated.automatic(3, multi))
        val disk = WorkspaceMemoryFile(dir)
        assertEquals(migrated, disk.read(persistMigration = true) { migrated })
        assertEquals(migrated, disk.read { error("migration was not persisted") })
        assertTrue(WorkspaceMemoryRepository(disk).clear(null, 3, desk))
        assertTrue(disk.read { error("legacy consulted twice") }.entry(3, desk).cleared)
        File(dir, "opaldesk_workspaces_v1.json").writeText(WorkspaceMemoryCodec.encode(migrated).dropLast(1))
        assertNull(disk.read { migrated }.automatic(3, desk))
    }

    @Test fun atomicWriteFailurePreservesBothUiAndLastGoodFile() = isolated { dir, repo ->
        assertTrue(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.saveLast(null, 0, layout()))
        val before = repo.stateFlow.value
        val obstacle = File(dir, "opaldesk_workspaces_v1.json.tmp")
        assertTrue(obstacle.mkdir())
        File(obstacle, "not-a-temp-file").writeText("non-empty")
        assertFalse(repo.clear(null, 0, desk))
        assertEquals(before, repo.stateFlow.value)
        assertEquals(before, WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value)
    }

    @Test fun rejectCorruptOrCrossInstanceIdentityAndNeverSerializeRuntimeData() = isolated { dir, repo ->
        val item = layout(mode = multi)
        val first = item.windows.first()
        assertNull(item.copy(order = listOf("org.test.app0#u4")).checked())
        assertNull(item.copy(windows = listOf(first, first)).checked())
        assertNull(item.copy(windows = listOf(first.copy(activityClass = "intent://private"))).checked())
        assertNull(first.copy(leftRatio = Float.NaN).let { WorkspaceSnapshot(desk, listOf(it)).checked() })
        assertTrue(repo.setPolicy(null, 2, multi, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.saveLast(null, 2, item.copy(savedAtMs = 0)))
        assertTrue(repo.stateFlow.value.entry(2, multi).snapshot!!.savedAtMs > 0)
        val raw = File(dir, "opaldesk_workspaces_v1.json").readText()
        listOf("taskId", "windowId", "displayId", "generation", "thumbnail", "bitmap", "intent", "title", "url").forEach {
            assertFalse(it, raw.contains("\"$it\"", ignoreCase = true))
        }
        assertNull(WorkspaceMemoryCodec.decode(raw + "garbage"))
        assertNull(WorkspaceMemoryCodec.decode(raw.replace("\"version\":1", "\"version\":9")))
        assertNull(WorkspaceMemoryCodec.decode(raw.replace("\"slot\":2", "\"slot\":4294967298")))
        assertNull(WorkspaceMemoryCodec.decode(raw.replace("\"slot\":2", "\"slot\":2.1")))
        assertNull(WorkspaceMemoryCodec.decode(raw.replace("\"slot\":2", "\"slot\":2,\"skipOnce\":\"true\"")))
    }

    @Test fun concurrentSlotChangesDoNotLoseARecordOrCommitUnrelatedProfileEdits() = isolated { dir, repo ->
        val before = ProfileConfigStore.stateFlow.value
        val ready = CountDownLatch(1)
        val threads = Executors.newFixedThreadPool(3)
        try {
            val results = (0..4).map { slot -> threads.submit<Boolean> {
                ready.await()
                repo.setPolicy(null, slot, multi, WorkspaceMemoryPolicy.CONTINUE) &&
                    repo.saveLast(null, slot, layout(slot, multi))
            } }
            ready.countDown()
            results.forEach { assertTrue(it.get(10, TimeUnit.SECONDS)) }
            val disk = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value
            repeat(5) { assertEquals(layout(it, multi), disk.automatic(it, multi)) }
            assertEquals(before, ProfileConfigStore.stateFlow.value)
        } finally { threads.shutdownNow() }
    }

    @Test fun staleDebounceCannotUndoCleanExitClearOrPolicyChange() = isolated { _, repo ->
        assertTrue(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.setPolicy(null, 1, desk, WorkspaceMemoryPolicy.CONTINUE))
        val beforeExit = repo.draftTicket(0, desk)
        val other = repo.draftTicket(1, desk)
        assertTrue(repo.saveLast(null, 0, layout()))
        assertFalse(repo.saveDraft(null, 0, layout(2), beforeExit))
        val beforeClear = repo.draftTicket(0, desk)
        assertTrue(repo.clear(null, 0, desk))
        assertFalse(repo.saveDraft(null, 0, layout(3), beforeClear))
        val beforeChange = repo.draftTicket(0, desk)
        assertTrue(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.POSITION))
        assertTrue(repo.setPolicy(null, 0, desk, WorkspaceMemoryPolicy.CONTINUE))
        assertFalse(repo.saveDraft(null, 0, layout(4), beforeChange))
        assertTrue(repo.stateFlow.value.entry(0, desk).cleared)
        assertNull(repo.stateFlow.value.entry(0, desk).draft)
        assertTrue(repo.saveDraft(null, 1, layout(1), other))
    }

    @Test fun legacyEmptyMixedOrInvalidIdentityCannotOptIntoAnotherModeOrUser() {
        val raw = """{"version":1,"presets":[
            {"id":"a","windows":[{"pkg":"app.first"}]},
            {"id":"a","windows":[{"pkg":"app.duplicate"}]},
            {"id":"b","windows":[]},
            {"id":"c","windows":[{"pkg":"app.one"},{"pkg":"app.invalid","userId":-1}]},
            {"id":"d","windows":[{"pkg":"app.invalid","instanceSlot":10000}]},
            {"id":"e","windows":[{"pkg":"app.invalid","min":"true"}]}]}"""
        val old = TaskLayoutPresetCodec.fromJson(raw)
        assertEquals("app.first", old.single().windows.single().pkg)
        assertTrue(TaskLayoutPresetCodec.fromJson(raw.dropLast(1)).isEmpty())
        val slot = WorkspaceProfileConfig(2, "Phone", autoRestoreLayout = true, savedLayout = layout().windows)
        val memory = WorkspaceMemoryState.legacy(listOf(slot), old)
        assertEquals(WorkspaceMemoryPolicy.POSITION, memory.entry(2, stage).policy)
        assertEquals(WorkspaceMemoryPolicy.CONTINUE, memory.entry(2, desk).policy)
        assertNull(layout(mode = stage).copy(windows = layout().windows).checked())
        assertNull(layout().copy(stage = layout(mode = stage).stage).checked())
    }

    @Test fun settleOnlyTheExactOwnedDraftAndNeverPromoteAnotherModesDraft() = isolated { dir, repo ->
        val old = layout(1, multi)
        val newest = layout(2, multi)
        assertTrue(repo.setPolicy(null, 2, multi, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.saveDraft(null, 2, old))
        assertTrue(repo.saveDraft(null, 2, newest))
        assertFalse(repo.settleDraft(null, 2, multi, old, true))
        assertFalse(repo.settleDraft(null, 2, stage, newest, false))
        assertEquals(newest, repo.stateFlow.value.entry(2, multi).draft)
        assertTrue(repo.settleDraft(null, 2, multi, newest, true))
        assertFalse(repo.settleDraft(null, 2, multi, newest, true))
        assertTrue(repo.saveDraft(null, 2, old))
        assertTrue(repo.settleDraft(null, 2, multi, old, false))
        assertEquals(newest, WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value.automatic(2, multi))
        assertTrue(repo.clear(null, 2, multi))
        assertFalse(repo.settleDraft(null, 2, multi, newest, true))
    }

    @Test fun explicitSaveAcrossModesPreservesPositionOrTemplateAndResetsTombstone() = isolated { dir, repo ->
        WorkspaceLaunchMode.entries.forEach { mode ->
            val manual = layout(0, mode)
            val chosen = layout(1, mode)
            assertTrue(repo.clear(null, 0, mode))
            assertTrue(repo.saveExplicit(null, 0, manual, null))
            val item = requireNotNull(repo.saveTemplate(null, 1, chosen, "Study"))
            assertTrue(repo.setPolicy(null, 1, mode, WorkspaceMemoryPolicy.TEMPLATE, item.id))
            assertTrue(repo.skipOnce(null, 1, mode, null))
            assertTrue(repo.saveExplicit(null, 1, manual, null))
            val cold = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value
            assertEquals(manual, cold.entry(0, mode).snapshot)
            assertFalse(cold.entry(0, mode).cleared)
            assertEquals(WorkspaceMemoryPolicy.POSITION, cold.entry(0, mode).policy)
            assertNull(cold.automatic(0, mode))
            assertEquals(manual, cold.entry(1, mode).snapshot)
            assertEquals(item.id, cold.entry(1, mode).templateId)
            assertEquals(chosen, cold.automatic(1, mode))
        }
    }

    @Test fun explicitSaveAndSkipNeverEraseAnUnrelatedDraft() = isolated { dir, repo ->
        val old = layout(0, multi)
        val newer = layout(1, multi)
        val manual = layout(2, multi)
        assertTrue(repo.setPolicy(null, 3, multi, WorkspaceMemoryPolicy.CONTINUE))
        assertTrue(repo.saveDraft(null, 3, newer))
        assertFalse(repo.saveExplicit(null, 3, manual, null))
        assertFalse(repo.saveExplicit(null, 3, manual, old))
        assertTrue(repo.skipOnce(null, 3, multi, null))
        assertTrue(repo.skipOnce(null, 3, multi, old))
        val persisted = WorkspaceMemoryRepository(WorkspaceMemoryFile(dir)).stateFlow.value.entry(3, multi)
        assertTrue(persisted.skipOnce)
        assertEquals(newer, persisted.draft)
        assertTrue(repo.saveExplicit(null, 3, manual, newer))
        assertNull(repo.stateFlow.value.entry(3, multi).draft)
        assertEquals(manual, repo.stateFlow.value.automatic(3, multi))
        assertTrue(repo.saveDraft(null, 3, newer))
        assertTrue(repo.skipOnce(null, 3, multi, newer))
        assertNull(repo.stateFlow.value.entry(3, multi).draft)
        assertNull(repo.stateFlow.value.automatic(3, multi))
    }

    @Test fun manualRequestIsOnceOnlyCannotCrossRendererOrOpenFromInactiveHost() {
        val actions = WorkspaceMemoryActions
        assertFalse(actions.request(0, layout()))
        actions.publish(0, 87L, null)
        try {
            assertFalse(actions.request(1, layout()))
            assertFalse(actions.request(0, layout(), 86L))
            assertTrue(actions.request(0, layout()))
            val pending = requireNotNull(actions.requests.value)
            assertFalse(actions.request(0, layout()))
            assertTrue(actions.consume(pending.id))
            assertFalse(actions.consume(pending.id))
            assertTrue(actions.request(0, layout()))
            actions.publish(1, 88L, layout(1))
            assertFalse(actions.live.value!!.protectedDraft)
            actions.publish(1, 88L, layout(1), protectedDraft = true)
            assertTrue(actions.live.value!!.protectedDraft)
            assertNull(actions.requests.value)
            actions.release(87L)
            assertEquals(88L, actions.live.value?.generation)
        } finally { actions.release(88L); actions.release(87L) }
    }
}
