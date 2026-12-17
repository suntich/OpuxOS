package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.search.DesktopCommandSpec
import io.github.lengsukq.opaldesk.search.DexCommandCatalog
import io.github.lengsukq.opaldesk.search.DexCommandIds
import io.github.lengsukq.opaldesk.search.DexSpotlightState
import org.junit.Assert.*
import org.junit.Test

class DesktopCommandSpecTest {
    private fun window(id: Int, user: Int = 0, focused: Boolean = false) = CompositorWindow(
        windowId = id, pkg = "com.test.app", activityClass = "Editor", title = "Editor",
        state = "live", presentation = "floating", frame = WindowRect(0, 0, 900, 700),
        contentWidth = 900, contentHeight = 700, contentDpi = 160,
        displayId = id, taskId = id, zOrder = id, focused = focused,
        snapshotVersion = 0, hasSnapshot = false, userId = user,
    )

    private val groups = StageTaskGroups(listOf(
        StageTaskGroup(1, "Writing", setOf(2)), StageTaskGroup(2, "Reading", setOf(1)),
    ), activeId = 1)

    @Test fun sameAppPrefersActiveGroupAndNeverMixesProfiles() {
        val other = window(1, focused = true)
        val active = window(2)
        val profile = window(3, user = 10)
        val windows = listOf(other, active, profile)
        assertEquals(active, WorkspaceWindowActions.preferredInstance(windows, active.appKey, groups))
        assertEquals(other, WorkspaceWindowActions.preferredInstance(windows, active.appKey, null))
        assertEquals(profile, WorkspaceWindowActions.preferredInstance(windows, profile.appKey, groups))
        assertNull(WorkspaceWindowActions.runningTarget(windows, "win:1", profile.appKey))
        assertNull(WorkspaceWindowActions.runningTarget(windows, "win:4", active.appKey))
        assertNull(WorkspaceWindowActions.runningTarget(windows, "1", active.appKey))
    }

    @Test fun crossGroupFocusWaitsWhileBusyThenRequestsGroupSwitch() {
        val ui = WorkspaceUiState(0L)
        ui.stageRequested = true
        ui.stage.groups = groups
        val other = window(1)
        val target = WorkspaceWindowActions.runningTarget(listOf(other), "win:1", other.appKey)!!
        ui.stage.busy = true
        WorkspaceWindowActions.focus(ui, target)
        assertNull(ui.stage.switchRequest)
        ui.stage.busy = false
        WorkspaceWindowActions.focus(ui, target)
        assertEquals(StageGroupSwitchRequest(2, 1), ui.stage.switchRequest)
    }

    @Test fun localScreenshotCatalogChecksFocusAndHasOneRegionAction() {
        val noWindow = DexCommandCatalog.buildItems(DexSpotlightState()).map { it.id }
        assertFalse(DexCommandIds.SCREENSHOT_WINDOW in noWindow)
        assertEquals(1, noWindow.count { it == DexCommandIds.SCREENSHOT_REGION })
        assertTrue(DesktopCommandSpec.find(DexCommandIds.SCREENSHOT_REGION)!!.afterOverlayExit)
        assertTrue(DesktopCommandSpec.find(DexCommandIds.SCREENSHOT_DESKTOP)!!.afterOverlayExit)
        assertFalse(DesktopCommandSpec.find(DexCommandIds.SCREENSHOT_WINDOW)!!.afterOverlayExit)
        assertNull(DesktopCommandSpec.find("mcp.capture"))
    }

    @Test fun exitTimingUsesFramesAndCanCancelAtEitherFrame() {
        for (exitFrames in listOf(0, 1, 8, 32)) {
            for (cancelAt in listOf(0, 1, 2)) {
                val shot = PendingDesktopShot()
                var count = 0
                shot.arm { count++ }
                repeat(exitFrames) { assertEquals(0, count) }
                val frames = ArrayDeque<() -> Unit>()
                var current = true
                afterOverlayFrames({ frames.addLast(it) }, { current }, shot.consume(false)!!)
                repeat(2) { tick ->
                    assertEquals(0, count)
                    if (cancelAt == tick) current = false
                    frames.removeFirstOrNull()?.invoke()
                }
                assertTrue(frames.isEmpty())
                assertEquals(if (cancelAt == 2) 1 else 0, count)
            }
        }
    }
}
