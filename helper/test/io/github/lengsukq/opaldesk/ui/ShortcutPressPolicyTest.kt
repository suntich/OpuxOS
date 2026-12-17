package io.github.lengsukq.opaldesk.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutPressPolicyTest {
    @Test fun shortTapAndDragAreDistinct() {
        assertEquals(ShortcutPressDecision.WAIT, ShortcutPressPolicy.classify(true,false,0f,8f,false))
        assertEquals(ShortcutPressDecision.TAP, ShortcutPressPolicy.classify(false,false,2f,8f,false))
        assertEquals(ShortcutPressDecision.CANCEL, ShortcutPressPolicy.classify(false,true,2f,8f,false))
        assertEquals(ShortcutPressDecision.CANCEL, ShortcutPressPolicy.classify(true,false,12f,8f,false))
        assertEquals(ShortcutPressDecision.DRAG, ShortcutPressPolicy.classify(true,false,12f,8f,true))
        assertEquals(ShortcutPressDecision.CANCEL, ShortcutPressPolicy.classify(false,false,12f,8f,true))
        assertEquals(ShortcutPressDecision.CANCEL, ShortcutPressPolicy.classify(true,false,0f,8f,false,true))
    }
}
