package io.github.lengsukq.opaldesk.compositor

import android.content.ContextWrapper
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.IntSize
import io.github.lengsukq.opaldesk.prefs.MultitaskLayoutBook
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.Continuation
import kotlin.coroutines.startCoroutine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MultitaskSplitInputTest {
    private val context = ContextWrapper(null)
    private val ui = WorkspaceUiState(0).apply { multitaskRequested = true }
    private val state = ui.multitask

    private fun layout(
        preset: MultitaskPreset = MultitaskPreset.STACKED, portrait: Boolean = true, count: Int = 3,
    ) = requireNotNull(MultitaskLayoutPolicy.plan(
        if (portrait) 1440 else 3200, if (portrait) 3200 else 1440, 3.5f, 28f,
        (1..count).toList(), 0, preset,
    ))

    private fun input(layout: MultitaskLayout) =
        MultitaskSplitInput(ui, layout, context, 0, 1L, MultitaskLayoutBook(), null)

    // Compose the real input modifier without rendering Android Views. Pure geometry tests do
    // not exercise the callback slots that failed when the R5 divider started a drag.
    @Test fun dragRecompositionKeepsOneHandlerAndReplacesItOnlyWhenTheOwnerChanges() {
        val recomposer = Recomposer(EmptyCoroutineContext)
        val composition = Composition(NoNodes(), recomposer)
        fun compose(owner: MultitaskSplitInput) {
            composition.setContent { Modifier.splitGestures(owner) }
        }
        try {
            for (preset in listOf(MultitaskPreset.STACKED, MultitaskPreset.STACKED_RIGHT)) {
                for (portrait in listOf(true, false)) for (count in listOf(1, 2, 3)) {
                    val layout = layout(preset, portrait, count)
                    state.currentLayout = layout
                    state.order = layout.order
                    val owner = input(layout)
                    val previous = state.splitKeyHandler
                    compose(owner)
                    val handler = requireNotNull(state.splitKeyHandler)
                    assertNotSame(previous, handler)
                    ui.toggleSplitTools()
                    compose(input(layout.copy()))
                    assertTrue(state.splitToolsOpen)
                    val drag = requireNotNull(state.beginSplit(layout))
                    repeat(4) {
                        drag.move(17f)
                        compose(input(layout.copy()))
                        assertSame(handler, state.splitKeyHandler)
                    }
                    ui.toggleSplitTools()
                    assertFalse(state.splitToolsOpen)
                    assertSame(drag, state.splitDrag)
                    assertNotNull(state.endSplit(drag, true))
                    compose(owner)
                    assertSame(handler, state.splitKeyHandler)
                    compose(owner.copy(revision = 2L))
                    assertNotSame(handler, state.splitKeyHandler)
                }
            }
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
        assertNull(state.splitKeyHandler)
    }

    @Test fun releasingOldDragCannotCancelNewOneOrLeaveToolsOpen() {
        val first = layout()
        state.currentLayout = first
        state.order = first.order
        val before = input(first)
        val drag = requireNotNull(state.beginSplit(first))
        drag.move(330f)
        state.leaveMode()
        assertNotEquals(before, input(first))
        val next = requireNotNull(state.beginSplit(first))
        assertNull(state.endSplit(drag, true))
        assertSame(next, state.splitDrag)
        assertNull(state.endSplit(next, false))
        ui.toggleSplitTools()
        assertTrue(state.splitToolsOpen)
        ui.toggleSplitTools()
        assertFalse(state.splitToolsOpen)
    }

    @Test fun actualDragDetectorKeepsItsOwnerWhenThePreviewRecomposes() {
        val layout = layout()
        state.currentLayout = layout
        state.order = layout.order
        val recomposer = Recomposer(EmptyCoroutineContext)
        val composition = Composition(NoNodes(), recomposer)
        var modifier: Modifier = Modifier
        fun render() {
            composition.setContent { modifier = Modifier.splitGestures(input(layout.copy())) }
        }
        try {
            render()
            val keyHandler = requireNotNull(state.splitKeyHandler)
            val detectors = modifier.foldIn(mutableListOf<SuspendingPointerInputModifierNode>()) { list, element ->
                val node = (element as? ModifierNodeElement<*>)?.create()
                if (node is SuspendingPointerInputModifierNode) list.add(node)
                list
            }
            assertEquals(2, detectors.size)
            val script = PointerScript {
                val owner = requireNotNull(state.splitDrag)
                assertTrue(owner.height > layout.main.height)
                render()
                assertSame(owner, state.splitDrag)
                assertSame(keyHandler, state.splitKeyHandler)
            }
            val drag = detectors.last().pointerInputEventHandler
            val scope: PointerInputScope = script
            assertThrows(EndOfScript::class.java) {
                runBlocking { with(drag) { scope.invoke() } }
            }
            assertTrue(script.reachedUp)
            assertFalse(state.interacting)
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
    }

    private class EndOfScript : RuntimeException()

    private class PointerScript(private val beforeUp: () -> Unit) : PointerInputScope, AwaitPointerEventScope {
        override val size = IntSize(220, 168)
        override val density = 3.5f
        override val fontScale = 1f
        override val extendedTouchPadding = Size.Zero
        override val viewConfiguration = object : ViewConfiguration {
            override val longPressTimeoutMillis = 500L
            override val doubleTapTimeoutMillis = 300L
            override val doubleTapMinTimeMillis = 40L
            override val touchSlop = 20f
        }
        private var step = -1
        private var lastPass = PointerEventPass.Final
        var reachedUp = false
        override var currentEvent = PointerEvent(emptyList<PointerInputChange>())
        override suspend fun <R> awaitPointerEventScope(block: suspend AwaitPointerEventScope.() -> R): R {
            var outcome: Result<R>? = null
            block.startCoroutine(this, Continuation(EmptyCoroutineContext) { outcome = it })
            return requireNotNull(outcome).getOrThrow()
        }

        override suspend fun awaitPointerEvent(pass: PointerEventPass): PointerEvent {
            if (pass.ordinal <= lastPass.ordinal) {
                step++
                if (step > 2) throw EndOfScript()
                if (step == 2) {
                    beforeUp()
                    reachedUp = true
                }
                val start = Offset(110f, 32f)
                val end = Offset(110f, 122f)
                currentEvent = PointerEvent(listOf(PointerInputChange(
                    id = PointerId(1), uptimeMillis = step * 16L, position = if (step == 0) start else end,
                    pressed = step < 2, previousUptimeMillis = maxOf(0, step - 1) * 16L,
                    previousPosition = if (step == 2) end else start, previousPressed = step != 0,
                    isInitiallyConsumed = false,
                )))
            }
            lastPass = pass
            return currentEvent
        }
    }

    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }
}
