package io.github.lengsukq.opaldesk.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.prefs.DesktopChromeAppearance
import io.github.lengsukq.opaldesk.settings.SettingId
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal data class SettingSearchTarget(val id: SettingId, val sequence: Long)
internal val LocalSettingSearchTarget = compositionLocalOf<SettingSearchTarget?> { null }

internal val LocalSettingSearchViewport = compositionLocalOf<SettingSearchViewport?> { null }

/** Only the active detail pane should scroll, not the whole window or the navigation column. */
internal class SettingSearchViewport(private val scroll: ScrollState) {
    var bounds: LayoutCoordinates? = null

    suspend fun reveal(row: LayoutCoordinates, appearance: DesktopChromeAppearance) {
        val pane = bounds?.takeIf { it.isAttached } ?: return
        if (!row.isAttached || pane.size.height == 0) return
        // Use the unclipped row, even when a just-opened editor puts it several screens away.
        val y = pane.localPositionOf(row, androidx.compose.ui.geometry.Offset.Zero).y
        if (!y.isFinite()) return
        val height = pane.size.height
        if (y >= 0 && y + row.size.height <= height * 0.75f) return
        val inset = minOf(height / 6, (height - row.size.height).coerceAtLeast(0))
        val destination = (scroll.value + y.roundToInt() - inset).coerceIn(0, scroll.maxValue)
        scroll.animateScrollTo(destination, DesktopMotionStyle.PANEL_ENTER.spec(appearance))
    }
}

/** A repeated search for the same control still reveals it. A manual scroll cancels navigation. */
@Composable
internal fun Modifier.settingSearchHighlight(id: SettingId?): Modifier {
    val target = LocalSettingSearchTarget.current
    if (target == null || target.id.anchor != id) return this
    val viewport = LocalSettingSearchViewport.current
    val appearance = LocalDesktopChromeAppearance.current
    var row by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var emphasized by remember(target) { mutableStateOf(false) }
    val fill by animateColorAsState(if (emphasized) OpalPalette.AccentBlue.copy(alpha = .22f) else Color.Transparent, tween(220), label = "settingHighlight")
    LaunchedEffect(target, viewport, row) {
        val placed = row ?: return@LaunchedEffect
        withFrameNanos { } // Allow the target panel and nested toolbar selection to lay out.
        viewport?.reveal(placed, appearance)
        emphasized = true
        delay(1800)
        emphasized = false
    }
    return onGloballyPositioned { row = it }.background(fill, RoundedCornerShape(5.dp))
}
