package io.github.lengsukq.opaldesk.window

/** Only the collapsed receiver handle changes, never the video, media indicator or exit controls. */
internal data class CastHandleStyle(
    val diameterDp: Int = 44,
    val idleFillTransparency: Int = 0,
    val idleRimTransparency: Int = 0,
) {
    val targetDp get() = maxOf(CastDockGeometry.TARGET_DP, diameterDp + 4)
    val fades get() = idleFillTransparency > 0 || idleRimTransparency > 0

    fun bounded() = copy(
        diameterDp = diameterDp.coerceIn(DIAMETER),
        idleFillTransparency = idleFillTransparency.coerceIn(FILL),
        idleRimTransparency = idleRimTransparency.coerceIn(RIM),
    )

    /** Fully transparent controls are a separate, explicit visibility preference. */
    companion object {
        val DIAMETER = 32..64
        val FILL = 0..90
        val RIM = 0..100
        const val IDLE_MS = 3_000L
        const val FADE_MS = 180
    }
}
