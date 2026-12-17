package io.github.lengsukq.opaldesk.bar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import io.github.lengsukq.opaldesk.ui.ChromeGlyph
import io.github.lengsukq.opaldesk.ui.OpalGlyphIcon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Stable component IDs, not positions: moved and recovery buttons retain their overrides. */
internal fun dockActionGlyph(id: String, stageMode: Boolean = false): ChromeGlyph? = when (id) {
    BarComponentId.APPS -> ChromeGlyph.APPS_GRID
    BarComponentId.SEARCH -> ChromeGlyph.SEARCH
    BarComponentId.CONTROL -> ChromeGlyph.CONTROL_CENTER
    BarComponentId.SETTINGS -> ChromeGlyph.SETTINGS
    BarComponentId.SHELF -> ChromeGlyph.FILE_SHELF
    BarComponentId.KEYBOARD -> ChromeGlyph.KEYBOARD
    BarComponentId.NOTIFICATION -> ChromeGlyph.NOTIFICATIONS
    BarComponentId.TILE -> ChromeGlyph.TILE_LEFT
    BarComponentId.DESKTOP -> ChromeGlyph.HOME_DESKTOP
    BarComponentId.EXPOSE -> if (stageMode) ChromeGlyph.HOME_DESKTOP else ChromeGlyph.EXPOSE
    BarComponentId.COLLAPSE -> ChromeGlyph.CHEVRON_DOWN
    else -> null // Pinned/running app artwork and widget content belong to their providers.
}

@Composable
internal fun rememberDockIcons(useSlotOverride: Boolean = true): BarIconPreferences {
    val context = LocalContext.current
    val appearance by remember(context) { TopBarAppearanceStore.observe(context) }.collectAsState()
    return workspaceBarIcons(appearance.icons, useSlotOverride)
}

internal val LocalSlotBarIconStyle = androidx.compose.runtime.compositionLocalOf<BarIconStyle?> { null }

@Composable
internal fun workspaceBarIcons(shared: BarIconPreferences, useSlotOverride: Boolean = true): BarIconPreferences {
    val preset = LocalSlotBarIconStyle.current.takeIf { useSlotOverride } ?: io.github.lengsukq.opaldesk.widgets.LocalCommunityAppearance.current?.icons
    return remember(preset, shared) { preset?.let(::BarIconPreferences) ?: shared }
}

@Composable
internal fun DockActionIcon(
    id: String,
    icons: BarIconPreferences,
    tint: Color,
    size: Dp,
    stageMode: Boolean = false,
) {
    val glyph = dockActionGlyph(id, stageMode) ?: return
    BarActionIcon(glyph, icons.style(BarKind.DOCK, id), tint, size)
}

private const val GRID = 24f
private val contour = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** A visual only. The owning bar retains its gestures, selection tint, badge and semantics. */
@Composable
internal fun BarActionIcon(
    glyph: ChromeGlyph,
    style: BarIconStyle,
    tint: Color,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (glyph == ChromeGlyph.NOTIFICATIONS && style != BarIconStyle.CLASSIC) {
        BarNotificationIcon(style, tint, size, modifier)
        return
    }
    val art = remember(glyph, style) {
        if (style == BarIconStyle.CLASSIC) null else actionArtwork(glyph, style)
    }
    if (art == null) {
        if (modifier == Modifier) OpalGlyphIcon(glyph, tint, size)
        else Box(modifier.size(size), contentAlignment = Alignment.Center) { OpalGlyphIcon(glyph, tint, size) }
        return
    }
    Canvas(modifier.size(size)) {
        val side = this.size.minDimension
        translate((this.size.width - side) / 2, (this.size.height - side) / 2) {
            scale(side / GRID, pivot = Offset.Zero) {
                if (!art.wash.isEmpty) drawPath(art.wash, tint, alpha = .38f)
                if (!art.fill.isEmpty) drawPath(art.fill, tint)
                if (!art.line.isEmpty) drawPath(art.line, tint, style = contour)
            }
        }
    }
}

/** Negative spaces reveal the actual glass, never a guessed background color. */
private class Artwork(style: BarIconStyle) {
    val line = Path()
    val fill = Path().apply { fillType = PathFillType.EvenOdd }
    val wash = Path()
    val solid = style == BarIconStyle.SOLID
    val duo = style == BarIconStyle.DUO
    val body get() = if (solid) fill else line
}

