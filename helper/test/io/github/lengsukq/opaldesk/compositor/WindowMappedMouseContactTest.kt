package io.github.lengsukq.opaldesk.compositor

import android.view.MotionEvent.*
import io.github.lengsukq.opaldesk.input.InputBindingRule
import org.junit.Assert.*
import org.junit.Test

class WindowMappedMouseContactTest {
    private val defaults = InputBindingRule.defaultRules()
    private val rightOnly = findWindowMouseContactBinding(defaults, BUTTON_SECONDARY, 0)!!
    private val mapped = WindowMappedMouseContact()
    private val dispatched = mutableListOf<String>()

    @Test fun rightDownPressDragReleaseAndUpStayOutOfBothAppTransports() {
        assertTrue(mapped.consumeTouch(ACTION_DOWN, 4, 100L, rightOnly))
        assertTrue(edge(ACTION_BUTTON_PRESS, 4, 100L, BUTTON_SECONDARY))
        assertTrue(edge(ACTION_BUTTON_PRESS, 4, 100L, BUTTON_SECONDARY))
        assertTrue(mapped.consumeTouch(ACTION_MOVE, 4, 100L))
        assertTrue(edge(ACTION_BUTTON_RELEASE, 4, 100L, BUTTON_SECONDARY))
        assertTrue(mapped.consumeTouch(ACTION_UP, 4, 100L))
        assertEquals(listOf("back"), dispatched)
    }

    @Test fun disabledRightBindingPassesTheWholeAospSequenceThrough() {
        val disabled = defaults.map { it.copy(enabled = it.code != BUTTON_SECONDARY) }
        val rule = findWindowMouseContactBinding(disabled, BUTTON_SECONDARY, 0)
        assertNull(rule)
        assertFalse(mapped.consumeTouch(ACTION_DOWN, 4, 100L, rule))
        assertFalse(edge(ACTION_BUTTON_PRESS, 4, 100L, BUTTON_SECONDARY))
        assertFalse(mapped.consumeTouch(ACTION_MOVE, 4, 100L))
        assertFalse(edge(ACTION_BUTTON_RELEASE, 4, 100L, BUTTON_SECONDARY))
        assertFalse(mapped.consumeTouch(ACTION_UP, 4, 100L))
        assertTrue(dispatched.isEmpty())
    }

    @Test fun oldRightContactDoesNotStealLeftClickOrAnotherMouse() {
        assertTrue(mapped.consumeTouch(ACTION_DOWN, 4, 100L, rightOnly))
        assertFalse(mapped.consumeTouch(ACTION_MOVE, 8, 100L))
        assertFalse(edge(ACTION_BUTTON_PRESS, 8, 100L, BUTTON_PRIMARY))
        assertFalse(mapped.consumeTouch(ACTION_MOVE, 4, 101L))
        assertTrue(mapped.consumeTouch(ACTION_CANCEL, 4, 100L))
        assertTrue(edge(ACTION_BUTTON_RELEASE, 4, 100L, BUTTON_SECONDARY))
        assertFalse(mapped.consumeTouch(ACTION_DOWN, 4, 200L))
        assertFalse(edge(ACTION_BUTTON_PRESS, 4, 200L, BUTTON_PRIMARY))
        assertFalse(mapped.consumeTouch(ACTION_MOVE, 4, 200L))
        assertFalse(edge(ACTION_BUTTON_RELEASE, 4, 200L, BUTTON_PRIMARY))
        assertFalse(mapped.consumeTouch(ACTION_UP, 4, 200L))
        assertTrue(dispatched.isEmpty())
    }

    @Test fun rightOwnedContactDoesNotEmitAStandalonePrimaryEdge() {
        assertTrue(mapped.consumeTouch(ACTION_DOWN, 4, 100L, rightOnly))
        assertTrue(edge(ACTION_BUTTON_PRESS, 4, 100L, BUTTON_SECONDARY))
        assertTrue(edge(ACTION_BUTTON_PRESS, 4, 100L, BUTTON_PRIMARY))
        assertTrue(edge(ACTION_BUTTON_RELEASE, 4, 100L, BUTTON_SECONDARY))
        assertTrue(mapped.consumeTouch(ACTION_MOVE, 4, 100L))
        assertTrue(edge(ACTION_BUTTON_RELEASE, 4, 100L, BUTTON_PRIMARY))
        assertTrue(mapped.consumeTouch(ACTION_UP, 4, 100L))
        assertEquals(listOf("back"), dispatched)
        assertNull(findWindowMouseContactBinding(defaults, BUTTON_PRIMARY or BUTTON_SECONDARY, 0))
    }

    @Test fun missingTerminalDoesNotSuppressTheNextDown() {
        assertTrue(mapped.consumeTouch(ACTION_DOWN, 4, 100L, rightOnly))
        assertTrue(mapped.consumeTouch(ACTION_MOVE, 4, 100L))
        assertFalse(mapped.consumeTouch(ACTION_DOWN, 4, 200L))
        assertFalse(mapped.consumeTouch(ACTION_UP, 4, 200L))
    }

    @Test fun hoverAndWheelRemainIndependentOfTheMappedContact() {
        assertTrue(mapped.consumeTouch(ACTION_DOWN, 4, 100L, rightOnly))
        assertFalse(mapped.consumeTouch(ACTION_HOVER_MOVE, 4, 100L))
        assertFalse(mapped.consumeTouch(ACTION_SCROLL, 4, 100L))
    }

    private fun edge(action: Int, deviceId: Int, downTime: Long, button: Int): Boolean =
        mapped.consumeButtonEdge(action, deviceId, downTime, button) { dispatched.add(it.actionId) }
}
