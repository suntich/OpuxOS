package io.github.lengsukq.opalcast.ui

import android.view.View
import android.widget.FrameLayout
import io.github.lengsukq.opaldesk.window.CastDockAnchor
import io.github.lengsukq.opaldesk.window.CastDockBounds
import io.github.lengsukq.opaldesk.window.CastDockEdge
import io.github.lengsukq.opaldesk.window.CastDockGeometry
import io.github.lengsukq.opaldesk.window.CastDockPoint
import io.github.lengsukq.opaldesk.window.CastDockPreferences
import io.github.lengsukq.opaldesk.window.CastDockSize
import io.github.lengsukq.opaldesk.window.castDockViewBounds
import io.github.lengsukq.opaldesk.window.installCastDockGesture
import kotlin.math.roundToInt

internal class CastViewerDock(
    private val root: FrameLayout,
    private val expanded: View,
    private val collapsed: CastDockHandle,
    private val grip: View,
    private val onAutoCollapse: (Long) -> Unit,
) {
    private data class Drag(val bounds: CastDockBounds, val start: CastDockPoint, val size: CastDockSize,
        var point: CastDockPoint = start, var edge: CastDockEdge? = null)

    private val prefs = CastDockPreferences(root.context)
    private var wide: Boolean? = null
    private var anchor = CastDockAnchor()
    private var dragging: Drag? = null
    val enabled: Boolean get() = prefs.snapEnabled

    init {
        fun install(view: View, surface: View) {
            view.installCastDockGesture(
                onStart = { start(surface) },
                onMove = ::move,
                onDrop = ::drop,
                onCancel = ::cancel,
            )
        }
        install(grip, expanded)
        install(collapsed, collapsed)
        listOf(root, expanded, collapsed).forEach { view ->
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reflow() }
        }
    }

    fun reflow() {
        if (root.width <= 0 || root.height <= 0) return
        val bounds = castDockViewBounds(root)
        if (dragging?.bounds == bounds) return
        dragging = null
        clearPreview()
        val landscape = root.width > root.height
        if (wide != landscape) {
            wide = landscape
            anchor = prefs.read("viewer", landscape) ?: CastDockAnchor()
            if (!enabled) anchor = anchor.copy(edge = null)
        }
        position(bounds)
    }

    fun toggle() {
        prefs.snapEnabled = !enabled
        if (!enabled) anchor = anchor.copy(edge = null)
        wide?.let { prefs.write("viewer", it, anchor) }
        settle()
    }

    fun reset() {
        anchor = CastDockAnchor()
        wide?.let { prefs.reset("viewer", it) }
        settle()
    }

    fun containsPointer(x: Float, y: Float): Boolean {
        val view = if (expanded.visibility == View.VISIBLE) expanded else collapsed
        if (view.visibility != View.VISIBLE) return false
        val location = IntArray(2).also(view::getLocationInWindow)
        return x >= location[0] && x < location[0] + view.width && y >= location[1] && y < location[1] + view.height
    }

    private fun start(surface: View): Boolean {
        val bounds = castDockViewBounds(root)
        val size = CastDockSize(surface.width, surface.height)
        val point = bounds.clamp(CastDockPoint(surface.x.roundToInt(), surface.y.roundToInt()), size)
        dragging = Drag(bounds, point, size, edge = anchor.edge)
        listOf(expanded, collapsed).forEach { it.animate().cancel() }
        onAutoCollapse(60_000L)
        return true
    }

    private fun move(delta: CastDockPoint) {
        val drag = dragging ?: return
        val surface = if (expanded.visibility == View.VISIBLE) expanded else collapsed
        drag.point = drag.bounds.clamp(CastDockPoint(drag.start.x + delta.x, drag.start.y + delta.y), drag.size)
        drag.edge = if (enabled) CastDockGeometry.candidate(
            drag.bounds, drag.size, drag.point, delta, drag.edge, root.resources.displayMetrics.density,
        ) else null
        collapsed.isActivated = drag.edge != null
        collapsed.invalidate()
        grip.isSelected = drag.edge != null
        place(surface, drag.point, animate = false)
    }

    private fun drop() {
        val drag = dragging ?: return
        anchor = CastDockAnchor.at(drag.bounds, drag.size, drag.point, drag.edge)
        wide?.let { prefs.write("viewer", it, anchor) }
        settle()
    }

    private fun cancel() = settle()

    private fun settle() {
        dragging = null
        clearPreview()
        position(castDockViewBounds(root), animate = true)
        onAutoCollapse(5_000L)
    }

    private fun clearPreview() {
        collapsed.isActivated = false
        collapsed.invalidate()
        grip.isSelected = false
    }

    private fun position(bounds: CastDockBounds, animate: Boolean = false) {
        collapsed.edge = anchor.edge
        listOf(expanded, collapsed).forEach { view ->
            if (view.width <= 0 || view.height <= 0) return@forEach
            place(view, anchor.place(bounds, CastDockSize(view.width, view.height)), animate)
        }
    }

    private fun place(view: View, point: CastDockPoint, animate: Boolean) {
        val x = (point.x - view.left).toFloat()
        val y = (point.y - view.top).toFloat()
        if (animate && view.visibility == View.VISIBLE) {
            view.animate().translationX(x).translationY(y).setDuration(CastDockGeometry.SETTLE_MS).start()
        } else {
            view.translationX = x
            view.translationY = y
        }
    }
}
