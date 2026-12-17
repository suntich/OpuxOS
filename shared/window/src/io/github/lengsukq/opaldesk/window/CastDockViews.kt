package io.github.lengsukq.opaldesk.window

import android.annotation.SuppressLint
import android.graphics.Insets
import android.graphics.Rect
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.roundToInt

internal fun View.castDockDp(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()

/** Viewer bounds are local to the video page; system overlays use the current display's bounds. */
@Suppress("DEPRECATION")
internal fun castDockViewBounds(view: View): CastDockBounds {
    val full = CastDockBounds(0, 0, view.width, view.height)
    val inset = view.castDockDp(6)
    if (Build.VERSION.SDK_INT >= 30) {
        return full.withSafeInsets(view.rootWindowInsets, inset)
    }
    val top = if (Build.VERSION.SDK_INT >= 23) view.rootWindowInsets?.stableInsetTop ?: 0 else 0
    return full.inset(inset, maxOf(top, inset), inset, inset)
}

internal fun castDockOverlayBounds(view: View, windowManager: WindowManager?): CastDockBounds {
    if (Build.VERSION.SDK_INT >= 30 && windowManager != null) {
        val metrics = runCatching { windowManager.maximumWindowMetrics }.getOrNull()
        if (metrics != null) {
            val full = CastDockBounds(0, 0, metrics.bounds.width(), metrics.bounds.height())
            return full.withSafeInsets(metrics.windowInsets, view.castDockDp(8), view.rootWindowInsets)
        }
    }
    val dm = view.resources.displayMetrics
    val frame = Rect().also(view::getWindowVisibleDisplayFrame)
    val full = CastDockBounds(0, 0, dm.widthPixels, dm.heightPixels)
    val inset = view.castDockDp(8)
    if (frame.width() <= 0 || frame.height() <= 0) return full.inset(inset, inset, inset, inset)
    return full.inset(
        frame.left.coerceAtLeast(0) + inset,
        frame.top.coerceAtLeast(0) + inset,
        (dm.widthPixels - frame.right).coerceAtLeast(0) + inset,
        (dm.heightPixels - frame.bottom).coerceAtLeast(0) + inset,
    )
}

@android.annotation.TargetApi(30)
private fun CastDockBounds.withSafeInsets(base: WindowInsets?, padding: Int, actual: WindowInsets? = base): CastDockBounds {
    val bars = base?.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        ?: Insets.NONE
    val gestures = base?.getInsets(WindowInsets.Type.systemGestures()) ?: Insets.NONE
    val ime = actual?.getInsets(WindowInsets.Type.ime()) ?: Insets.NONE
    val safe = Insets.max(Insets.max(bars, gestures), ime)
    return inset(safe.left + padding, safe.top + padding, safe.right + padding, safe.bottom + padding)
}

/** Local View drag; a click, a drag, and a cancelled stream are mutually exclusive. */
@SuppressLint("ClickableViewAccessibility")
internal fun View.installCastDockGesture(
    onStart: () -> Boolean,
    onMove: (CastDockPoint) -> Unit,
    onDrop: () -> Unit,
    onCancel: () -> Unit,
) {
    val slop = ViewConfiguration.get(context).scaledTouchSlop
    var pointer = -1
    var downX = 0f
    var downY = 0f
    var dragging = false
    var crossedSlop = false
    fun finish(): Boolean {
        if (pointer == -1) return false
        pointer = -1
        parent?.requestDisallowInterceptTouchEvent(false)
        val wasDragging = dragging
        dragging = false
        return wasDragging
    }
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.buttonState != 0 && event.buttonState and MotionEvent.BUTTON_PRIMARY == 0) {
                    return@setOnTouchListener false
                }
                pointer = event.getPointerId(0)
                downX = event.rawX
                downY = event.rawY
                dragging = false
                crossedSlop = false
                parent?.requestDisallowInterceptTouchEvent(true)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointer == -1 || event.getPointerId(0) != pointer) return@setOnTouchListener false
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!crossedSlop && dx * dx + dy * dy > slop * slop) {
                    crossedSlop = true
                    dragging = onStart()
                }
                if (dragging) onMove(CastDockPoint(dx.roundToInt(), dy.roundToInt()))
                true
            }
            MotionEvent.ACTION_UP -> {
                if (pointer == -1) return@setOnTouchListener false
                if (finish()) onDrop() else if (!crossedSlop) view.performClick()
                true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == pointer && finish()) onCancel()
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (finish()) onCancel()
                true
            }
            else -> pointer != -1
        }
    }
}
