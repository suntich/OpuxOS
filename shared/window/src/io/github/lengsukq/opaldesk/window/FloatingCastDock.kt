package io.github.lengsukq.opaldesk.window

import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Receiver presentation only. The existing TextureView stays attached; the owner keeps its
 * session, stream spec, keyboard policy, and instance/connection ownership.
 */
internal class FloatingCastDock(
    private val root: LinearLayout,
    private val texture: TextureView,
    private val header: View,
    private val resizeGrip: View,
    private val scope: String,
    restoreLabel: String,
    private val windowManager: () -> WindowManager?,
    private val params: () -> WindowManager.LayoutParams?,
    private val update: (View, WindowManager.LayoutParams) -> Unit,
    private val canStartDrag: () -> Boolean,
    private val onBeforeDock: () -> Unit,
    private val onNormalPosition: (CastDockPoint) -> Unit,
    private val onRestored: () -> Unit,
) {
    private data class NormalPose(val anchor: CastDockAnchor, val size: CastDockSize)
    private data class Drag(
        val bounds: CastDockBounds,
        val start: CastDockPoint,
        val size: CastDockSize,
        var candidate: CastDockEdge?,
    )

    private val prefs = CastDockPreferences(root.context)
    private val body = texture.parent as FrameLayout
    private val hint = View(root.context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
        background = GradientDrawable().apply {
            cornerRadius = root.castDockDp(18).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(root.castDockDp(2).coerceAtLeast(1), 0xCC2387F7.toInt())
        }
    }
    private val grip = TextView(root.context).apply {
        contentDescription = restoreLabel
        text = "↗"
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        setPadding(0, 0, 0, root.castDockDp(4))
        textSize = 18f
        // Translucent affordance only; the real touchable window is measured to the card.
        setTextColor(Color.WHITE)
        setShadowLayer(3f, 0f, 1f, Color.BLACK)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        visibility = View.GONE
        setOnClickListener { restore() }
    }
    private var lastBounds: CastDockBounds? = null
    private var normal: NormalPose? = null
    private var cardAnchor: CastDockAnchor? = null
    private val hiddenChrome = linkedMapOf<View, Int>()
    private var drag: Drag? = null
    private var pendingLayout = false
    private var video = CastDockSize(1080, 1920)
    private val previousTransform = Matrix()
    private val frameLayout = Runnable {
        pendingLayout = false
        if (root.isAttachedToWindow) params()?.let { update(root, it) }
    }

    val compact: Boolean get() = cardAnchor != null
    val moving: Boolean get() = drag != null

    init {
        val overlayParams = { FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT) }
        body.addView(hint, overlayParams())
        body.addView(grip, overlayParams())
        listOf(header, grip).forEach {
            it.installCastDockGesture(::begin, ::move, ::drop, ::cancel)
        }
        grip.setOnGenericMotionListener { _, _ -> compact }
        root.setOnApplyWindowInsetsListener { view, insets ->
            onDisplayChanged()
            view.onApplyWindowInsets(insets)
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshBounds() }
        texture.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateTextureFit() }
    }

    fun onNormalGeometryChanged() {
        if (compact || moving) return
        val lp = params() ?: return
        val bounds = castDockOverlayBounds(root, windowManager())
        val size = CastDockSize(lp.width, lp.height)
        normal = NormalPose(CastDockAnchor.at(bounds, size, CastDockPoint(lp.x, lp.y)), size)
    }

    fun updateVideoSize(width: Int, height: Int) {
        video = CastDockSize(width, height)
        if (compact && !moving) placeCompact(animate = false)
    }

    /** Use before a new session starts (even for the same service) to clear presentation state. */
    fun resetForSession() {
        cancel()
        if (compact) restore()
        grip.animate().cancel()
    }

    fun onDisplayChanged() {
        root.post { refreshBounds() }
    }

    fun release() {
        drag = null
        root.removeCallbacks(frameLayout)
        pendingLayout = false
        grip.animate().cancel()
    }

    private fun begin(): Boolean {
        if (!canStartDrag()) return false
        val lp = params() ?: return false
        val bounds = castDockOverlayBounds(root, windowManager())
        val size = CastDockSize(lp.width, lp.height)
        val point = bounds.clamp(CastDockPoint(lp.x, lp.y), size)
        drag = Drag(bounds, point, size, cardAnchor?.edge)
        return true
    }

    private fun move(delta: CastDockPoint) {
        val moving = drag ?: return
        val lp = params() ?: return
        val point = moving.bounds.clamp(CastDockPoint(moving.start.x + delta.x, moving.start.y + delta.y), moving.size)
        moving.candidate = if (prefs.snapEnabled) CastDockGeometry.candidate(
            moving.bounds, moving.size, point, delta, moving.candidate, root.resources.displayMetrics.density,
        ) else null
        lp.x = point.x
        lp.y = point.y
        hint.visibility = if (moving.candidate != null && !compact) View.VISIBLE else View.GONE
        if (!pendingLayout) {
            pendingLayout = true
            root.postOnAnimation(frameLayout)
        }
    }

    private fun drop() {
        val moving = drag ?: return
        val lp = params() ?: return
        drag = null
        hint.visibility = View.GONE
        val destination = CastDockPoint(lp.x, lp.y)
        val edge = moving.candidate
        when {
            edge != null && prefs.snapEnabled -> dock(moving, destination, edge)
            compact -> restore(destination, moving.size)
            else -> {
                rememberNormal(moving.bounds, moving.size, destination)
                onRestored()
            }
        }
    }

    private fun cancel() {
        val moving = drag ?: return
        drag = null
        hint.visibility = View.GONE
        place(moving.start, moving.size)
    }

    private fun dock(moving: Drag, destination: CastDockPoint, edge: CastDockEdge) {
        if (!compact) {
            val stored = CastDockAnchor.at(moving.bounds, moving.size, moving.start)
            normal = NormalPose(stored, moving.size)
            onBeforeDock()
            texture.getTransform(previousTransform)
            for (index in 0 until root.childCount) {
                val child = root.getChildAt(index)
                if (child !== body) hiddenChrome[child] = child.visibility
            }
            if (resizeGrip.parent === body) hiddenChrome[resizeGrip] = resizeGrip.visibility
            hiddenChrome.keys.forEach { it.visibility = View.GONE }
        }
        val size = CastDockGeometry.previewSize(moving.bounds, video, root.resources.displayMetrics.density)
        val aligned = CastDockGeometry.recenter(destination, moving.size, size)
        cardAnchor = CastDockAnchor.at(moving.bounds, size, aligned, edge)
        val secure = (params()?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0
        grip.setBackgroundColor(if (secure) 0xFF222735.toInt() else Color.TRANSPARENT)
        grip.visibility = View.VISIBLE
        placeCompact(animate = true)
    }

    private fun placeCompact(animate: Boolean) {
        val anchor = cardAnchor ?: return
        val bounds = castDockOverlayBounds(root, windowManager())
        val size = CastDockGeometry.previewSize(bounds, video, root.resources.displayMetrics.density)
        place(anchor.place(bounds, size), size)
        updateTextureFit()
        if (animate) {
            grip.animate().cancel()
            grip.alpha = .72f
            grip.animate().alpha(1f).setDuration(CastDockGeometry.SETTLE_MS).start()
        }
    }

    private fun restore(destination: CastDockPoint? = null, oldSize: CastDockSize? = null) {
        val pose = normal ?: return
        if (!compact) return
        val bounds = castDockOverlayBounds(root, windowManager())
        val size = fitRestore(bounds, pose.size)
        val target = if (destination != null && oldSize != null) {
            val centered = CastDockGeometry.recenter(destination, oldSize, size)
            bounds.clamp(CastDockPoint(centered.x, destination.y - root.castDockDp(18)), size)
        } else pose.anchor.place(bounds, size)
        cardAnchor = null
        texture.setTransform(previousTransform)
        grip.visibility = View.GONE
        hiddenChrome.forEach { (child, visibility) -> child.visibility = visibility }
        hiddenChrome.clear()
        place(target, size)
        if (destination != null) rememberNormal(bounds, size, target, pose.size)
        else onNormalPosition(target)
        onRestored()
    }

    private fun refreshBounds() {
        val lp = params() ?: return
        if (root.visibility != View.VISIBLE || !root.isAttachedToWindow) return
        val bounds = castDockOverlayBounds(root, windowManager())
        val old = lastBounds
        if (old == bounds) return
        lastBounds = bounds
        cancel()
        if (compact) {
            placeCompact(animate = false)
            return
        }
        val size = CastDockSize(lp.width, lp.height)
        val fallback = CastDockAnchor.at(old ?: bounds, size, CastDockPoint(lp.x, lp.y))
        val saved = if (old == null || old.wide != bounds.wide) prefs.read(scope, bounds.wide) else null
        val anchor = saved ?: normal?.anchor ?: fallback
        val targetSize = fitRestore(bounds, normal?.size ?: size)
        if (old == null || old.wide != bounds.wide) normal = NormalPose(anchor, normal?.size ?: size)
        val target = anchor.place(bounds, targetSize)
        if (lp.x != target.x || lp.y != target.y || lp.width != targetSize.width || lp.height != targetSize.height) {
            place(target, targetSize)
        }
        onNormalPosition(target)
    }

    private fun fitRestore(bounds: CastDockBounds, size: CastDockSize): CastDockSize {
        val w = size.width.coerceAtLeast(1)
        val h = size.height.coerceAtLeast(1)
        val scale = min(1f, min(bounds.width.toFloat() / w, bounds.height.toFloat() / h))
        return bounds.fit(CastDockSize((w * scale).roundToInt(), (h * scale).roundToInt()))
    }

    private fun rememberNormal(bounds: CastDockBounds, size: CastDockSize, point: CastDockPoint, desiredSize: CastDockSize = size) {
        val anchor = CastDockAnchor.at(bounds, size, point)
        normal = NormalPose(anchor, desiredSize)
        prefs.write(scope, bounds.wide, anchor)
        onNormalPosition(point)
    }

    private fun place(point: CastDockPoint, size: CastDockSize) {
        val lp = params() ?: return
        root.removeCallbacks(frameLayout)
        pendingLayout = false
        lp.x = point.x
        lp.y = point.y
        lp.width = size.width
        lp.height = size.height
        if (root.isAttachedToWindow) update(root, lp)
    }

    private fun updateTextureFit() {
        if (!compact || texture.width <= 0 || texture.height <= 0) return
        val ratio = video.width.coerceAtLeast(1).toFloat() / video.height.coerceAtLeast(1)
        val viewRatio = texture.width.toFloat() / texture.height
        val sx = min(1f, ratio / viewRatio)
        val sy = min(1f, viewRatio / ratio)
        texture.setTransform(Matrix().apply { setScale(sx, sy, texture.width / 2f, texture.height / 2f) })
    }
}
