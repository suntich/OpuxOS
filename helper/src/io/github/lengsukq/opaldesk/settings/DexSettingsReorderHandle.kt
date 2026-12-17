package io.github.lengsukq.opaldesk.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.ui.OpalPalette
import io.github.lengsukq.opaldesk.ui.OpalShapes
import io.github.lengsukq.opaldesk.ui.OpalText
import kotlinx.coroutines.delay

internal class DexSettingsReorderState(private val keys: List<String>) {
    data class Drag(val key: String, val position: Offset)

    private val centers = mutableStateMapOf<String, Float>()
    var drag by mutableStateOf<Drag?>(null)
        private set

    fun measure(key: String, coordinates: LayoutCoordinates) {
        val center = coordinates.localToRoot(Offset(0f, coordinates.size.height / 2f)).y
        if (center.isFinite()) centers[key] = center
    }

    fun start(key: String, point: Offset) {
        if (drag == null && keys.size > 1 && key in keys && point.x.isFinite() && point.y.isFinite())
            drag = Drag(key, point)
    }

    fun move(key: String, point: Offset) {
        if (drag?.key == key && point.x.isFinite() && point.y.isFinite()) drag = Drag(key, point)
    }

    fun cancel(key: String) {
        if (drag?.key == key) drag = null
    }

    fun candidate(): Pair<Int, Int>? {
        val current = drag ?: return null
        val source = keys.indexOf(current.key)
        val target = DexSettingsDragPolicy.targetIndex(source, current.position.y, keys.map { centers[it] ?: return null })
            ?: return null
        return (source to target).takeIf { source != target }
    }

    fun finish(key: String, viewport: Rect?): Pair<Int, Int>? {
        val current = drag?.takeIf { it.key == key } ?: return null
        val result = candidate().takeIf { viewport?.contains(current.position) == true }
        drag = null
        return result
    }
}

@Composable
internal fun DexSettingsDragAutoScroll(state: DexSettingsReorderState, scroll: ScrollState, viewport: Rect?) {
    val currentBounds by rememberUpdatedState(viewport)
    val edge = with(LocalDensity.current) { 42.dp.toPx() }
    val step = with(LocalDensity.current) { 11.dp.toPx() }
    LaunchedEffect(state, state.drag?.key, edge, step) {
        while (true) {
            val point = state.drag?.position ?: break
            val bounds = currentBounds
            val amount = if (bounds != null && point.x in bounds.left..bounds.right)
                DexSettingsDragPolicy.edgeScroll(point.y, bounds.top, bounds.bottom, edge, step) else 0f
            if (amount != 0f) scroll.scrollBy(amount)
            // A short delay also avoids a spin when already at the end of the list.
            delay(16)
        }
    }
}

@Composable
internal fun DexSettingsReorderHandle(
    id: String, label: String, enabled: Boolean, state: DexSettingsReorderState,
    viewport: Rect?, onDrop: (Int, Int) -> Unit,
) {
    var coordinates by remember(id) { mutableStateOf<LayoutCoordinates?>(null) }
    val latestViewport by rememberUpdatedState(viewport)
    val latestOnDrop by rememberUpdatedState(onDrop)
    val gesture = if (enabled) Modifier.pointerInput(id, state) {
        fun root(local: Offset) = coordinates?.takeIf { it.isAttached }?.localToRoot(local)
        try {
            detectDragGestures(
                onDragStart = { local -> root(local)?.let { point ->
                    if (latestViewport?.contains(point) == true) state.start(id, point)
                } },
                onDragEnd = { state.finish(id, latestViewport)?.let { (from, to) -> latestOnDrop(from, to) } },
                onDragCancel = { state.cancel(id) },
            ) { change, _ ->
                if (state.drag?.key == id) {
                    change.consume()
                    root(change.position)?.let { state.move(id, it) }
                }
            }
        } finally {
            state.cancel(id)
        }
    } else Modifier
    Box(Modifier.size(44.dp).clip(OpalShapes.compact)
        .background(if (state.drag?.key == id) OpalPalette.ChipActiveFill else OpalPalette.ChipFill)
        .semantics { contentDescription = label }
        .onGloballyPositioned { coordinates = it }
        .then(gesture), contentAlignment = Alignment.Center) {
        OpalText("≡", fontSize = 20.sp, color = if (enabled) OpalPalette.TextSecondary else OpalPalette.TextMuted)
    }
}
