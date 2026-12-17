package io.github.lengsukq.opaldesk.cast

import android.app.Activity
import io.github.lengsukq.opaldesk.external.CustomResolutionPolicy
import io.github.lengsukq.opaldesk.external.PeerCastRequestSpec

/** Read the receiving window rather than the decoder output or transient IME size. */
internal fun Activity.readReceiverWindowSpec(): PeerCastRequestSpec {
    val metrics = resources.displayMetrics
    val bounds = runCatching { windowManager.currentWindowMetrics.bounds }.getOrNull()
    return CustomResolutionPolicy.computePeerCastRequestSpec(
        displayW = bounds?.width()?.takeIf { it > 0 } ?: metrics.widthPixels,
        displayH = bounds?.height()?.takeIf { it > 0 } ?: metrics.heightPixels,
        densityDpi = metrics.densityDpi,
        refreshRateHz = display?.mode?.refreshRate ?: 60f,
    )
}
