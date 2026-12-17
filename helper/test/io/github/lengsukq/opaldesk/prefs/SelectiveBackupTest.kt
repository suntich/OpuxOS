package io.github.lengsukq.opaldesk.prefs

import io.github.lengsukq.opaldesk.prefs.BackupType.*
import org.junit.Assert.*
import org.junit.Test

class SelectiveBackupTest {
    private val empty = BackupState(ProfileStoreState(), WorkspaceMemoryState(), emptyMap())
    private val notes = SavedLayoutWindow("org.test.notes", activityClass = ".PrivateActivity")
    private val desk = WorkspaceLaunchMode.DESKTOP
    private val stage = WorkspaceLaunchMode.STAGE
    private val multi = WorkspaceLaunchMode.MULTITASK
    private val stageData = SavedStageWorkspace(
        config = StageModeConfig(railPosition = StageRailPosition.LEFT, railDensity = StageRailDensity.ICONS),
        groups = listOf(SavedStageGroup(4, "Research", listOf(notes))), activeGroupId = 4,
    )

    private fun slot(id: Int) = WorkspaceProfileConfig(
        id, "Studio $id", globalCustomDpi = 240 + id, windowDpiScalePct = 135, targetFps = 90,
        displayPreferences = SlotDisplayPreferences(1.5f, 2, autoBlackout = true, audioBitrate = 320000),
        boundTargets = listOf("PRIVATE-PEER"), startupMode = multi, autoRestoreLayout = true,
        appCustomDpis = mapOf("org.test.notes" to 230, "com.private.app#u999" to 370),
        appTopCropDps = mapOf("org.test.notes" to 32),
        appWindowBounds = mapOf("org.test.notes#w1" to SavedAppWindowBounds(.2f, .1f, .5f, .7f)),
        savedLayout = listOf(notes), stageWorkspace = stageData,
        appearance = WorkspaceSlotAppearance(WindowChromeStyle.MINIMAL, wallpaper = WorkspaceWallpaper.GLACIER),
        multitaskLayouts = MultitaskLayoutBook(stackedPermille = 700)
            .save(null, "Dual", MultitaskGrid(2, 2, 2, 4))!!,
    )

    private fun layout(mode: WorkspaceLaunchMode) = when (mode) {
        WorkspaceLaunchMode.DESKTOP -> WorkspaceSnapshot(mode, listOf(notes), savedAtMs = 1)
        WorkspaceLaunchMode.STAGE -> WorkspaceSnapshot(mode, stage = stageData, savedAtMs = 2)
        WorkspaceLaunchMode.MULTITASK -> WorkspaceSnapshot(mode, listOf(notes), order = listOf(notes.pkg),
            preset = "STACKED", splitPermille = 635, savedAtMs = 3)
    }

    private fun populated(): BackupState {
        val slots = (0..4).map(::slot)
        val templates = listOf(SavedTaskLayoutPreset("layout_abc", "Template", 3, listOf(notes), 2, layout(multi)))
        var memory = WorkspaceMemoryState(templates = templates)
        for (i in 0..4) for (mode in WorkspaceLaunchMode.entries) {
            memory = memory.change(WorkspaceMemoryKey(i, mode)) {
                WorkspaceMemoryEntry(WorkspaceMemoryPolicy.CONTINUE, layout(mode))
            }
        }
        return BackupState(ProfileStoreState(slots = slots, workingConfig = slots.first()), memory, emptyMap())
    }

    private fun roundtrip(document: BackupDocument) =
        BackupFormat.read(BackupFormat.encode(document).inputStream())

    private fun rejects(block: () -> Unit) {
        assertTrue("Must reject untrusted input", runCatching(block).isFailure)
    }

    @Test fun allFiveSlotsAndThreeLayoutsWithoutPrivateDataOrAutoLaunch() {
        val data = populated().export()
        val encoded = String(BackupFormat.encode(data))
        for (value in listOf("PRIVATE-PEER", ".PrivateActivity", "com.private", "#u999", "autoBlackout", "CONTINUE",
            "boundTargets", "autoRestoreLayout", "inputBackendMode", "draft")) {
            assertFalse(value, value in encoded)
        }
        val incoming = roundtrip(data)
        assertEquals(data, incoming)
        assertEquals(BackupType.entries.filter { it.perSlot }.toSet(), incoming.entries.keys.filter { it.slot == 4 }.map { it.type }.toSet())
        val next = empty.restore(incoming)
        for (i in 0..4) {
            val saved = next.profiles.slots[i]
            assertEquals(240 + i, saved.globalCustomDpi)
            assertEquals(320000, saved.displayPreferences.audioBitrate)
            assertFalse(saved.displayPreferences.autoBlackout)
            assertEquals(StageRailPosition.LEFT, saved.stageWorkspace!!.config.railPosition)
            assertEquals(1, saved.stageWorkspace.groups.size)
            assertEquals("", saved.stageWorkspace.groups.single().windows.single().activityClass)
            assertEquals("", saved.savedLayout.single().activityClass)
            assertEquals(700, saved.multitaskLayouts.stackedPermille)
            assertEquals(listOf("org.test.notes"), saved.appCustomDpis.keys.toList())
            assertEquals(1, saved.appWindowBounds.size)
            for (mode in WorkspaceLaunchMode.entries) {
                val restored = next.memory.entry(i, mode)
                assertNotNull(restored.snapshot)
                assertNull(next.memory.automatic(i, mode))
                assertTrue(restored.snapshot!!.members.all { it.activityClass.isEmpty() && it.userId == 0 })
            }
        }
        assertEquals(1, next.memory.templates.size)
        assertEquals(next, next.restore(incoming))
    }