private fun actionArtwork(glyph: ChromeGlyph, style: BarIconStyle): Artwork? {
    val art = Artwork(style)
    with(art) {
        when (glyph) {
            ChromeGlyph.APPS_GRID -> apps()
            ChromeGlyph.SEARCH -> search()
            ChromeGlyph.CONTROL_CENTER -> controls()
            ChromeGlyph.SETTINGS -> settings()
            ChromeGlyph.FILE_SHELF -> shelf()
            ChromeGlyph.KEYBOARD -> keyboard()
            ChromeGlyph.TILE_LEFT -> tiling()
            ChromeGlyph.HOME_DESKTOP -> desktop()
            ChromeGlyph.EXPOSE -> overview()
            ChromeGlyph.CHEVRON_DOWN -> collapse()
            else -> return null
        }
    }
    return art
}

private fun Path.box(left: Float, top: Float, width: Float, height: Float, radius: Float) =
    addRoundRect(RoundRect(Rect(left, top, left + width, top + height), CornerRadius(radius)))

private fun Path.dot(cx: Float, cy: Float, radius: Float) =
    addOval(Rect(Offset(cx, cy), radius))

private fun Path.segment(x: Float, y: Float, endX: Float, endY: Float) {
    moveTo(x, y)
    lineTo(endX, endY)
}

private fun Artwork.apps() {
    // Round tiles, a displaced diamond or alternating dots distinguish the launcher from overview.
    if (duo) {
        fill.box(2f, 2f, 8.8f, 8.8f, 2.8f)
        wash.dot(17.6f, 6.4f, 4.4f)
        wash.dot(6.4f, 17.6f, 4.4f)
        fill.box(13.2f, 13.2f, 8.8f, 8.8f, 2.8f)
    } else if (solid) {
        fill.box(2f, 2f, 8.5f, 8.5f, 2.5f)
        fill.box(2f, 13.5f, 8.5f, 8.5f, 2.5f)
        fill.box(13.5f, 13.5f, 8.5f, 8.5f, 2.5f)
        fill.moveTo(16.4f, 2.1f)
        fill.quadraticTo(17.6f, .9f, 18.8f, 2.1f)
        fill.lineTo(22f, 5.3f)
        fill.quadraticTo(23.2f, 6.5f, 22f, 7.7f)
        fill.lineTo(18.8f, 10.9f)
        fill.quadraticTo(17.6f, 12.1f, 16.4f, 10.9f)
        fill.lineTo(13.2f, 7.7f)
        fill.quadraticTo(12f, 6.5f, 13.2f, 5.3f)
        fill.close()
    } else {
        repeat(4) { line.box(3f + it % 2 * 11f, 3f + it / 2 * 11f, 7f, 7f, 2.5f) }
    }
}

private fun Artwork.search() {
    if (solid) {
        // One silhouette: two translucent strokes would produce a dark seam on the handle.
        fill.arcTo(Rect(Offset(10.2f, 10.2f), 8.4f), 57.65f, 334.7f, true)
        fill.lineTo(22f, 19.4f)
        fill.cubicTo(23.7f, 21.1f, 21.1f, 23.7f, 19.4f, 22f)
        fill.close()
        fill.dot(10.2f, 10.2f, 5.1f)
    } else {
        if (duo) wash.dot(10.5f, 10.5f, 7.4f)
        line.dot(10.5f, 10.5f, 7.4f)
        line.segment(15.8f, 15.8f, 21f, 21f)
        if (duo) {
            line.moveTo(6.7f, 10f)
            line.cubicTo(6.9f, 8.4f, 8.3f, 6.9f, 10f, 6.7f)
        }
    }
}

private fun Artwork.controls() {
    repeat(2) { row ->
        val y = 7f + row * 10f
        val x = if (row == 0) 7f else 17f
        when {
            solid -> {
                fill.box(1.5f, y - 4.1f, 21f, 8.2f, 4.1f)
                fill.dot(x, y, 2.1f)
            }
            duo -> {
                wash.box(1.5f, y - 4.1f, 21f, 8.2f, 4.1f)
                fill.dot(x, y, 3.3f)
            }
            else -> {
                line.box(2.6f, y - 3.2f, 18.8f, 6.4f, 3.2f)
                fill.dot(x, y, 1.45f)
            }
        }
    }
}

