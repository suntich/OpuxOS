package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.CustomResolutionSpec
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.ProfileStoreState
import io.github.lengsukq.opaldesk.prefs.SavedAppWindowBounds
import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileConfigStoreTest {

    @Test fun legacyAbsoluteDpiAndTaggedPercentageRemainDistinctAcrossSlotReloads() {
        val legacyJson = """
            {"version":4,"activeProfileId":1,"profiles":[
                {"id":0,"appCustomDpis":{"test.notes":240}},
                {"id":1,"appCustomDpis":{"test.notes":1100,"test.map":275,"test.auto":0,"test.bad":999}}
            ]}
        """.trimIndent()
        val migrated = requireNotNull(ProfileConfigStore.fromJson(legacyJson))
        val reloaded = requireNotNull(ProfileConfigStore.fromJson(ProfileConfigStore.toJson(migrated)))
        val fixed = reloaded.slots[0].appCustomDpis.getValue("test.notes")
        val adaptive = reloaded.activeSavedSlot.appCustomDpis.getValue("test.notes")
        assertEquals("240 DPI", ProfileConfigStore.appDisplayPreferenceLabel(fixed))
        assertEquals("100%", ProfileConfigStore.appDisplayPreferenceLabel(adaptive))
        assertEquals(100, ProfileConfigStore.appScalePercent(fixed, 240))
        assertEquals(100, ProfileConfigStore.appScalePercent(adaptive, 240))
        assertEquals(60, ProfileConfigStore.appScalePercent(fixed, 400))
        assertEquals(100, ProfileConfigStore.appScalePercent(adaptive, 400))
        assertEquals(setOf("test.notes=1100", "test.map=275"), reloaded.workingConfig.formatAppDpisForDaemon().lines().toSet())
    }


    @Test fun startupModeRoundTripsBySlotAndMigratesOldStagePreference() {
        val slots = ProfileConfigStore.defaultSlots().mapIndexed { index, slot ->
            slot.copy(startupMode = WorkspaceLaunchMode.entries[index % 3])
        }
        val parsed = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(
            ProfileStoreState(activeSlotId = 2, slots = slots, workingConfig = slots[2])
        ))!!
        assertEquals(slots.map { it.startupMode }, parsed.slots.map { it.startupMode })
        assertEquals(WorkspaceLaunchMode.MULTITASK, parsed.workingConfig.startupMode)
        val legacy = ProfileConfigStore.fromJson("""{"version":4,"activeProfileId":0,"profiles":[{"id":0,"stageWorkspace":{"enabled":true,"groups":[]}}]}""")!!
        assertEquals(WorkspaceLaunchMode.STAGE, legacy.activeSavedSlot.startupMode)
        assertEquals(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.fromSaved("unknown", true))
        assertEquals(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.fromSaved(null, false))
    }

    @Test fun oneShotModeOverridesSlotWithoutChangingSavedPreference() {
        assertEquals(WorkspaceLaunchMode.MULTITASK, WorkspaceLaunchMode.resolve(WorkspaceLaunchMode.MULTITASK, WorkspaceLaunchMode.STAGE, false))
        assertEquals(WorkspaceLaunchMode.STAGE, WorkspaceLaunchMode.resolve(null, WorkspaceLaunchMode.STAGE, false))
        assertEquals(WorkspaceLaunchMode.STAGE, WorkspaceLaunchMode.resolve(null, WorkspaceLaunchMode.DESKTOP, true))
        assertEquals(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.resolve(WorkspaceLaunchMode.DESKTOP, WorkspaceLaunchMode.MULTITASK, true))
        assertEquals(null, WorkspaceLaunchMode.parse("unrecognized"))
    }

    @Test fun updatingStartupModeDoesNotCommitOtherUnsavedChangesOrOtherSlots() {
        val original = ProfileConfigStore.stateFlow.value
        try {
            ProfileConfigStore.loadSlot(null, 0)
            val oldSavedFps = ProfileConfigStore.stateFlow.value.activeSavedSlot.targetFps
            val changedFps = if (oldSavedFps == 90) 60 else 90
            ProfileConfigStore.updateWorkingConfig { it.copy(targetFps = changedFps) }
            ProfileConfigStore.persistSlotStartupMode(null, 0, WorkspaceLaunchMode.MULTITASK)
            ProfileConfigStore.persistSlotStartupMode(null, 1, WorkspaceLaunchMode.STAGE)
            val state = ProfileConfigStore.stateFlow.value
            assertEquals(WorkspaceLaunchMode.MULTITASK, state.workingConfig.startupMode)
            assertEquals(changedFps, state.workingConfig.targetFps)
            assertEquals(oldSavedFps, state.activeSavedSlot.targetFps)
            assertEquals(WorkspaceLaunchMode.STAGE, state.slots[1].startupMode)
            assertTrue(state.hasUnsavedChanges)
            ProfileConfigStore.loadSlot(null, 1)
            assertEquals(WorkspaceLaunchMode.STAGE, ProfileConfigStore.workingConfig.startupMode)
        } finally {
            original.slots.forEach { slot -> ProfileConfigStore.persistSlotStartupMode(null, slot.id, slot.startupMode) }
            ProfileConfigStore.loadSlot(null, original.activeSlotId)
        }
    }

    @Test
    fun windowMemoryAdjustmentFlagSurvivesSlotRoundTrip() {
        val slots = ProfileConfigStore.defaultSlots().toMutableList()
        slots[0] = slots[0].copy(appWindowBounds = mapOf(
            "com.example.default" to SavedAppWindowBounds(0.1f, 0.1f, 0.5f, 0.8f, userAdjusted = false),
            "com.example.map" to SavedAppWindowBounds(0.1f, 0.1f, 0.8f, 0.5f),
        ))
        val parsed = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(
            ProfileStoreState(activeSlotId = 0, slots = slots, workingConfig = slots[0])
        ))!!.activeSavedSlot
        assertFalse(parsed.appWindowBounds.getValue("com.example.default").userAdjusted)
        assertTrue(parsed.appWindowBounds.getValue("com.example.map").userAdjusted)
        assertTrue(parsed.formatAppBoundsForDaemon().contains("FLOATING,0"))
    }

    @Test
    fun relativeAppScaleSurvivesSlotSerializationWithoutBecomingAbsoluteDpi() {
        val scale = ProfileConfigStore.encodeAppScalePercent(125)
        val slots = ProfileConfigStore.defaultSlots().toMutableList()
        slots[0] = slots[0].copy(appCustomDpis = mapOf("com.example.app" to scale))
        val parsed = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(
            ProfileStoreState(activeSlotId = 0, slots = slots, workingConfig = slots[0])
        ))!!
        val saved = parsed.activeSavedSlot
        assertEquals(scale, saved.appCustomDpis["com.example.app"])
        assertEquals(125, ProfileConfigStore.appScalePercent(scale, 240))
        assertEquals(125, ProfileConfigStore.appScalePercent(scale, 400))
        assertEquals("125%", ProfileConfigStore.appDisplayPreferenceLabel(scale))
        assertTrue(saved.formatAppDpisForDaemon().contains("com.example.app=$scale"))
    }

    @Test
    fun fiveSlotsRoundTripJsonPreservingCustomDpiBoundsAndSavedLayout() {
        val base = ProfileConfigStore.defaultSlots().toMutableList()
        assertEquals(5, base.size)

        base[2] = WorkspaceProfileConfig(
            id = 2,
            name = "投屏 MacBook",
            globalCustomDpi = 220,
            windowDpiScalePct = 100,
            targetFps = 120,
            maxVdCount = 8,
            inputBackendMode = BridgeProtocol.InputBackend.UHID,
            keepLayoutOnExit = true,
            autoRestoreLayout = true,
            autoCustomResolutionEnabled = true,
            customResolution = CustomResolutionSpec(2880, 1800, 120, "Mac 16:10"),
            externalNative1To1 = false,
            appCustomDpis = mapOf("com.tencent.mm" to 320, "tv.danmaku.bili" to 260),
            appWindowBounds = mapOf(
                "com.tencent.mm" to SavedAppWindowBounds(0.10f, 0.12f, 0.45f, 0.88f, BridgeProtocol.Presentation.FLOATING),
            ),
            savedLayout = listOf(
                SavedLayoutWindow(
                    pkg = "com.tencent.mm",
                    activityClass = "com.tencent.mm.ui.LauncherUI",
                    leftRatio = 0.05f,
                    topRatio = 0.10f,
                    rightRatio = 0.35f,
                    bottomRatio = 0.90f,
                    presentation = BridgeProtocol.Presentation.FLOATING,
                    minimized = false,
                    zOrder = 2,
                ),
            ),
        )

        val state = ProfileStoreState(activeSlotId = 2, slots = base, workingConfig = base[2])
        val json = ProfileConfigStore.toJson(state)
        val parsed = ProfileConfigStore.fromJson(json)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.activeSlotId)
        assertEquals(5, parsed.slots.size)
        assertFalse(parsed.hasUnsavedChanges)

        val p2 = parsed.activeSavedSlot
        assertEquals("投屏 MacBook", p2.name)
        assertEquals(220, p2.globalCustomDpi)
        assertEquals(120, p2.targetFps)
        assertEquals(8, p2.maxVdCount)
        assertEquals(BridgeProtocol.InputBackend.UHID, p2.inputBackendMode)
        assertTrue(p2.keepLayoutOnExit)
        assertTrue(p2.autoRestoreLayout)
        assertTrue(p2.autoCustomResolutionEnabled)
        assertEquals(CustomResolutionSpec(2880, 1800, 120, "Mac 16:10"), p2.customResolution)
        assertFalse(p2.externalNative1To1)
        assertEquals(320, p2.appCustomDpis["com.tencent.mm"])
        assertEquals(260, p2.appCustomDpis["tv.danmaku.bili"])
        assertEquals(1, p2.appWindowBounds.size)
        assertEquals(1, p2.savedLayout.size)
        assertEquals("com.tencent.mm", p2.savedLayout[0].pkg)

        val dpisPayload = p2.formatAppDpisForDaemon()
        assertTrue(dpisPayload.contains("com.tencent.mm=320"))
        assertTrue(dpisPayload.contains("tv.danmaku.bili=260"))
        val boundsPayload = p2.formatAppBoundsForDaemon()
        assertTrue(boundsPayload.contains("com.tencent.mm=0.1000,0.1200,0.4500,0.8800,FLOATING"))
    }

    @Test
    fun workingChangesDoNotOverwriteSavedSlotUntilExplicitSaveOnExit() {
        ProfileConfigStore.loadSlot(null, 0)
        val beforeSlot1 = ProfileConfigStore.stateFlow.value.slots[1]
        assertEquals(0, beforeSlot1.globalCustomDpi)

        ProfileConfigStore.setWorkingGlobalCustomDpi(280)
        ProfileConfigStore.setWorkingAppCustomDpi("com.tencent.mm", 340)
        assertTrue(ProfileConfigStore.stateFlow.value.hasUnsavedChanges)
        // Saved slot 0 and slot 1 remain untouched until user explicitly saves to a slot
        assertEquals(0, ProfileConfigStore.stateFlow.value.slots[0].globalCustomDpi)
        assertEquals(0, ProfileConfigStore.stateFlow.value.slots[1].globalCustomDpi)

        // User chooses slot 1 on exit -> commits working config into slot 1
        val saved = ProfileConfigStore.saveWorkingToSlot(null, targetSlotId = 1, scene = null, saveCurrentLayout = false)
        assertEquals(1, saved.id)
        assertEquals(280, ProfileConfigStore.stateFlow.value.slots[1].globalCustomDpi)
        assertEquals(340, ProfileConfigStore.stateFlow.value.slots[1].appCustomDpis["com.tencent.mm"])
        assertFalse(ProfileConfigStore.stateFlow.value.hasUnsavedChanges)
    }

    @Test
    fun clampDpiOrAutoRejectsOutOfRangeValuesCleanly() {
        assertEquals(0, ProfileConfigStore.clampDpiOrAuto(0))
        assertEquals(0, ProfileConfigStore.clampDpiOrAuto(-50))
        assertEquals(120, ProfileConfigStore.clampDpiOrAuto(80))
        assertEquals(560, ProfileConfigStore.clampDpiOrAuto(900))
        assertEquals(280, ProfileConfigStore.clampDpiOrAuto(280))
    }

    @Test
    fun autoMatchesDisplayTargetAndRemembersSlotBindingOnExitSave() {
        val local = ProfileConfigStore.resolveDisplayTarget(isExternalMonitor = false, remoteConnected = false)
        assertEquals("local", local.key)
        assertEquals(0, local.defaultSlotId)

        val ext = ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = true,
            remoteConnected = false,
            externalDisplayName = "DELL U2723QE",
            externalWidth = 2560,
            externalHeight = 1440,
        )
        assertEquals("ext:dell u2723qe@2560x1440", ext.key)
        assertEquals(1, ext.defaultSlotId)

        val mac = ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = false,
            remoteConnected = true,
            remotePeerName = "MacBook Pro",
        )
        assertEquals("cast:macbook pro", mac.key)
        assertEquals(2, mac.defaultSlotId)

        val tablet = ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = false,
            remoteConnected = true,
            remotePeerName = "Xiaomi Pad 6",
        )
        assertEquals("cast:xiaomi pad 6", tablet.key)
        assertEquals(3, tablet.defaultSlotId)

        // Saving Mac session into slot 4 binds "cast:macbook pro" exclusively to slot 4
        ProfileConfigStore.saveWorkingToSlot(null, targetSlotId = 4, bindTargetKey = mac.key)
        assertEquals(4, ProfileConfigStore.resolveSlotIdForTarget(mac))

        // Re-saving same Mac into slot 2 moves the binding cleanly to slot 2
        ProfileConfigStore.saveWorkingToSlot(null, targetSlotId = 2, bindTargetKey = mac.key)
        assertEquals(2, ProfileConfigStore.resolveSlotIdForTarget(mac))
        assertFalse(ProfileConfigStore.stateFlow.value.slots[4].boundTargets.contains(mac.key))
    }

    @Test
    fun displayPreferencesFollowSlotLoadsAndAutoMatch() {
        val original = ProfileConfigStore.stateFlow.value
        try {
            ProfileConfigStore.setAutoMatchTargetSlot(null, true)
            ProfileConfigStore.loadSlot(null, 0)

            AppPrefs.setExternalUiScale(null, 1.0f)
            ProfileConfigStore.persistSlotDisplayPreferences(null) { it.copy(autoBlackout = true, pseudoBlackout = true, audioBitrate = 128_000, trackpadSensitivity = 2f, windowSupersampleMode = 2) }
            assertEquals(1.0f, AppPrefs.externalUiScaleFlow.value, 0.001f)
            assertFalse(ProfileConfigStore.stateFlow.value.hasUnsavedChanges)

            ProfileConfigStore.loadSlot(null, 1)
            AppPrefs.setExternalUiScale(null, 1.75f)
            ProfileConfigStore.persistSlotDisplayPreferences(null) { it.copy(autoBlackout = false, pseudoBlackout = false, audioBitrate = 320_000, trackpadSensitivity = 0.8f, windowSupersampleMode = 1) }

            val macTarget = ProfileConfigStore.resolveDisplayTarget(
                isExternalMonitor = false,
                remoteConnected = true,
                remotePeerName = "MacBook Pro",
            )
            ProfileConfigStore.autoSelectSlotForTarget(null, macTarget)
            val selected = ProfileConfigStore.workingConfig
            assertEquals(selected.displayPreferences.desktopUiScale, AppPrefs.externalUiScaleFlow.value, 0.001f)
            ProfileConfigStore.loadSlot(null, 0)
            assertEquals(1.0f, AppPrefs.externalUiScaleFlow.value, 0.001f)
            assertEquals(2f, AppPrefs.trackpadSensitivityFlow.value, 0.001f)
            assertTrue(AppPrefs.autoBlackoutOnCastFlow.value)
            assertEquals(128_000, ProfileConfigStore.workingConfig.displayPreferences.audioBitrate)
            assertTrue(ProfileConfigStore.workingConfig.displayPreferences.pseudoBlackout)
            assertEquals(2, ProfileConfigStore.workingConfig.displayPreferences.windowSupersampleMode)
            ProfileConfigStore.loadSlot(null, 1)
            assertEquals(1.75f, AppPrefs.externalUiScaleFlow.value, 0.001f)
            assertFalse(AppPrefs.autoBlackoutOnCastFlow.value)
            assertEquals(320_000, ProfileConfigStore.workingConfig.displayPreferences.audioBitrate)
            assertEquals(1, ProfileConfigStore.workingConfig.displayPreferences.windowSupersampleMode)
        } finally {
            original.slots.forEach { slot ->
                ProfileConfigStore.loadSlot(null, slot.id)
                ProfileConfigStore.persistSlotDisplayPreferences(null) { slot.displayPreferences }
            }
            ProfileConfigStore.loadSlot(null, original.activeSlotId)
            ProfileConfigStore.setAutoMatchTargetSlot(null, original.autoMatchTargetSlot)
        }
    }

    @Test
    fun legacyDisplayPreferencesMigrateAndRoundTripIndependently() {
        val legacy = io.github.lengsukq.opaldesk.prefs.SlotDisplayPreferences(desktopUiScale = 2f, autoBlackout = true, pseudoBlackout = true, audioBitrate = 320_000, trackpadSensitivity = 2.5f)
        val old = io.github.lengsukq.opaldesk.prefs.ProfileConfigCodec.fromJson("""{"version":3,"activeProfileId":1,"profiles":[{"id":1,"targetFps":90}]}""", legacy)!!
        assertTrue(old.slots.all { it.displayPreferences == legacy })
        assertEquals(90, old.workingConfig.targetFps)
        val modified = old.slots.map { if (it.id == 1) it.copy(displayPreferences = legacy.copy(windowSupersampleMode = 2, desktopUiScale = 1f)) else it }
        val restored = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(old.copy(slots = modified, workingConfig = modified[1])))!!
        assertEquals(modified.map { it.displayPreferences }, restored.slots.map { it.displayPreferences })
        assertEquals(1f, restored.workingConfig.displayPreferences.desktopUiScale, 0.001f)
    }

    @Test
    fun persistWorkingDisplayPrefsSurvivesActiveSlotReloadWithoutResettingFpsToZero() {
        ProfileConfigStore.loadSlot(null, 0)
        ProfileConfigStore.persistWorkingDisplayPrefs(ctx = null, targetFps = 120, windowDpiScalePct = 115)

        assertEquals(120, ProfileConfigStore.workingConfig.targetFps)
        assertEquals(115, ProfileConfigStore.workingConfig.windowDpiScalePct)
        assertEquals(120, ProfileConfigStore.stateFlow.value.activeSavedSlot.targetFps)
        assertEquals(115, ProfileConfigStore.stateFlow.value.activeSavedSlot.windowDpiScalePct)

        // Simulating Helper restart / re-hydration from serialized JSON preserves 120Hz instead of reverting to 0
        val roundTripped = ProfileConfigStore.fromJson(ProfileConfigStore.toJson(ProfileConfigStore.stateFlow.value))
        assertNotNull(roundTripped)
        assertEquals(120, roundTripped!!.activeSavedSlot.targetFps)
        assertEquals(115, roundTripped.activeSavedSlot.windowDpiScalePct)
    }

    @Test
    fun perSlotResolutionPersistsIndependentlyWithoutClobberingOtherSlotsOrLocalSlot() {
        ProfileConfigStore.persistSlotResolutionConfig(
            ctx = null,
            slotId = 1,
            customResolution = CustomResolutionSpec(1920, 1080, 60, "1080p"),
            autoCustomResolutionEnabled = true,
            externalNative1To1 = false,
        )
        ProfileConfigStore.persistSlotResolutionConfig(
            ctx = null,
            slotId = 2,
            customResolution = CustomResolutionSpec(2880, 1800, 120, "Mac 16:10"),
            autoCustomResolutionEnabled = true,
            externalNative1To1 = false,
        )
        ProfileConfigStore.persistSlotResolutionConfig(
            ctx = null,
            slotId = 3,
            customResolution = CustomResolutionSpec(2560, 1600, 60),
            autoCustomResolutionEnabled = false,
            externalNative1To1 = true,
        )
        // Attempt to override Slot 0 (Local DeX) must be ignored cleanly
        val slot0 = ProfileConfigStore.persistSlotResolutionConfig(
            ctx = null,
            slotId = 0,
            customResolution = CustomResolutionSpec(1280, 720, 60),
            autoCustomResolutionEnabled = true,
            externalNative1To1 = true,
        )
        assertFalse(slot0.autoCustomResolutionEnabled)
        assertFalse(slot0.externalNative1To1)
        assertEquals(null, slot0.customResolution)

        ProfileConfigStore.setAutoMatchTargetSlot(null, true)
        val extTarget = ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = true,
            remoteConnected = false,
            externalDisplayName = "Portable 1080",
            externalNativeWidth = 1920,
            externalNativeHeight = 1080,
        )
        val (matchedExt, _) = ProfileConfigStore.autoSelectSlotForTarget(null, extTarget)
        assertEquals(1, matchedExt.id)
        assertTrue(matchedExt.autoCustomResolutionEnabled)
        assertEquals(1920, matchedExt.customResolution?.width)
        assertEquals(1080, matchedExt.customResolution?.height)

        val macTarget = ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = false,
            remoteConnected = true,
            remotePeerName = "MacBook Pro",
        )
        val (matchedMac, _) = ProfileConfigStore.autoSelectSlotForTarget(null, macTarget)
        assertEquals(2, matchedMac.id)
        assertEquals(2880, matchedMac.customResolution?.width)
        assertEquals(120, matchedMac.customResolution?.fps)

        // Resetting Slot 1 keeps Slot 2 untouched
        val resetExt = ProfileConfigStore.resetSlotResolutionToAuto(null, slotId = 1)
        assertFalse(resetExt.autoCustomResolutionEnabled)
        assertFalse(resetExt.externalNative1To1)
        assertEquals(2880, ProfileConfigStore.stateFlow.value.slots[2].customResolution?.width)
        assertTrue(ProfileConfigStore.stateFlow.value.slots[2].autoCustomResolutionEnabled)
    }

    @Test
    fun canonicalNativeMonitorTargetUsesExactBinding() {
        val stableTarget = ProfileConfigStore.resolveDisplayTarget(
            isExternalMonitor = true,
            remoteConnected = false,
            externalDisplayName = "DELL U2723QE",
            externalWidth = 1920,
            externalHeight = 1080,
            externalNativeWidth = 3840,
            externalNativeHeight = 2160,
        )
        assertEquals("ext:dell u2723qe@3840x2160", stableTarget.key)

        val slots = ProfileConfigStore.defaultSlots().toMutableList()
        slots[4] = slots[4].copy(boundTargets = listOf(stableTarget.key))
        assertEquals(4, ProfileConfigStore.resolveSlotIdForTarget(stableTarget, ProfileStoreState(slots = slots)))
        slots[4] = slots[4].copy(boundTargets = listOf("ext:dell u2723qe@1920x1080"))
        assertEquals(stableTarget.defaultSlotId, ProfileConfigStore.resolveSlotIdForTarget(stableTarget, ProfileStoreState(slots = slots)))
    }
}