    @Test fun selectionProtectsOtherSlotsCategoriesAndPrivateSettings() {
        val keys = setOf(BackupKey(DISPLAY, 4), BackupKey(APP_DPI, 4), BackupKey(STAGE_GROUPS, 2))
        val source = populated().export().selected(keys)
        val dest = empty.profiles.slots.toMutableList()
        dest[4] = dest[4].copy(name = "My profile", boundTargets = listOf("local:projector"),
            displayPreferences = SlotDisplayPreferences(pseudoBlackout = true), appCustomDpis = mapOf("org.local" to 270))
        val initial = empty.copy(profiles = empty.profiles.copy(slots = dest))
        val selected = roundtrip(source).selected(keys - BackupKey(STAGE_GROUPS, 2))
        val result = initial.restore(selected)
        assertEquals(empty.memory, result.memory)
        assertEquals(empty.profiles.slots.take(4), result.profiles.slots.take(4))
        val restored = result.profiles.slots[4]
        assertTrue(restored.displayPreferences.pseudoBlackout)
        assertEquals(244, restored.globalCustomDpi)
        assertEquals("My profile", restored.name)
        assertEquals(listOf("local:projector"), restored.boundTargets)
        assertEquals(mapOf("org.local" to 270, "org.test.notes" to 230), restored.appCustomDpis)
        rejects { source.selected(emptySet()) }
        rejects { source.selected(setOf(BackupKey(STARTUP, 0))) }
        rejects { BackupKey(DISPLAY, 5) }
    }

    @Test fun manualSavesAreIndependentOfRailAndLastLayoutAndRespectClearedState() {
        val source = populated()
        val key = WorkspaceMemoryKey(0, stage)
        val cleared = source.memory.change(key) { it.copy(snapshot = null, cleared = true) }
        assertFalse(BackupKey(SAVED_STAGE, 0) in source.copy(memory = cleared).export().entries)
        val manual = roundtrip(source.export().selected(setOf(BackupKey(SAVED_STAGE, 0))))
        val local = empty.copy(memory = cleared)
        val result = local.restore(manual)
        val stageConfig = result.profiles.activeSavedSlot.stageWorkspace!!
        assertEquals(StageModeConfig(), stageConfig.config)
        assertEquals(4, stageConfig.activeGroupId)
        assertFalse(result.memory.entry(0, stage).cleared)
        assertNull(result.memory.automatic(0, stage))
        val fields = manual.entries.values.single()
        rejects { roundtrip(BackupDocument(mapOf(BackupKey(SAVED_STAGE, 0) to fields + ("enabled" to true)))) }
    }

    @Test fun unrelatedActiveWorkingBoundsSurviveDisplayRestore() {
        val old = empty.profiles.workingConfig.copy(appWindowBounds = slot(0).appWindowBounds)
        val before = empty.copy(profiles = empty.profiles.copy(workingConfig = old))
        val result = before.restore(populated().export().selected(setOf(BackupKey(DISPLAY, 0))))
        assertEquals(old.appWindowBounds, result.profiles.workingConfig.appWindowBounds)
        assertTrue(result.profiles.activeSavedSlot.appWindowBounds.isEmpty())
        assertEquals(240, result.profiles.workingConfig.globalCustomDpi)
    }

    @Test fun refuseDraftAndUnsavedActiveStateButKeepUnrelatedSlotsAvailable() {
        val full = populated().export()
        val memory = empty.memory.change(WorkspaceMemoryKey(1, stage)) { it.copy(draft = layout(stage)) }
        val current = empty.copy(memory = memory, profiles = empty.profiles.copy(hasUnsavedChanges = true))
        rejects { current.restore(full.selected(setOf(BackupKey(STAGE_GROUPS, 1)))) }
        rejects { current.restore(full.selected(setOf(BackupKey(DISPLAY, 0)))) }
        val next = current.restore(full.selected(setOf(BackupKey(DISPLAY, 3))))
        assertTrue(next.profiles.hasUnsavedChanges)
        assertEquals(243, next.profiles.slots[3].globalCustomDpi)
        assertEquals(memory, next.memory)
    }

