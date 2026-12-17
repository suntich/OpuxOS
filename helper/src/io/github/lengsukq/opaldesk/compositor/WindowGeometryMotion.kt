package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.ui.OpalShapes

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.lengsukq.opaldesk.prefs.DockPosition
import io.github.lengsukq.opaldesk.protocol.WindowRect
import io.github.lengsukq.opaldesk.ui.DesktopBoundsMotion
import io.github.lengsukq.opaldesk.ui.DesktopExtent
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.rememberDesktopBoundsMotion
import io.github.lengsukq.opaldesk.ui.OpalPalette
import java.util.WeakHashMap

/** Anchors are scoped to the actual Compose host, not a global canvas/display. */
internal object DockMotionAnchors {
    private data class Entry(val owner: Any, val rect: Rect)
    private val hosts = WeakHashMap<View, MutableMap<String, Entry>>()
    fun update(host: View, key: String, owner: Any, bounds: Rect) {
        if (bounds.width <= 1f || bounds.height <= 1f) {
            remove(host, key, owner)
            return
        }
        hosts.getOrPut(host) { mutableMapOf() }[key] = Entry(owner, bounds)
    }
    fun remove(host: View, key: String, owner: Any) {
        val entries = hosts[host] ?: return
        if (entries[key]?.owner === owner) entries.remove(key)
        if (entries.isEmpty()) hosts.remove(host)
    }
    fun get(host: View, key: String): Rect? = hosts[host]?.get(key)?.rect
}

internal object WindowMotionPolicy {
    fun dockFallback(position: DockPosition, canvasWidth: Float, canvasHeight: Float, inset: Float): Offset =
        when (position) {
            DockPosition.BOTTOM -> Offset(canvasWidth / 2, canvasHeight - inset)
            DockPosition.TOP -> Offset(canvasWidth / 2, inset)
            DockPosition.LEFT -> Offset(inset, canvasHeight / 2)
            DockPosition.RIGHT -> Offset(canvasWidth - inset, canvasHeight / 2)
        }

    fun thumbnailScale(frame: WindowRect, anchorWidth: Float, anchorHeight: Float): Float =
        minOf(anchorWidth / frame.width.coerceAtLeast(1), anchorHeight / frame.height.coerceAtLeast(1)).coerceIn(.04f, .45f)

    // Use the moving center, not the destination frame. Maximizing during launch must not jump.
    fun entranceOffset(anchor: Offset?, visual: Rect, progress: Float): Offset =
        if (anchor == null || progress >= 1f) Offset.Zero else (anchor - visual.center) * (1f - progress)

    fun floatingCloseScale(progress: Float, shrinkPercent: Int = 2): Float =
        1f - shrinkPercent.coerceIn(0, 6) / 100f * progress.coerceIn(0f, 1f)
}

/** Draw-only state shared by a pane and its content. It never drives native measurement. */
internal class WindowGeometryScales {
    data class Source(val motion: DesktopBoundsMotion,
        val nominalW: Float, val nominalH: Float, val immediate: Boolean)
    var source by mutableStateOf<Source?>(null)

    fun correction(w: Int, h: Int, paneW: Int, paneH: Int): Pair<Float, Float> {
        val state = source ?: return 1f to 1f
        if (state.immediate) return 1f to 1f
        val visual = state.motion.visual
        val sx = (visual.width / state.nominalW).coerceAtLeast(.001f)
        val sy = (visual.height / state.nominalH).coerceAtLeast(.001f)
        return aspectCorrection(sx, sy, w, h, paneW, paneH)
    }

    companion object {
        fun aspectCorrection(sx: Float, sy: Float, w: Int, h: Int, paneW: Int, paneH: Int): Pair<Float, Float> {
            if (sx == 1f && sy == 1f) return 1f to 1f
            val fit = minOf(paneW * sx / w.coerceAtLeast(1), paneH * sy / h.coerceAtLeast(1))
            return fit / sx to fit / sy
        }
    }
}

/**
 * Layout stays at committed geometry; only a GPU matrix interpolates between visual bounds.
 * Drag/resize directly follows the pointer. A new target interrupts the running transition.
 */
