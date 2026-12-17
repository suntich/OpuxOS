package io.github.lengsukq.opaldesk.compositor

import android.os.Binder
import io.github.lengsukq.opaldesk.DesktopRenderGrant
import io.github.lengsukq.opaldesk.prefs.*
import io.github.lengsukq.opaldesk.protocol.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class WorkspaceExitSaveTest {
    private val desktop = WorkspaceLaunchMode.DESKTOP
    private val grant = DesktopRenderGrant(Binder(), Binder(), 11L, -1)
    private val origin = WorkspaceExitOrigin(grant, 2, 7L, "local", desktop)
    private val bound = WorkspaceBinding(grant, 2, 7L, "local", true, 1440, 3200)

    @Test fun dialogOpenedBeforeBindingAndSameOwnerReflowCanSaveOnRetry() {
        val session = WorkspaceUiState(0L).memory
        assertNull(session.binding)
        session.binding = bound
        assertTrue(origin.accepts(requireNotNull(session.binding), session.mode))
        session.binding = bound.copy(width = 3200, height = 1440)
        assertTrue(origin.accepts(requireNotNull(session.binding), session.mode))
    }

    @Test fun openDialogNeverRetargetsToAnotherRendererSlotRevisionDisplayOrMode() {
        val unrelated = listOf(
            bound.copy(grant = grant.copy(generation = 12L)),
            bound.copy(grant = grant.copy(owner = Binder())),
            bound.copy(grant = grant.copy(daemon = Binder())),
            bound.copy(grant = grant.copy(remoteDisplayId = 2)),
            bound.copy(slot = 1),
            bound.copy(revision = 8L),
            bound.copy(target = "external"),
        )
        for (rebound in unrelated) assertFalse(origin.accepts(rebound, desktop))
        assertFalse(origin.copy(grant = null).accepts(bound, desktop))
        assertFalse(origin.accepts(bound, WorkspaceLaunchMode.MULTITASK))
        assertFalse(origin.accepts(bound, WorkspaceLaunchMode.STAGE))
    }

    @Test fun repeatedFailureLogsAreBoundedWithoutSuppressingDifferentReasons() {
        val throttle = WorkspaceExitSaveThrottle()
        val waiting = ExitSaveFailure.BINDING_NOT_READY
        val protection = ExitSaveFailure.PRIOR_DRAFT_PROTECTED
        assertTrue(throttle.permit(waiting, 10))
        repeat(80) { assertFalse(throttle.permit(waiting, 11L + it)) }
        assertTrue(throttle.permit(protection, 12))
        assertFalse(throttle.permit(waiting, 5009))
        assertTrue(throttle.permit(waiting, 5010))
    }

    @Test fun allMinimizedWithReleasedDisplaysPersistsInAllThreeModesWithoutRelaunching() {
        val area = WindowRect(0, 0, 1440, 3200)
        fun minimized(id: Int) = CompositorWindow(
            id, "example.test$id", "example.Main", "", BridgeProtocol.WinState.MINIMIZED,
            BridgeProtocol.Presentation.FLOATING, WindowRect(160, 120, 960, 720), 800, 600, 240,
            -1, 100 + id, id, false, 1L, false, taskVerified = false,
        )
        val scene = CompositorScene(11L, area.width, area.height, windows = listOf(minimized(1), minimized(2)),
            activeVdCount = 0, maxVdCount = 6)
        val groups = StageTaskGroups(listOf(StageTaskGroup(1, "One", setOf(1)), StageTaskGroup(2, "Two", setOf(2))), 1)
        val stage = StageSlotPolicy.capture(groups, scene, area, emptyMap(), StageModeConfig())
        val directory = Files.createTempDirectory("opal-exit-save").toFile()
        try {
            val repository = WorkspaceMemoryRepository(WorkspaceMemoryFile(directory))
            for (mode in WorkspaceLaunchMode.entries) {
                val captured = requireNotNull(WorkspaceSnapshotPolicy.capture(scene, mode,
                    stage.takeIf { mode == WorkspaceLaunchMode.STAGE }))
                assertTrue(repository.saveExplicit(null, 2, captured, null))
                val disk = WorkspaceMemoryRepository(WorkspaceMemoryFile(directory))
                val saved = requireNotNull(disk.stateFlow.value.entry(2, mode).snapshot)
                assertEquals(2, saved.members.size)
                assertTrue(saved.members.all { it.minimized })
                assertTrue(WorkspaceSnapshotPolicy.requests(saved).isEmpty())
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