    @Test fun templateIdCollisionsNeverRetargetOrEvictExistingTemplates() {
        val template = populated().memory.templates.first()
        val original = template.copy(name = "Original")
        val dest = WorkspaceMemoryState(templates = listOf(original)).change(WorkspaceMemoryKey(1, multi)) {
            it.copy(policy = WorkspaceMemoryPolicy.TEMPLATE, templateId = original.id)
        }
        val doc = roundtrip(populated().export().selected(setOf(BackupKey(TEMPLATES))))
        val after = empty.copy(memory = dest).restore(doc)
        assertEquals(2, after.memory.templates.size)
        assertEquals(original, after.memory.templates.first())
        assertEquals(original.snapshot, after.memory.automatic(1, multi))
        assertEquals(after, after.restore(doc))
        val full = dest.withTemplates((1..TaskLayoutPresetCodec.MAX_PRESETS).map { original.copy(id = "layout_$it") })
        rejects { empty.copy(memory = full).restore(doc) }
    }

    @Test fun strictContainerAndUnknownKeysRejectedEvenWithRecomputedChecksum() {
        val doc = populated().export().selected(setOf(BackupKey(DISPLAY, 0)))
        val text = String(BackupFormat.encode(doc))
        for (bad in listOf(
            text.replace("240", "241"), text.replace("\"version\":1", "\"version\":2"),
            text.replace("\"version\":1", "\"version\":1,\"version\":1"),
            "$text{}", text.dropLast(1), "PK\u0003\u0004malicious.zip", "{\"x\":" + "[".repeat(99) + "0" + "]".repeat(99) + "}",
        )) rejects { BackupFormat.decode(bad.toByteArray()) }
        rejects { BackupFormat.read(ByteArray(BackupFormat.MAX_BYTES + 1).inputStream()) }
        rejects { BackupFormat.decode(byteArrayOf(0x80.toByte())) }
        val key = doc.entries.keys.single()
        val fields = doc.entries.getValue(key)
        for (bad in listOf("token" to "access", "boundTargets" to listOf("A"), "uri" to "content://private",
            "targetFps" to 240, "targetFps" to 90.0, "privateKey" to "x", "id" to 4,
            "inputBackendMode" to 2, "activityClass" to ".Stop", "desktopUiScale" to 7.0)) {
            rejects { roundtrip(BackupDocument(mapOf(key to fields + bad))) }
        }
        rejects { roundtrip(BackupDocument(mapOf(BackupKey(APPEARANCE, 0) to mapOf(
            "windowChromeStyle" to "STANDARD", "slotWallpaper" to "ONLINE", "slotOnlineWallpaper" to "../../files",
        )))) }
        rejects { roundtrip(BackupDocument(mapOf(BackupKey(APP_DPI, 0) to mapOf("appCustomDpis" to mapOf("org.app\nfoo=1" to 240))))) }
        rejects { roundtrip(BackupDocument(mapOf(BackupKey(STARTUP, 0) to mapOf("name" to "hi\u202e", "startupMode" to "STAGE")))) }
    }

    @Test fun workspacePayloadCannotOptInToAutoLaunchOrInvokeAnActivity() {
        val key = WorkspaceMemoryKey(0, desk)
        for (entry in listOf(
            WorkspaceMemoryEntry(snapshot = layout(desk)),
            WorkspaceMemoryEntry(WorkspaceMemoryPolicy.CONTINUE, layout(desk).copy(windows = listOf(notes.copy(activityClass = "")))),
            WorkspaceMemoryEntry(snapshot = layout(desk).copy(windows = listOf(notes.copy(userId = 999)))),
            WorkspaceMemoryEntry(draft = layout(desk)),
        )) {
            val fields = BackupFormat.parse(WorkspaceMemoryCodec.encode(WorkspaceMemoryState(mapOf(key to entry))))
            rejects { roundtrip(BackupDocument(mapOf(BackupKey(DESKTOP_LAYOUT, 0) to fields))) }
        }
    }

    @Test fun globalKeysAndTypesAreNotPassedThroughToPreferences() {
        fun document(type: BackupType, data: BackupFields) = BackupDocument(mapOf(BackupKey(type) to data))
        val safe = document(LANGUAGE, mapOf("tags" to "ja,zh-CN,en"))
        assertEquals(safe, roundtrip(safe))
        rejects { roundtrip(document(LANGUAGE, mapOf("tags" to "ja,ja"))) }
        rejects { roundtrip(document(LANGUAGE, mapOf("tags" to "en", "password" to "guest"))) }
        rejects { roundtrip(document(LANGUAGE, mapOf("tags" to "file:///config"))) }
        rejects { roundtrip(document(PINNED, mapOf(DisplayAndInputPrefs.KEY_DOCK_PINNED to "com.test#u999"))) }
        rejects { roundtrip(document(SHORTCUTS, mapOf(DisplayAndInputPrefs.KEY_DESKTOP_SHORTCUTS to "content://docs/1"))) }
        rejects { roundtrip(document(CAST_VIDEO, mapOf(CastAndCompanionPrefs.KEY_CAST_BITRATE_KBPS to -1))) }
        rejects { roundtrip(document(MOTION, mapOf("windowMotionSpeed" to 12, "floatingCloseShrink" to 1, "chromeGlass" to 90))) }
    }
}
