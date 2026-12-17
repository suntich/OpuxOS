package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class StageFirstFrameTest {
    private val portrait = WindowRect(0, 352, 1440, 3020)
    private val landscape = WindowRect(208, 70, 1900, 1100)

    @Test fun coldLaunchAndAddedCompanionsAlreadyUseTheFinalSortedPlan() {
        for (area in listOf(portrait, landscape)) {
            assertEquals(area, StageLaunchPolicy.firstFrame(emptyList(), area, 12, null, null))
            for (count in 1..5) {
                val members = (1..count).map { it * 4 }.reversed()
                val actual = StageWorkspaceLayout.planRemembered(members.sorted() + 29, area, 12, null)
                assertEquals(actual[29], StageLaunchPolicy.firstFrame(members, area, 12, null, null))
            }
        }
    }

    @Test fun explicitVacancyAndSavedLayoutsOverrideAutomaticTiling() {
        val anchor = WindowRect(0, 352, 1440, 1312)
        val saved = StageSavedLayout(portrait, mapOf(3 to anchor), 3, true)
        val vacancy = WindowRect(728, 1324, 1440, 3020)
        assertEquals(vacancy, StageLaunchPolicy.firstFrame(listOf(3), portrait, 12, saved, vacancy))
        val expected = StageWorkspaceLayout.planRemembered(listOf(3, 12), portrait, 12, saved)
        assertEquals(expected[12], StageLaunchPolicy.firstFrame(listOf(3), portrait, 12, saved, null))
    }

    @Test fun directOpenRespectsActiveGroupAndCapacity() {
        val empty = StageTaskGroups.start("Empty", emptySet())
        assertEquals(empty.activeId, StageLaunchPolicy.directTarget(empty))
        val active = StageTaskGroups.start("Group", setOf(7))
        assertEquals(StageTaskGroups.NEW_GROUP_TARGET, StageLaunchPolicy.directTarget(active))
        val full = StageTaskGroups.startDesktop((1..16).toList(), 1, setOf(1)) { it.toString() }
        assertEquals(full.activeId, StageLaunchPolicy.directTarget(full))
    }

    @Test fun selectedHotWindowFitsBeforeFocusWithoutWakingOtherManuallyHiddenWindows() {
        val change = StageTransition(setOf(10), setOf(2))
        val members = setOf(1, 2, 3, 4)
        val visible = setOf(1, 10)
        val result = StageLaunchPolicy.selectForRestore(change, members, members + 10, visible, 3, true)
        assertEquals(setOf(2, 3), result.restore)
        assertEquals(change, StageLaunchPolicy.selectForRestore(change, members, members, visible, 99, true))
        assertEquals(change, StageLaunchPolicy.selectForRestore(change, members, members, visible, null, false))
    }

    @Test fun matchingBoundsAloneNeverGrantStageOwnershipOrReleaseAStalePreview() {
        val ordinary = CompositorWindow(4, "sample", "", "", BridgeProtocol.WinState.LIVE,
            BridgeProtocol.Presentation.FLOATING, portrait, 1440, 2540, 390, 12, 33, 2, true, 0, false)
        val stage = ordinary.copy(stageFrame = true)
        assertFalse(StageLaunchPolicy.fitted(ordinary, portrait))
        assertFalse(StageLaunchPolicy.fitted(stage.copy(multitaskFrame = true), portrait))
        assertFalse(StageSwitchMotionPolicy.atTarget(stage.copy(stageParked = true), portrait))
        assertFalse(StageSwitchMotionPolicy.atTarget(stage, landscape))
        assertTrue(StageSwitchMotionPolicy.atTarget(stage, portrait))
        assertEquals(portrait.copy(top = 478), StageSwitchMotionPolicy.contentRect(portrait, 126))
    }
}
