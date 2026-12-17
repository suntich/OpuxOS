package io.github.lengsukq.opalcast.ui

import android.content.Context
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opaldesk.l10n.packString
import io.github.lengsukq.opaldesk.window.CastDockAnchor
import io.github.lengsukq.opaldesk.window.CastDockBounds
import io.github.lengsukq.opaldesk.window.CastDockPoint
import io.github.lengsukq.opaldesk.window.CastDockSize
import io.github.lengsukq.opaldesk.window.castDockDp
import io.github.lengsukq.opaldesk.window.castDockViewBounds
import io.github.lengsukq.opaldesk.window.installCastDockGesture
import kotlin.math.roundToInt

/** A viewer-local overlay, never a child of the SurfaceView or a remote window. */
internal class CastPerformanceHud(
    private val root: FrameLayout,
    private val exitRow: View,
) : TextView(root.context) {
    private val preferences = context.getSharedPreferences("cast_performance_hud", Context.MODE_PRIVATE)
    private val initial = CastDockAnchor(1f, 0f)
    private var anchor = CastDockAnchor(
        preferences.getFloat("x", initial.x), preferences.getFloat("y", initial.y)
    ).takeIf { it.x in 0f..1f && it.y in 0f..1f } ?: initial
    private val size get() = CastDockSize(width, height)
    private var drag: Drag? = null
    private var previousTap: Long? = null

    private data class Drag(val bounds: CastDockBounds, val origin: CastDockPoint)

    init {
        setTextColor(0xFFE8EDF5.toInt())
        textSize = 12f
        typeface = Typeface.MONOSPACE
        background = OpalCastTheme.videoChromeSurface(context, 18)
        setPadding(castDockDp(12), castDockDp(8), castDockDp(12), castDockDp(8))
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        minHeight = castDockDp(48)
        visibility = GONE
        isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = context.packString(R.string.workspace_hud_hint)
        setOnClickListener {
            val now = SystemClock.uptimeMillis()
            val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val doubleTap = previousTap?.let { now - it <= ViewConfiguration.getDoubleTapTimeout() } == true
            if (doubleTap || accessibility.isTouchExplorationEnabled) commit(initial)
            else previousTap = now
        }
        installCastDockGesture(
            onStart = {
                previousTap = null
                drag = Drag(safeBounds(), point())
                true
            },
            onMove = { delta ->
                drag?.let { move(it.bounds, it.origin, delta) }
            },
            onDrop = { drag?.let { storePoint(it.bounds) } },
            onCancel = { drag = null; reflow() },
        )
        setOnGenericMotionListener { _, _ -> true }
        setOnKeyListener { _, code, event -> handleKey(code, event) }
        for (view in listOf(root, exitRow, this)) {
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reflow() }
        }
        setOnApplyWindowInsetsListener { view, insets ->
            reflow()
            view.onApplyWindowInsets(insets)
        }
    }

    fun showHud(visible: Boolean) {
        visibility = if (visible) VISIBLE else GONE
        if (visible) reflow() else {
            drag = null
            previousTap = null
        }
    }

    private fun safeBounds(): CastDockBounds {
        val bounds = castDockViewBounds(root)
        val clearance = exitRow.bottom + castDockDp(6)
        return bounds.inset(0, clearance - bounds.top, 0, 0)
    }

    private fun reflow() {
        if (visibility != VISIBLE || root.width <= 0 || root.height <= 0) return
        val bounds = safeBounds()
        if (maxWidth != bounds.width) maxWidth = bounds.width
        if (maxHeight != bounds.height) maxHeight = bounds.height
        if (drag?.bounds != bounds) drag = null
        // Live telemetry can change text width mid-drag. Keep the grabbed origin stable.
        place(if (drag != null) bounds.clamp(point(), size) else anchor.place(bounds, size))
    }

    private fun point() = CastDockPoint(x.roundToInt(), y.roundToInt())

    private fun place(point: CastDockPoint) {
        x = point.x.toFloat()
        y = point.y.toFloat()
    }

    private fun move(bounds: CastDockBounds, origin: CastDockPoint, delta: CastDockPoint) {
        place(bounds.clamp(CastDockPoint(origin.x + delta.x, origin.y + delta.y), size))
    }

    private fun storePoint(bounds: CastDockBounds) {
        val next = CastDockAnchor.at(bounds, size, point())
        commit(next.copy(x = if (width >= bounds.width) anchor.x else next.x,
            y = if (height >= bounds.height) anchor.y else next.y))
    }

    private fun commit(next: CastDockAnchor) {
        drag = null
        previousTap = null
        if (anchor != next) {
            anchor = next
            preferences.edit().putFloat("x", next.x).putFloat("y", next.y).apply()
        }
        reflow()
    }

    private fun handleKey(code: Int, event: KeyEvent): Boolean {
        val step = castDockDp(12)
        val delta = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> CastDockPoint(-step, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> CastDockPoint(step, 0)
            KeyEvent.KEYCODE_DPAD_UP -> CastDockPoint(0, -step)
            KeyEvent.KEYCODE_DPAD_DOWN -> CastDockPoint(0, step)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MOVE_HOME -> {
                if (event.action == KeyEvent.ACTION_UP) commit(initial)
                return true
            }
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && drag == null) {
            val bounds = safeBounds()
            move(bounds, point(), delta)
            storePoint(bounds)
        }
        return true
    }
}
