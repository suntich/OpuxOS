package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorScene
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class CompositorSceneWorkTest {
    private fun window(id: Int, z: Int = id, focused: Boolean = false) = CompositorWindow(
        id, "pkg.$id", "Activity", "App", BridgeProtocol.WinState.LIVE, BridgeProtocol.Presentation.FLOATING,
        WindowRect(1, 2, 400, 500), 399, 498, 160, id, id, z, focused, 0, false,
    )

    @Test fun orderAndFocusAreScopedToEachImmutableScene() {
        val low = window(1, focused = true)
        val first = window(2, 4)
        val last = window(3, 4)
        val hidden = window(4, 6, true).copy(stageParked = true)
        val minimized = window(5, 8, true).copy(state = BridgeProtocol.WinState.MINIMIZED)
        val scene = CompositorScene(windows = listOf(first, hidden, low, last, minimized))
        assertEquals(listOf(low, first, last), scene.visibleWindows)
        assertSame(low, scene.focusedWindow)
        val next = scene.copy(windows = listOf(last, first, hidden))
        assertEquals(listOf(last, first), next.visibleWindows)
        assertSame(first, next.focusedWindow)
        assertNull(next.copy(windows = listOf(hidden, minimized)).focusedWindow)
        val raised = first.copy(focused = true)
        assertSame(raised, scene.copy(windows = listOf(low, raised)).focusedWindow)
        assertSame(low, scene.focusedWindow)
    }

    @Test fun repeatedReadersShareOneProjectionEvenWhenThereIsNoFocusedWindow() {
        val source = (12 downTo 1).map { window(it) }
        var reads = 0
        val counted = object : AbstractList<CompositorWindow>() {
            override val size = source.size
            override fun get(index: Int): CompositorWindow = source[index].also { reads++ }
        }
        val scene = CompositorScene(windows = counted)
        val visible = scene.visibleWindows
        repeat(1_000) {
            assertEquals(12, scene.visibleWindows.size)
            assertEquals(12, scene.focusedWindow?.windowId)
        }
        println("12-window projection: source reads = $reads")
        assertEquals(source.size, reads)
        assertSame(visible, scene.visibleWindows)
    }
}
