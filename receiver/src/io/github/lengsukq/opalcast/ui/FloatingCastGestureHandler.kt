package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.window.CastReceiverDensity
import android.annotation.SuppressLint
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.github.lengsukq.opalcast.policy.FloatingGeometry
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Drag, resize, bubble-pill touch gesture handlers and aspect-ratio window sizing math
 * for [FloatingCastService].
 */
internal object FloatingCastGestureHandler {
    @SuppressLint("ClickableViewAccessibility")
    fun installResizeListener(
        grip: View,
        getLayoutParams: () -> WindowManager.LayoutParams?,
        getRootView: () -> View?,
        getDisplayMetrics: () -> DisplayMetrics,
        isMirrorMode: () -> Boolean,
        getMirrorVideoSize: () -> Pair<Int, Int>,
        getChromeHeightPx: () -> Int,
        onSizeChanged: (Int, Int) -> Unit,
        onUpdateLayout: (View, WindowManager.LayoutParams) -> Unit,
        onResizeFinished: () -> Unit,
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var startW = 0
        var startH = 0
        grip.setOnTouchListener { _, ev ->
            val lp = getLayoutParams() ?: return@setOnTouchListener false
            val rv = getRootView() ?: return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startW = lp.width
                    startH = lp.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dm = getDisplayMetrics()
                    val clamped = if (isMirrorMode()) {
                        val (vw, vh) = getMirrorVideoSize()
                        FloatingGeometry.clampAspectLockedResizeSize(
                            startW + (ev.rawX - downRawX).roundToInt(),
                            startH + (ev.rawY - downRawY).roundToInt(),
                            vw,
                            vh,
                            getChromeHeightPx(),
                            dm.widthPixels,
                            dm.heightPixels,
                            dm.density,
                        )
                    } else {
                        FloatingGeometry.clampResizeSize(
                            startW + (ev.rawX - downRawX).roundToInt(),
                            startH + (ev.rawY - downRawY).roundToInt(),
                            dm.widthPixels,
                            dm.heightPixels,
                            dm.density,
                        )
                    }
                    lp.width = clamped.width
                    lp.height = clamped.height
                    onSizeChanged(lp.width, lp.height)
                    onUpdateLayout(rv, lp)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    onResizeFinished()
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun installBubbleTouchListener(
        pill: View,
        bLp: WindowManager.LayoutParams,
        slop: Int,
        getDisplayMetrics: () -> DisplayMetrics,
        onUpdateLayout: (View, WindowManager.LayoutParams) -> Unit,
        onExpandFromBubble: () -> Unit,
    ) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        pill.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = bLp.x
                    startY = bLp.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).roundToInt()
                    val dy = (ev.rawY - downY).roundToInt()
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged) {
                        val dm = getDisplayMetrics()
                        val clamped = FloatingGeometry.clampBubblePosition(
                            startX + dx,
                            startY + dy,
                            dm.widthPixels,
                            dm.heightPixels,
                            dm.density,
                        )
                        bLp.x = clamped.x
                        bLp.y = clamped.y
                        onUpdateLayout(pill, bLp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) onExpandFromBubble()
                    true
                }
                else -> false
            }
        }
    }

    fun computeStreamSpecForView(viewW: Int, viewH: Int, density: Float): Triple<Int, Int, Int> =
        CastReceiverDensity.floatingSpec(viewW, viewH, density)
}
