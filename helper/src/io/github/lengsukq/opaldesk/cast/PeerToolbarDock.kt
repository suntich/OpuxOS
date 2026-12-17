package io.github.lengsukq.opaldesk.cast

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.snap
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.ui.LocalDesktopChromeAppearance
import io.github.lengsukq.opaldesk.ui.DesktopMotionStyle
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.window.CastDockAnchor
import io.github.lengsukq.opaldesk.window.CastDockBounds
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastDockGeometry
import io.github.lengsukq.opaldesk.window.CastDockPoint
import io.github.lengsukq.opaldesk.window.CastDockPreferences
import io.github.lengsukq.opaldesk.window.CastDockSize
import kotlin.math.roundToInt

@Stable
internal class PeerToolbarDock(
    private val prefs: CastDockPreferences,
    private val scope: String,
    private val wide: Boolean,
) {
    var enabled by mutableStateOf(prefs.snapEnabled)
        private set
    var anchor by mutableStateOf(prefs.read(scope, wide)?.let { if (enabled) it else it.copy(edge = null) } ?: CastDockAnchor())
        private set
    var preview by mutableStateOf<CastDockEdge?>(null)
        private set
    var draft by mutableStateOf<CastDockPoint?>(null)
        private set

    fun move(bounds: CastDockBounds, size: CastDockSize, start: IntOffset, dx: Float, dy: Float, density: Float) {
        val delta = CastDockPoint(dx.roundToInt(), dy.roundToInt())
        val next = bounds.clamp(CastDockPoint(start.x + delta.x, start.y + delta.y), size)
        preview = if (enabled) CastDockGeometry.candidate(bounds, size, next, delta, preview ?: anchor.edge.takeIf { draft == null }, density) else null
        draft = next
    }

    fun finish(bounds: CastDockBounds, size: CastDockSize) {
        draft?.let { point ->
            anchor = CastDockAnchor.at(bounds, size, point, preview)
            prefs.write(scope, wide, anchor)
        }
        cancel()
    }

    fun cancel() {
        preview = null
        draft = null
    }

    fun reset() {
        cancel()
        anchor = CastDockAnchor()
        prefs.reset(scope, wide)
    }

    fun toggleSnap() {
        enabled = !enabled
        prefs.snapEnabled = enabled
        if (!enabled) {
            anchor = anchor.copy(edge = null)
            prefs.write(scope, wide, anchor)
        }
    }
}

@Composable
internal fun peerToolbarBounds(width: Int, height: Int): CastDockBounds {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing.union(WindowInsets.systemGestures)
    val padding = with(density) { 6.dp.roundToPx() }
    return CastDockBounds(0, 0, width, height).inset(
        insets.getLeft(density, direction) + padding,
        insets.getTop(density) + padding,
        insets.getRight(density, direction) + padding,
        insets.getBottom(density) + padding,
    )
}

@Composable
internal fun peerToolbarPosition(dock: PeerToolbarDock, bounds: CastDockBounds, size: IntSize): () -> IntOffset {
    val settled = dock.anchor.place(bounds, size.toDockSize())
    val transition by animateIntOffsetAsState(
        targetValue = (dock.draft ?: settled).toOffset(),
        animationSpec = if (dock.draft != null || size == IntSize.Zero) snap()
            else DesktopMotionStyle.DOCK_SETTLE.spec(LocalDesktopChromeAppearance.current),
        label = "peerToolbarDock",
    )
    return { dock.draft?.toOffset() ?: transition }
}

@Composable
internal fun Modifier.peerToolbarDrag(
    dock: PeerToolbarDock,
    bounds: CastDockBounds,
    size: IntSize,
    position: () -> IntOffset,
    onDragging: (Boolean) -> Unit,
): Modifier {
    val density = LocalDensity.current.density
    val notify by rememberUpdatedState(onDragging)
    val locate by rememberUpdatedState(position)
    return pointerInput(dock, bounds, size, density) {
        var dx = 0f
        var dy = 0f
        var active = false
        var start = IntOffset.Zero
        fun finish(commit: Boolean) {
            if (!active) return
            active = false
            if (commit) dock.finish(bounds, size.toDockSize()) else dock.cancel()
            notify(false)
        }
        try {
            detectDragGestures(
                onDragStart = {
                    dx = 0f; dy = 0f
                    start = locate()
                    active = true
                    notify(true)
                },
                onDragEnd = { finish(commit = true) },
                onDragCancel = { finish(commit = false) },
            ) { change, amount ->
                change.consume()
                dx += amount.x; dy += amount.y
                dock.move(bounds, size.toDockSize(), start, dx, dy, density)
            }
        } finally {
            finish(commit = false)
        }
    }
}

/** Don't route toolbar clicks and its navigation keys down the video input path. */
internal class PeerToolbarHit {
    var focused by mutableStateOf(false)
    private var bounds: Rect? = null

    fun contains(x: Float, y: Float) = bounds?.contains(Offset(x, y)) == true

    fun clear() {
        focused = false
        bounds = null
    }

    fun bind(modifier: Modifier): Modifier = modifier
        .onGloballyPositioned { bounds = it.boundsInWindow() }
        .onFocusChanged { focused = it.hasFocus }
        .focusGroup()

    companion object {
        fun navigationKey(keyCode: Int) = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ESCAPE -> true
            else -> false
        }
    }
}

@Composable
internal fun PeerToolbarGrip(modifier: Modifier, accent: Boolean) {
    val label = stringResource(R.string.taskbar_fs_drag)
    val tint = if (accent) OpalPalette.AccentBlue else OpalPalette.TextSecondary
    Canvas(modifier.size(CastDockGeometry.TARGET_DP.dp).semantics { contentDescription = label }) {
        for (column in 0..1) for (row in 0..2) {
            drawCircle(tint, 1.5.dp.toPx(), Offset(size.width / 2 + (column - .5f) * 5.dp.toPx(), size.height / 2 + (row - 1) * 5.dp.toPx()))
        }
    }
}

private fun IntSize.toDockSize() = CastDockSize(width, height)
private fun CastDockPoint.toOffset() = IntOffset(x, y)
