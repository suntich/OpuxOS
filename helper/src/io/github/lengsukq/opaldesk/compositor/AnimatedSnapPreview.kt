package io.github.lengsukq.opaldesk.compositor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes

/** Draw bounds directly; changing snap zones never remeasures the preview or the app. */
@Composable
internal fun AnimatedSnapPreview(rect: WindowRect?, modifier: Modifier = Modifier) {
    val appearance = LocalDesktopChromeAppearance.current
    val enabled = appearance.speed > 0
    var last by remember(enabled) { mutableStateOf<WindowRect?>(null) }
    val target = rect ?: last?.takeIf { enabled } ?: return
    SideEffect { if (rect != null) last = rect }
    val show = rect != null
    val alpha = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(show, enabled) {
        if (!enabled) alpha.snapTo(1f)
        else if (show) alpha.animateTo(1f, DesktopMotionStyle.SNAP_HINT.spec(appearance))
        else {
            alpha.animateTo(0f, DesktopMotionStyle.HANDOFF.spec(appearance))
            last = null
        }
    }
    val destination = Rect(target.left.toFloat(), target.top.toFloat(), target.right.toFloat(), target.bottom.toFloat())
    val animated by animateRectAsState(destination, DesktopMotionStyle.SNAP_HINT.spec(appearance), label = "snapBounds")
    val tint = OpalPalette.AccentBlue
    Canvas(modifier.fillMaxSize()) {
        val area = if (enabled) animated else destination
        if (area.isEmpty) return@Canvas
        val opacity = if (enabled) alpha.value else 1f
        val radius = CornerRadius(OpalShapes.windowRadius.toPx())
        drawRoundRect(tint.copy(alpha = .18f * opacity), area.topLeft, area.size, radius)
        val stroke = 1.5.dp.toPx()
        val edge = area.deflate(stroke / 2f)
        if (!edge.isEmpty) drawRoundRect(tint.copy(alpha = .78f * opacity), edge.topLeft, edge.size,
            CornerRadius((radius.x - stroke / 2f).coerceAtLeast(0f)), style = Stroke(stroke))
    }
}
