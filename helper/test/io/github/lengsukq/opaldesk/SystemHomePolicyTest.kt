package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import io.github.lengsukq.opaldesk.search.ConsoleSearchCatalog
import io.github.lengsukq.opaldesk.search.OpalSpotlightEngine
import io.github.lengsukq.opaldesk.ui.ConsoleSectionKeys
import io.github.lengsukq.opaldesk.ui.ConsoleSettingsPage
import org.junit.Assert.*
import org.junit.Test

class SystemHomePolicyTest {
    private fun route(allowed: Boolean = true, pending: Boolean = false, stopping: Boolean = false,
        ready: Boolean = true, phase: DesktopSessionPhase = DesktopSessionPhase.IDLE,
        canResume: Boolean = false, auto: Boolean = true, elapsed: Long = 15_000L) =
        SystemHomePolicy.decide(allowed, pending, stopping, ready, phase, canResume, auto, elapsed)

    @Test fun homeConditionsAreAllRequired() {
        for (bits in 0..31) {
            val result = SystemHomePolicy.shouldAutoEnter(
                isHomeIntent = bits and 1 != 0,
                isRestore = bits and 2 == 0,
                isDefaultHome = bits and 4 != 0,
                onDeviceScreen = bits and 8 != 0,
                choice = SystemHomeChoice(bits and 16 != 0),
            )
            assertEquals(bits == 31, result)
        }
    }

    @Test fun choiceIsOptInAndSupportsEveryModeWithoutOverwritingTheSlot() {
        assertFalse(SystemHomeChoice().automatic)
        assertFalse(SystemHomeChoice.parse(true, "not-a-mode").automatic)
        val slot = WorkspaceLaunchMode.STAGE
        for (mode in WorkspaceLaunchMode.entries + null) {
            val choice = SystemHomeChoice.parse(true, mode?.name)
            assertTrue(choice.automatic)
            assertEquals(mode ?: slot, WorkspaceLaunchMode.forRenderer(choice.overrideMode, slot, null, false))
        }
        assertEquals(SystemHomeAction.START, route())
    }

    @Test fun unavailableEngineAndStopNeverTriggerAnAutomaticBootstrap() {
        assertEquals(SystemHomeAction.ACTIVATE, route(ready = false))
        assertEquals(SystemHomeAction.ACTIVATE, route(stopping = true))
        assertEquals(SystemHomeAction.ACTIVATE, route(ready = false, canResume = true))
    }

    @Test fun transientDesktopPairingAndCastOwnersAlwaysWin() {
        for (phase in DesktopSessionPhase.entries - DesktopSessionPhase.IDLE) {
            assertEquals(SystemHomeAction.BUSY, route(phase = phase))
        }
        assertEquals(SystemHomeAction.BUSY, route(pending = true, canResume = true))
        for (owner in DesktopSessionMode.entries - setOf(DesktopSessionMode.LOCAL, DesktopSessionMode.IDLE)) {
            assertEquals(SystemHomeAction.BUSY, route(allowed = DesktopSessionPolicy.canEnterLocal(owner)))
        }
    }

    @Test fun warmDesktopResumesWithoutRestartAndImmediateCrashCannotLoop() {
        assertEquals(SystemHomeAction.RESUME, route(phase = DesktopSessionPhase.ACTIVE, canResume = true, elapsed = 0))
        assertEquals(SystemHomeAction.SHOW_APPS, route(elapsed = 200))
        assertEquals(SystemHomeAction.START, route(auto = false, elapsed = 200))
        assertEquals(SystemHomeAction.START, route(elapsed = -5))
    }

    @Test fun spotlightFindsTheIndependentlyAddressableSectionInBothLanguages() {
        for (query in listOf("默认桌面", "launcher")) {
            val result = OpalSpotlightEngine.search(ConsoleSearchCatalog.buildSectionItems(), query).first().item
            assertEquals(ConsoleSectionKeys.SYSTEM_HOME, result.sectionKey)
            assertEquals(2, result.tabIndex)
            assertEquals(ConsoleSettingsPage.DESKTOP, ConsoleSettingsPage.forSection(requireNotNull(result.sectionKey)))
        }
    }
}
