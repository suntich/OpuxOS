package io.github.lengsukq.opaldesk.compositor

import io.github.lengsukq.opaldesk.input.FrameRatePolicy
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Native View container pairing [FixedBufferTextureView] (child 0) with a non-interactive sibling
 * [ImageView] freeze overlay (child 1) inside the same `AndroidView` host.
 *
 * `bridgeOverlayView` stays permanently at [View.INVISIBLE] (never [View.GONE], never `bringToFront()`)
 * so its laid-out `(0, 0, w, h)` bounds ALWAYS match `textureView` on Frame 0 of finger release
 * without triggering a `requestLayout()` pass on `AndroidViewHolder`.
 */
internal class WindowSurfaceContainerView(context: android.content.Context) : FrameLayout(context) {
    val textureView = FixedBufferTextureView(context)
    private val bridgeOverlayView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        setBackgroundColor(0xFF0E1118.toInt())
        visibility = View.INVISIBLE
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
    }

    @Volatile
    var isResizeBridgeShowing: Boolean = false
        private set

    // The native overlay owns its pristine frame until the fade has actually completed.
    var resizeBridgePreserveAspect: Boolean = false
        private set
    var resizeBridgeBitmap: Bitmap? = null
        private set

    init {
        addView(
            textureView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(
            bridgeOverlayView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = (right - left).coerceAtLeast(0)
        val h = (bottom - top).coerceAtLeast(0)
        textureView.layout(0, 0, w, h)
        bridgeOverlayView.layout(0, 0, w, h)
    }

    fun showResizeBridgeSync(bitmap: Bitmap, preserveAspect: Boolean = false) {
        if (bitmap.isRecycled) return
        bridgeOverlayView.animate().cancel()
        val w = width
        val h = height
        if (w > 0 && h > 0 && (bridgeOverlayView.width != w || bridgeOverlayView.height != h)) {
            bridgeOverlayView.measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
            bridgeOverlayView.layout(0, 0, w, h)
        }
        resizeBridgePreserveAspect = preserveAspect
        bridgeOverlayView.scaleType = if (preserveAspect) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.FIT_XY
        resizeBridgeBitmap = bitmap
        bridgeOverlayView.setImageBitmap(bitmap)
        bridgeOverlayView.alpha = 1f
        bridgeOverlayView.visibility = View.VISIBLE
        isResizeBridgeShowing = true
        invalidate()
    }

    fun fadeOutResizeBridge(durationMs: Long) {
        if (!isResizeBridgeShowing) return
        isResizeBridgeShowing = false
        if (bridgeOverlayView.visibility != View.VISIBLE) {
            resizeBridgeBitmap = null
            bridgeOverlayView.setImageDrawable(null)
            return
        }
        bridgeOverlayView.animate().cancel()
        bridgeOverlayView.animate()
            .alpha(0f)
            .setDuration(durationMs)
            .withEndAction {
                if (!isResizeBridgeShowing) {
                    bridgeOverlayView.visibility = View.INVISIBLE
                    bridgeOverlayView.alpha = 1f
                    resizeBridgeBitmap = null
                    bridgeOverlayView.setImageDrawable(null)
                }
            }
            .start()
    }

    fun clearResizeBridgeImmediately() {
        isResizeBridgeShowing = false
        bridgeOverlayView.animate().cancel()
        bridgeOverlayView.visibility = View.INVISIBLE
        bridgeOverlayView.alpha = 1f
        resizeBridgeBitmap = null
        bridgeOverlayView.setImageDrawable(null)
    }
}

/**
 * `TextureView` subclass that preserves the committed VirtualDisplay `SurfaceTexture` buffer size
 * across Android visibility/layout/resume transitions (preventing Android/OEM `TextureView`
 * internals from silently resetting `defaultBufferSize` back to view pixel dimensions and zooming
 * or clipping VirtualDisplay content).
 */
internal class FixedBufferTextureView(context: android.content.Context) : TextureView(context) {
    @Volatile
    private var targetBufferWidth: Int = 0

    @Volatile
    private var targetBufferHeight: Int = 0

    internal var hasCustomTopCropTransform: Boolean = false
    internal var lastAppliedCropPx: Int = 0
    internal var lastAppliedCropContentH: Int = 0
    internal var lastAppliedCropViewH: Int = 0

    fun requestedBufferSize(): String = "${targetBufferWidth}x${targetBufferHeight}"

    fun syncBufferSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val changed = (targetBufferWidth != w || targetBufferHeight != h)
        targetBufferWidth = w
        targetBufferHeight = h
        if (changed) {
            surfaceTexture?.setDefaultBufferSize(w, h)
        }
    }

    fun forceSyncBufferSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        targetBufferWidth = w
        targetBufferHeight = h
        surfaceTexture?.setDefaultBufferSize(w, h)
    }

    private fun reapplyBufferSize() {
        val w = targetBufferWidth
        val h = targetBufferHeight
        if (w > 0 && h > 0) {
            surfaceTexture?.setDefaultBufferSize(w, h)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        reapplyBufferSize()
        post { reapplyBufferSize() }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE) {
            reapplyBufferSize()
            post { reapplyBufferSize() }
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            reapplyBufferSize()
            post { reapplyBufferSize() }
        }
    }
}

internal fun resolveHostDisplayRefreshRate(view: TextureView): Float {
    val disp = view.display ?: return 60f
    val active = disp.mode?.refreshRate ?: disp.refreshRate
    return active.coerceIn(60f, FrameRatePolicy.MAX_TARGET.toFloat())
}
