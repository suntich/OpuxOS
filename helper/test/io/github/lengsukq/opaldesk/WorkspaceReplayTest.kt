package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.prefs.SavedLayoutWindow
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorSceneParser
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceReplayTest {
    private fun scene() = JSONObject().put("seq", 9).put("canvasW", 1920).put("canvasH", 1200)
        .put("canvasDpi", 240).put("maxVdCount", 6).put("activeVdCount", 0)
        .put("softVdBudget", 4).put("memoryPressure", 0).put("windows", JSONArray())

    private fun window() = JSONObject().put("windowId", 33).put("userId", 999).put("geometryInstanceSlot", 2)
        .put("pkg", "org.example.work").put("independentTask", true).put("taskVerified", true)
        .put("taskId", 500).put("displayId", 15).put("state", "LIVE").put("left", 30)
        .put("top", 80).put("right", 1200).put("bottom", 900).put("zOrder", 1)
        .put("stageFrame", false).put("multitaskFrame", false).put("displayUniqueId", "virtual:work")
        .put("stageParked", false).put("focused", false).put("presentation", "FLOATING")

    private fun read(root: JSONObject) = CompositorSceneParser.parseAuthoritative(root.toString(), 1920, 1200)
    private fun active(): CompositorScene = requireNotNull(read(scene().put("activeVdCount", 1)
        .put("windows", JSONArray().put(window()))))

    @Test fun onlyExplicitFreshEmptyIsEmpty() {
        assertTrue(requireNotNull(read(scene())).windows.isEmpty())
        assertNull(CompositorSceneParser.parseAuthoritative(null, 1920, 1200))
        assertNull(CompositorSceneParser.parseAuthoritative("{", 1920, 1200))
        for (field in listOf("windows", "seq", "canvasW", "canvasH", "canvasDpi", "maxVdCount", "softVdBudget")) {
            assertNull(field, read(scene().apply { remove(field) }))
        }
        assertNull(read(scene().put("seq", 0)))
        assertNull(read(scene().put("activeVdCount", 1)))
        assertNull(read(scene().put("seq", "1")))
        assertNull(read(scene().put("canvasW", 1200).put("canvasH", 1920)))
        assertNull(read(scene().put("windows", JSONObject())))
    }

    @Test fun invalidOrTruncatedWindowsNeverBecomeEmpty() {
        for (field in listOf("userId", "pkg", "windowId", "taskVerified", "geometryInstanceSlot", "taskId", "left")) {
            assertNull(field, read(scene().put("windows", JSONArray().put(window().apply { remove(field) }))))
        }
        for (broken in listOf(window().put("userId", -1), window().put("windowId", 0),
            window().put("geometryInstanceSlot", 10000), window().put("right", 1))) {
            assertNull(read(scene().put("windows", JSONArray().put(broken))))
        }
        assertNull(read(scene().put("windows", JSONArray().put(window()).put(window()))))
    }

    @Test fun ownershipAndDisplayIdentityCannotFallBackToTolerantDefaults() {
        fun withWindow(item: JSONObject) = read(scene().put("activeVdCount", 1).put("windows", JSONArray().put(item)))
        for (key in listOf("stageFrame", "multitaskFrame", "displayUniqueId")) {
            assertNull(key, withWindow(window().apply { remove(key) }))
            assertNull(key, withWindow(window().put(key, 0)))
        }
        assertTrue(requireNotNull(withWindow(window().put("stageFrame", true))).windows.single().stageFrame)
        assertTrue(requireNotNull(withWindow(window().put("multitaskFrame", true))).windows.single().multitaskFrame == true)
        assertNotNull(withWindow(window().put("displayUniqueId", "").put("displayId", -1)
            .put("taskId", -1).put("taskVerified", false)))
    }

    @Test fun authoritativeExitSceneIncludesMinimizedWindowsAfterIdleDisplayRelease() {
        val released = window().put("state", "MINIMIZED").put("displayId", -1)
            .put("displayUniqueId", "").put("taskVerified", false)
        val another = JSONObject(released.toString()).put("windowId", 34).put("taskId", 501)
            .put("geometryInstanceSlot", 3)
        val root = scene().put("windows", JSONArray().put(released).put(another))
        val parsed = requireNotNull(read(root))
        assertEquals(0, parsed.activeVdCount)
        assertTrue(parsed.visibleWindows.isEmpty())
        assertEquals(listOf(500, 501), parsed.windows.map { it.taskId })
        assertTrue(parsed.windows.all { it.isMinimized && it.displayId == -1 && !it.taskVerified })
        released.put("taskVerified", true)
        assertNull(read(root)) // Keep the existing strict check for a contradictory live task.
    }

    @Test fun exactProfileAndInstanceAndUniqueConfirmedTaskAreRequired() {
        val initial = active()
        val win = initial.windows.single()
        val entry = SavedLayoutWindow(pkg = win.pkg, userId = 999, geometryInstanceSlot = 2, independentTask = true)
        assertTrue(WorkspaceReplay.confirmed(initial, win, entry))
        assertFalse(WorkspaceReplay.confirmed(initial, win, entry.copy(userId = 0)))
        assertFalse(WorkspaceReplay.confirmed(initial, win, entry.copy(geometryInstanceSlot = 1)))
        assertFalse(WorkspaceReplay.confirmed(initial, win.copy(taskVerified = false), entry))
        assertFalse(WorkspaceReplay.confirmed(initial, win.copy(stageParked = true), entry))
        for (other in listOf(win.copy(windowId = 34, pkg = "org.example.next", displayId = 16),
            win.copy(windowId = 34, pkg = "org.example.next", taskId = 501),
            win.copy(windowId = 34, displayId = 16, taskId = 501))) {
            assertFalse(WorkspaceReplay.confirmed(initial.copy(windows = listOf(win, other)), win, entry))
        }
    }

    @Test fun oldTextureOrMovedTaskCannotConfirmANewWindowWithReusedId() {
        val scene = active()
        val window = scene.windows.single()
        val entry = SavedLayoutWindow(pkg = window.pkg, userId = 999, geometryInstanceSlot = 2, independentTask = true)
        fun check(after: CompositorScene = scene, stamp: Long) =
            WorkspaceReplay.sameConfirmedTask(after, window, entry, generation = 42L, renderedGeneration = stamp)
        assertTrue(check(stamp = 42L))
        assertFalse(check(stamp = 0L))
        assertFalse(check(stamp = 41L))
        for (other in listOf(window.copy(taskId = 501), window.copy(displayId = 9),
            window.copy(displayUniqueId = "rebound"), window.copy(userId = 0), window.copy(taskVerified = false))) {
            assertFalse(check(scene.copy(windows = listOf(other)), 42L))
        }
    }

    @Test fun inFlightReservationsConsumeCapacityAndPressureStopsNewWork() {
        val initial = active()
        val pending = initial.windows.single().copy(displayId = -1, taskId = -1, taskVerified = false)
        val scene = initial.copy(activeVdCount = 2, windows = listOf(pending))
        assertTrue(WorkspaceReplay.hasCapacity(scene))
        assertFalse(WorkspaceReplay.hasCapacity(scene.copy(activeVdCount = 3)))
        assertFalse(WorkspaceReplay.hasCapacity(scene.copy(maxVdCount = 3)))
        assertFalse(WorkspaceReplay.hasCapacity(scene.copy(memoryPressure = 2)))
        assertTrue(WorkspaceReplay.hasCapacity(scene.copy(activeVdCount = 3,
            windows = listOf(pending.copy(state = "MINIMIZED"), pending.copy(state = "HIBERNATED")))))
    }
}