private fun Artwork.settings() {
    // Eight soft lobes; leave a large, open hub at the Dock's minimum 17dp glyph size.
    fun at(turn: Int, radius: Float): Offset {
        val angle = PI * turn / 16
        return Offset(12f + radius * cos(angle).toFloat(), 12f + radius * sin(angle).toFloat())
    }
    body.moveTo(21.8f, 12f)
    repeat(8) { tooth ->
        val start = tooth * 4
        val a = at(start + 1, 9.8f)
        val b = at(start + 1, 7.7f)
        val c = at(start + 2, 7.7f)
        val d = at(start + 3, 7.7f)
        val e = at(start + 3, 9.8f)
        val f = at(start + 4, 9.8f)
        body.cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
        body.cubicTo(d.x, d.y, e.x, e.y, f.x, f.y)
    }
    body.close()
    if (duo) {
        wash.addPath(body)
        fill.dot(12f, 12f, 3.5f)
        fill.dot(12f, 12f, 1.25f)
    } else body.dot(12f, 12f, if (solid) 3.8f else 3.2f)
}

private fun Artwork.shelf() {
    if (solid) {
        fill.box(5f, 2f, 14f, 2.5f, 1.25f)
        fill.box(3f, 6.3f, 18f, 2.5f, 1.25f)
        fill.box(1.6f, 10.6f, 20.8f, 10.7f, 3.2f)
        fill.box(8.6f, 13.5f, 6.8f, 2.2f, 1.1f)
    } else {
        line.segment(7.5f, 3f, 16.5f, 3f)
        line.segment(5f, 6.8f, 19f, 6.8f)
        if (duo) wash.box(2.5f, 10.6f, 19f, 10f, 3f)
        line.box(2.5f, 10.6f, 19f, 10f, 3f)
        line.segment(9.7f, 14.5f, 14.3f, 14.5f)
    }
}

private fun Artwork.keyboard() {
    if (duo) wash.box(2.3f, 4.7f, 19.4f, 14.6f, 3.2f)
    if (solid) fill.box(1f, 4f, 22f, 16f, 3.5f)
    else line.box(2.3f, 4.7f, 19.4f, 14.6f, 3.2f)
    repeat(4) { fill.box(4.85f + it * 4f, 8.3f, 2.3f, 2.4f, .75f) }
    fill.box(6.6f, 13.3f, 10.8f, 2.1f, 1f)
}

private fun Artwork.tiling() {
    if (solid) {
        fill.box(1.5f, 3.5f, 9.3f, 17f, 2.8f)
        fill.box(13.2f, 3.5f, 9.3f, 17f, 2.8f)
    } else {
        if (duo) wash.box(2.5f, 4.5f, 9.5f, 15f, 2.4f)
        line.box(2.5f, 4.5f, 19f, 15f, 3f)
        line.segment(12f, 4.5f, 12f, 19.5f)
    }
}

private fun Artwork.desktop() {
    if (solid) {
        fill.box(1.5f, 2.8f, 21f, 14.7f, 3f)
        fill.box(4.7f, 6f, 3.4f, 3.4f, 1.1f)
        fill.box(6.3f, 19.3f, 11.4f, 2.2f, 1.1f)
    } else {
        if (duo) wash.box(2.5f, 3.5f, 19f, 13.3f, 2.8f)
        line.box(2.5f, 3.5f, 19f, 13.3f, 2.8f)
        fill.box(5.4f, 6.4f, 3.2f, 3.2f, 1f)
        line.segment(7.2f, 20.7f, 16.8f, 20.7f)
    }
}

private fun Artwork.overview() {
    if (solid) {
        fill.box(1.5f, 3f, 10.5f, 18f, 2.5f)
        fill.box(14.1f, 3f, 8.4f, 7.8f, 2.2f)
        fill.box(14.1f, 13.2f, 8.4f, 7.8f, 2.2f)
    } else {
        if (duo) wash.box(2.5f, 4f, 9f, 16f, 2.4f)
        line.box(2.5f, 4f, 9f, 16f, 2.4f)
        line.box(15.5f, 4f, 6f, 6f, 1.8f)
        line.box(15.5f, 14f, 6f, 6f, 1.8f)
    }
}

private fun Artwork.collapse() {
    if (solid) {
        fill.moveTo(4f, 10f)
        fill.cubicTo(2f, 8f, 5f, 5f, 7f, 7f)
        fill.lineTo(12f, 12f)
        fill.lineTo(17f, 7f)
        fill.cubicTo(19f, 5f, 22f, 8f, 20f, 10f)
        fill.lineTo(13.5f, 16.5f)
        fill.quadraticTo(12f, 18f, 10.5f, 16.5f)
        fill.close()
    } else {
        if (duo) wash.dot(12f, 12f, 10.5f)
        line.segment(5.6f, 9f, 12f, 15.4f)
        line.lineTo(18.4f, 9f)
    }
}
