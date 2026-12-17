package io.github.lengsukq.opaldesk.compositor

/** The mount token is a weak view registration, unique even for recycled window IDs. */
internal class StagePreviewStamp(
    private val mount: Any, private val frame: Long, private val width: Int, private val height: Int,
) {
    fun matches(current: Any, number: Long, w: Int, h: Int): Boolean =
        current === mount && frame == number && width == w && height == h
}

internal object StagePreviewSamplingPolicy {
    const val LONG_EDGE_PX = 192

    /** Keep at most the old three captures per 200ms, distributed one at a time. */
    fun nextDelayMs(count: Int, captureMs: Long): Long =
        if (captureMs >= 24L) 600L else (200L / count.coerceIn(1, 3)).coerceAtLeast(70L)
}
