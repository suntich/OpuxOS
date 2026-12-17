package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect
import org.junit.Assert.*
import org.junit.Test

class StageFrameWatchTest {
    private val geometry = WindowRect(80, 45, 1000, 930)
    private val window = CompositorWindow(3, "sample", "", "", BridgeProtocol.WinState.LIVE,
        BridgeProtocol.Presentation.FLOATING, geometry, 920, 830, 280, 19, 23, 3, true, 0L, false,
        displayUniqueId = "test-display", taskVerified = true, stageFrame = true)
    private val frame = StageFrameIdentity.active(window)!!
    private val texture = Any()
    private val watch = StageFrameWatch(44L, setOf(frame.windowId), mapOf(frame.windowId to StageProducerFrame(texture, 51)))

    @Test fun timestampMustChangeAfterCommitAndGeometryMustMatch() {
        watch.record(frame, 44L, StageProducerFrame(texture, 51))
        assertFalse(watch.contains(frame, 44L, texture))
        watch.record(frame.copy(width = 123), 44L, StageProducerFrame(texture, 52))
        assertFalse(watch.contains(frame, 44L, texture))
        watch.record(frame, 44L, StageProducerFrame(texture, 52))
        assertFalse(watch.contains(frame, 44L, texture))
        watch.record(frame, 44L, StageProducerFrame(texture, 58))
        assertTrue(watch.contains(frame, 44L, texture))
    }

    @Test fun wrongRendererOrWindowCannotConfirmAFrameEvenWithAValidTimestamp() {
        watch.record(frame.copy(windowId = 4), 44L, StageProducerFrame(texture, 80))
        watch.record(frame, 89L, StageProducerFrame(texture, 80))
        assertFalse(watch.contains(frame, 44L, texture))
        watch.record(frame, 44L, StageProducerFrame(texture, 80))
        assertFalse(watch.contains(frame.copy(taskId = 7), 44L, texture))
        assertFalse(watch.contains(frame.copy(displayUniqueId = "reused-id"), 44L, texture))
        assertFalse(watch.contains(frame, 89L, texture))
    }

    @Test fun aNewTextureIsIndependentButAnUnavailableProducerCannotBeConfirmed() {
        val replacement = Any()
        watch.record(frame, 44L, StageProducerFrame(replacement, 0L))
        assertFalse(watch.contains(frame, 44L, replacement))
        watch.record(frame, 44L, StageProducerFrame(replacement, 2L))
        assertFalse(watch.contains(frame, 44L, texture))
        assertTrue(watch.contains(frame, 44L, replacement))
    }

    @Test fun parkedIncompleteAndDetachedWindowsCannotBeEvidence() {
        assertNull(StageFrameIdentity.active(window.copy(stageParked = true)))
        assertNull(StageFrameIdentity.active(window.copy(taskVerified = false)))
        assertNull(StageFrameIdentity.active(window.copy(displayId = -1)))
        assertNull(StageFrameIdentity.active(window.copy(taskId = -1)))
    }
}
