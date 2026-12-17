package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.protocol.WindowRect

/** A texture callback can be repeated. Its producer timestamp is comparable only within that texture. */
internal data class StageProducerFrame(val texture: Any, val timestamp: Long) {
    fun follows(prior: StageProducerFrame?) = timestamp > 0 &&
        (prior == null || texture !== prior.texture || timestamp > prior.timestamp)
}

internal data class StageFrameIdentity(
    val windowId: Int, val appKey: String, val displayId: Int, val displayUniqueId: String, val taskId: Int,
    val frame: WindowRect, val width: Int, val height: Int,
) {
    companion object {
        fun active(window: CompositorWindow): StageFrameIdentity? {
            if (!window.isLive || window.stageParked || !window.taskVerified || window.taskId <= 0 || window.displayId <= 0)
                return null
            return StageFrameIdentity(window.windowId, window.appKey, window.displayId, window.displayUniqueId,
                window.taskId, window.frame, window.contentWidth, window.contentHeight)
        }
    }
}

/** Main-renderer-owned short-lived watch, armed only after a Stage IPC transaction commits. */
internal class StageFrameWatch(
    private val generation: Long, ids: Set<Int>, baseline: Map<Int, StageProducerFrame>,
) {
    private data class Entry(var producer: StageProducerFrame?, var presented: StageFrameIdentity? = null, var sequence: Long = 0)
    private val entries = ids.associateWith { Entry(baseline[it]) }
    private var sequence = 0L

    fun observes(windowId: Int, rendererGeneration: Long) = rendererGeneration == generation && windowId in entries

    fun record(frame: StageFrameIdentity, rendererGeneration: Long, producer: StageProducerFrame) {
        if (rendererGeneration != generation) return
        val entry = entries[frame.windowId] ?: return
        if (!producer.follows(entry.producer)) return
        entry.producer = producer
        entry.presented = frame
        entry.sequence = ++sequence
    }

    fun contains(frame: StageFrameIdentity, rendererGeneration: Long, texture: Any): Boolean {
        if (rendererGeneration != generation) return false
        val entry = entries[frame.windowId] ?: return false
        return entry.sequence > 0 && entry.presented == frame && entry.producer?.texture === texture
    }
}