internal fun Modifier.windowGeometryMotion(
    frame: WindowRect, fullscreen: Boolean, immediate: Boolean, enter: Boolean,
    appKey: String, restoring: Boolean,
    closeWindowId: Int, closeToken: Long?, softenFloatingClose: Boolean,
    maximized: Boolean = false, minimumEdge: Int = 220,
    contentScales: WindowGeometryScales? = null,
): Modifier = composed {
    val appearance = LocalDesktopChromeAppearance.current
    val followFrame = immediate || appearance.speed == 0
    val extent = when {
        fullscreen -> DesktopExtent.FULLSCREEN
        maximized -> DesktopExtent.MAXIMIZED
        else -> DesktopExtent.WINDOW
    }
    val nominalWidth = frame.width.coerceAtLeast(minimumEdge).toFloat()
    val nominalHeight = frame.height.coerceAtLeast(minimumEdge).toFloat()
    val bounds = Rect(frame.left.toFloat(), frame.top.toFloat(), frame.left + nominalWidth, frame.top + nominalHeight)
    val motion = rememberDesktopBoundsMotion(bounds, extent, followFrame, appearance)
    SideEffect {
        contentScales?.source = WindowGeometryScales.Source(motion, nominalWidth, nominalHeight, followFrame)
    }
    val host = LocalView.current
    val geometry = LocalWindowVisualGeometry.current
    val anchor = remember {
        if (enter && !fullscreen && !followFrame)
            DockMotionAnchors.get(host, appKey)?.translate(-(geometry?.canvasOrigin ?: Offset.Zero))
        else null
    }
    val initialScale = remember {
        anchor?.let { WindowMotionPolicy.thumbnailScale(frame, it.width, it.height) } ?: .94f
    }
    val openStyle = remember { if (restoring) DesktopMotionStyle.WINDOW_RESTORE else DesktopMotionStyle.WINDOW_OPEN }
    val entrance = remember { Animatable(if (enter && !fullscreen && !followFrame) 0f else 1f) }
    LaunchedEffect(followFrame, closeToken != null) {
        if (followFrame) entrance.snapTo(1f)
        else if (closeToken == null && entrance.value < 1f) entrance.animateTo(1f, openStyle.spec(appearance))
    }
    val closing = remember { Animatable(0f) }
    LaunchedEffect(closeToken) {
        if (closeToken == null) {
            if (closing.value != 0f) closing.animateTo(0f, DesktopMotionStyle.HANDOFF.spec(appearance))
        } else {
            val systemScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            val style = DesktopMotionStyle.WINDOW_CLOSE
            if (style.duration(appearance, systemScale) == 0) closing.snapTo(1f)
            else closing.animateTo(1f, style.spec(appearance, systemScale))
            // Let the transparent frame reach the render pipeline before Surface teardown.
            withFrameNanos { }
            withFrameNanos { }
            WindowCloseMotion.ready(closeWindowId, closeToken)
        }
    }
    graphicsLayer {
        transformOrigin = TransformOrigin(0f, 0f)
        val p = if (followFrame) 1f else entrance.value
        val openScale = initialScale + (1f - initialScale) * p
        val visual = if (followFrame) bounds else motion.visual
        val w = visual.width
        val h = visual.height
        // Keep the existing draw layer and Surface lifetime; only the visual bounds ease inward.
        val visualScale = openScale * if (softenFloatingClose && !followFrame) {
            WindowMotionPolicy.floatingCloseScale(closing.value, appearance.shrink)
        } else 1f
        scaleX = w / nominalWidth * visualScale
        scaleY = h / nominalHeight * visualScale
        val travel = WindowMotionPolicy.entranceOffset(anchor?.center, visual, p)
        translationX = (visual.left - frame.left) + w * (1f - visualScale) / 2f + travel.x
        translationY = (visual.top - frame.top) + h * (1f - visualScale) / 2f + travel.y
        alpha = (p * 2.5f).coerceAtMost(1f) * (1f - closing.value)
    }
}

@Composable
internal fun WindowExitMotionLayer(store: WindowExitMotionStore, visibleIds: Set<Int>, enabled: Boolean, canvasW: Int, canvasH: Int,
    dockPosition: DockPosition, dockAvailable: Boolean, minimizedIds: Set<Int>,
) {
    val appearance = LocalDesktopChromeAppearance.current
    val animateExits = enabled && appearance.speed != 0
    var previous by remember { mutableStateOf(visibleIds) }
    val ghosts = remember { mutableStateListOf<WindowExitMotion>() }
    DisposableEffect(Unit) { onDispose { ghosts.clear() } }
    LaunchedEffect(visibleIds, animateExits) {
        val exits = (previous - visibleIds).mapNotNull(store::take).filter {
            it.minimized && it.id in minimizedIds
        }
        previous = visibleIds
        ghosts.removeAll { it.id in visibleIds }
        if (animateExits) {
            ghosts.addAll(exits)
            while (ghosts.size > 6) ghosts.removeAt(0)
        } else { ghosts.clear(); store.clear() }
    }
    val density = LocalDensity.current
    val host = LocalView.current
    Box(Modifier.fillMaxSize().zIndex(10_002f)) {
        ghosts.forEach { ghost ->
            key(ghost.id, ghost.timestamp) {
                val progress = remember { Animatable(0f) }
                val anchor = remember { if (ghost.minimized) DockMotionAnchors.get(host, ghost.appKey)?.translate(-store.canvasOrigin) else null }
                val target = remember { anchor?.center ?: if (ghost.minimized && dockAvailable) WindowMotionPolicy.dockFallback(dockPosition, canvasW.toFloat(), canvasH.toFloat(), with(density) { 32.dp.toPx() }) else null }
                LaunchedEffect(Unit) {
                    try {
                        progress.animateTo(1f, DesktopMotionStyle.WINDOW_MINIMIZE.spec(appearance))
                    } finally {
                        ghosts.remove(ghost)
                    }
                }
                if (animateExits && !ghost.bitmap.isRecycled) {
                    Image(ghost.bitmap.asImageBitmap(), null,
                        modifier = Modifier.offset { IntOffset(ghost.frame.left, ghost.frame.top) }
                            .size(with(density) { ghost.frame.width.toDp() }, with(density) { ghost.frame.height.toDp() })
                            .graphicsLayer {
                                val t = progress.value
                                val endScale = anchor?.let { WindowMotionPolicy.thumbnailScale(ghost.frame, it.width, it.height) } ?: if (target != null) .10f else .94f
                                scaleX = 1f + (endScale - 1f) * t
                                scaleY = scaleX
                                if (target != null) {
                                    translationX = (target.x - ghost.frame.left - ghost.frame.width / 2f) * t
                                    translationY = (target.y - ghost.frame.top - ghost.frame.height / 2f) * t
                                }
                                alpha = if (target == null) 1f - t else ((1f - t) * 3f).coerceAtMost(1f)
                            }.clip(OpalShapes.window).background(OpalPalette.WindowCanvasBg),
                        contentScale = ContentScale.Fit)
                }
            }
        }
    }
}
