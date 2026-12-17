package io.github.lengsukq.opaldesk.compositor

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lightweight registry of mounted live [TextureView]s so Mission Control / Exposé can capture
 * real-time window previews on the UI thread without daemon snapshot IPC.
 */
object LiveWindowPreviewRegistry {
    private const val MAX_PREVIEW_CACHE_KB = 12 * 1024 // 12 MiB cap for Android 17 MemoryLimiter safety
    const val RESIZE_BRIDGE_MAX_LONG_EDGE = 768
    private val liveViews = ConcurrentHashMap<Int, WeakReference<TextureView>>()
    private val liveContainers = ConcurrentHashMap<Int, WeakReference<WindowSurfaceContainerView>>()
    private class RenderedTexture(view: TextureView, val generation: Long, val frames: AtomicLong?) :
        WeakReference<TextureView>(view)
    private val renderedTextures = ConcurrentHashMap<Int, RenderedTexture>()
    // Main-thread owned: never queue multiple GPU preview readbacks.
    private var previewCopyInFlight = false
    private val previewHandler by lazy { Handler(Looper.getMainLooper()) }
    private data class CachedPreview(val bitmap: Bitmap, val generation: Long, val stamp: StagePreviewStamp? = null)
    private val cachedPreviews = object : LruCache<Int, CachedPreview>(MAX_PREVIEW_CACHE_KB) {
        override fun sizeOf(key: Int, value: CachedPreview): Int = (value.bitmap.allocationByteCount / 1024).coerceAtLeast(1)
    }
    private var stageWatch: StageFrameWatch? = null

    internal fun watchStageFrames(generation: Long, ids: Set<Int>): StageFrameWatch {
        val baseline = ids.mapNotNull { id ->
            liveViews[id]?.get()?.surfaceTexture?.let { id to StageProducerFrame(it, it.timestamp) }
        }.toMap()
        return StageFrameWatch(generation, ids, baseline).also { stageWatch = it }
    }

    internal fun endStageWatch(watch: StageFrameWatch) {
        if (stageWatch === watch) stageWatch = null
    }

    internal fun recordStageFrame(window: CompositorWindow, generation: Long, view: TextureView, texture: SurfaceTexture) {
        val watch = stageWatch ?: return
        if (!watch.observes(window.windowId, generation) || liveViews[window.windowId]?.get() !== view ||
            view.surfaceTexture !== texture) return
        val frame = StageFrameIdentity.active(window) ?: return
        watch.record(frame, generation, StageProducerFrame(texture, texture.timestamp))
    }

    internal fun hasStageFrame(watch: StageFrameWatch, window: CompositorWindow, generation: Long): Boolean {
        if (stageWatch !== watch || !hasRenderedSurface(window.windowId)) return false
        val texture = liveViews[window.windowId]?.get()?.surfaceTexture ?: return false
        return StageFrameIdentity.active(window)?.let { watch.contains(it, generation, texture) } == true
    }

    private fun cachePreview(windowId: Int, bitmap: Bitmap, generation: Long, stamp: StagePreviewStamp? = null) {
        cachedPreviews.put(windowId, CachedPreview(bitmap, generation, stamp))
    }

    internal fun stageMotionPreview(windowId: Int, generation: Long): Bitmap? =
        cachedPreviews.get(windowId)?.takeIf { it.generation == generation && !it.bitmap.isRecycled }?.bitmap

    /** Read on the renderer thread. A logical fullscreen frame alone is not a hit-test grant. */
    internal fun isExactInputSurface(windowId: Int, displayId: Int, bounds: io.github.lengsukq.opaldesk.protocol.WindowRect): Boolean {
        val view = liveViews[windowId]?.get() ?: return false
        val width = bounds.width; val height = bounds.height
        if (!hasRenderedSurface(windowId) || !view.isAttachedToWindow || !view.isShown ||
            view.display?.displayId != displayId || view.width != width || view.height != height ||
            !view.matrix.isIdentity || !view.getTransform(android.graphics.Matrix()).isIdentity) return false
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val visible = android.graphics.Rect()
        return location[0] == bounds.left && location[1] == bounds.top && view.getGlobalVisibleRect(visible) &&
            visible.width() == width && visible.height() == height
    }

    fun register(windowId: Int, view: TextureView) {
        liveViews[windowId] = WeakReference(view)
    }

    fun unregister(windowId: Int, view: TextureView) {
        val current = liveViews[windowId]?.get()
        if (current == null || current === view) {
            liveViews.remove(windowId)
        }
        if (renderedTextures[windowId]?.get() === view) {
            renderedTextures.remove(windowId)
            io.github.lengsukq.opaldesk.automation.McpTraceHooks.surface(windowId, "detached")
        }
    }

    /** Updated only after a real buffer arrives, not merely when a Surface is attached. */
    fun markRendered(windowId: Int, view: TextureView) = markRendered(windowId, view, 0L)

    internal fun markRendered(windowId: Int, view: TextureView, generation: Long, frames: AtomicLong? = null) {
        if (liveViews[windowId]?.get() === view) {
            val first = io.github.lengsukq.opaldesk.automation.McpTraceHooks.enabled() &&
                renderedTextures[windowId]?.get() !== view
            renderedTextures[windowId] = RenderedTexture(view, generation, frames)
            if (first) io.github.lengsukq.opaldesk.automation.McpTraceHooks.surface(windowId, "first_frame")
        }
    }

    /** Use only for replay confirmation. A restarted daemon may reuse the previous renderer's window IDs. */
    internal fun renderedGeneration(windowId: Int): Long {
        val stamp = renderedTextures[windowId] ?: return 0L
        return if (hasRenderedSurface(windowId) && renderedTextures[windowId] === stamp) stamp.generation else 0L
    }

    fun hasRenderedSurface(windowId: Int): Boolean {
        val view = liveViews[windowId]?.get() ?: return false
        return view.isAvailable && renderedTextures[windowId]?.get() === view &&
            liveContainers[windowId]?.get()?.resizeBridgeBitmap == null
    }

    internal fun registerContainer(windowId: Int, container: WindowSurfaceContainerView) {
        liveContainers[windowId] = WeakReference(container)
    }

    internal fun unregisterContainer(windowId: Int, container: WindowSurfaceContainerView) {
        val current = liveContainers[windowId]?.get()
        if (current == null || current === container) {
            liveContainers.remove(windowId)
        }
    }

    /**
     * Synchronously captures the currently settled TextureView frame and covers it with the
     * in-hierarchy sibling `bridgeOverlayView` (`ImageView` strictly above `TextureView` inside
     * the same `FrameLayout`) BEFORE `BridgeClient` dispatches `VirtualDisplay.resize()`.
     * If a bridge is already active (rapid back-to-back resizes), preserves the pristine bitmap
     * instead of snapshotting an intermediate SurfaceFlinger transition frame.
     */
    fun armResizeBridgeSync(
        windowId: Int, maxLongEdge: Int = RESIZE_BRIDGE_MAX_LONG_EDGE, preserveAspect: Boolean = false,
    ): Boolean {
        val container = liveContainers[windowId]?.get() ?: return false
        val bmp = container.resizeBridgeBitmap?.takeUnless { it.isRecycled }
            ?: captureFresh(windowId, maxLongEdge)
            ?: getCachedPreview(windowId)
        if (bmp != null && !bmp.isRecycled) {
            container.showResizeBridgeSync(bmp, preserveAspect = preserveAspect ||
                (container.resizeBridgeBitmap != null && container.resizeBridgePreserveAspect))
            OpalLogStore.i(
                "ResizeBridge",
                "showSync wid=$windowId view=${container.width}x${container.height} bmp=${bmp.width}x${bmp.height}",
            )
            return true
        }
        return false
    }

    /** Asynchronous GPU readback avoids blocking the main thread before a cold app preparation. */
    internal suspend fun armMultitaskResizeBridge(windowId: Int): Boolean {
        val container = liveContainers[windowId]?.get() ?: return false
        val frame = capturePassivePreview(windowId, RESIZE_BRIDGE_MAX_LONG_EDGE) ?: return false
        if (liveContainers[windowId]?.get() !== container || frame.isRecycled) return false
        container.showResizeBridgeSync(frame, preserveAspect = true)
        return true
    }

    internal fun clearUnusedMultitaskResizeBridge(windowId: Int) {
        liveContainers[windowId]?.get()?.fadeOutResizeBridge(ResizeBridgePolicy.FADE_OUT_MS)
    }

    /** Must be called on the Android main thread (uses [TextureView.getBitmap]). */
    fun captureLivePreview(windowId: Int, maxLongEdge: Int = 540): Bitmap? {
        // Do not read intermediate SurfaceFlinger buffers during a native resize.
        val fresh = frozenFrame(windowId) ?: captureFresh(windowId, maxLongEdge)
        if (fresh != null) {
            cachePreview(windowId, fresh, renderedTextures[windowId]?.generation ?: 0L)
            return fresh
        }
        return getCachedPreview(windowId)
    }

    /** Passive previews must never synchronously wait for HWUI on the UI thread. */
    suspend fun capturePassivePreview(windowId: Int, maxLongEdge: Int = 540): Bitmap? =
        readPassivePreview(windowId, maxLongEdge, reuseStageFrame = false)

    internal suspend fun captureStagePreview(windowId: Int): Bitmap? =
        readPassivePreview(windowId, StagePreviewSamplingPolicy.LONG_EDGE_PX, reuseStageFrame = true)

    private suspend fun readPassivePreview(windowId: Int, maxLongEdge: Int, reuseStageFrame: Boolean): Bitmap? {
        check(Looper.myLooper() == Looper.getMainLooper())
        frozenFrame(windowId)?.let { return it }
        val view = liveViews[windowId]?.get() ?: return getCachedPreview(windowId)
        if (previewCopyInFlight || !hasRenderedSurface(windowId) ||
            view.width <= 0 || view.height <= 0) return getCachedPreview(windowId)
        val texture = view.surfaceTexture ?: return getCachedPreview(windowId)
        val mount = renderedTextures[windowId] ?: return getCachedPreview(windowId)
        val scale = (maxLongEdge.toFloat() / maxOf(view.width, view.height)).coerceAtMost(1f)
        val width = (view.width * scale).toInt().coerceAtLeast(1)
        val height = (view.height * scale).toInt().coerceAtLeast(1)
        // Reuse the surface callback counter, never timestamp a new frame on the UI thread.
        // Sample before queuing PixelCopy: a frame arriving in flight must stay eligible.
        val stamp = if (reuseStageFrame) mount.frames?.let { frames ->
            val number = frames.get()
            val cached = cachedPreviews.get(windowId)
            if (cached?.stamp?.matches(mount, number, width, height) == true && !cached.bitmap.isRecycled) {
                return cached.bitmap
            }
            StagePreviewStamp(mount, number, width, height)
        } else null
        val result = withTimeoutOrNull(500L) {
            suspendCancellableCoroutine<Bitmap?> { continuation ->
                val surface = try { Surface(texture) } catch (_: RuntimeException) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                val bitmap = try { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
                catch (_: RuntimeException) {
                    surface.release()
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                previewCopyInFlight = true
                try {
                    PixelCopy.request(surface, bitmap, { code ->
                        surface.release()
                        previewCopyInFlight = false
                        val valid = code == PixelCopy.SUCCESS && liveViews[windowId]?.get() === view &&
                            view.surfaceTexture === texture && renderedTextures[windowId] === mount &&
                            hasRenderedSurface(windowId)
                        if (valid && continuation.isActive) {
                            cachePreview(windowId, bitmap, mount.generation, stamp)
                            continuation.resume(bitmap)
                        } else {
                            bitmap.recycle()
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }, previewHandler)
                } catch (_: RuntimeException) {
                    previewCopyInFlight = false
                    surface.release()
                    bitmap.recycle()
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
        return result ?: getCachedPreview(windowId)
    }

    /** User screenshots are not stored in the thumbnail LRU. */
    internal fun captureFreshAutomationFrame(windowId: Int, maxLongEdge: Int): Bitmap? =
        if (hasRenderedSurface(windowId)) captureFresh(windowId, maxLongEdge) else null

    fun captureScreenshot(windowId: Int, maxLongEdge: Int): Bitmap? =
        captureFresh(windowId, maxLongEdge) ?: frozenFrame(windowId) ?: getCachedPreview(windowId)

    /** Motion snapshots never replace the normal preview cache or the resize overlay frame. */
    fun captureAnimationPreview(windowId: Int, maxLongEdge: Int = 540): Bitmap? =
        frozenFrame(windowId) ?: captureFresh(windowId, maxLongEdge) ?: getCachedPreview(windowId)

    private fun frozenFrame(windowId: Int): Bitmap? =
        liveContainers[windowId]?.get()?.resizeBridgeBitmap?.takeUnless { it.isRecycled }

    private fun captureFresh(windowId: Int, maxLongEdge: Int): Bitmap? {
        val view = liveViews[windowId]?.get() ?: return null
        if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
        return captureBitmap(view, maxLongEdge)
    }

    fun getCachedPreview(windowId: Int): Bitmap? {
        val bmp = cachedPreviews.get(windowId)?.bitmap
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun evict(windowId: Int) {
        liveViews.remove(windowId)
        renderedTextures.remove(windowId)
        liveContainers.remove(windowId)
        cachedPreviews.remove(windowId)
    }

    fun prunePreviews(existingIds: Set<Int>) {
        cachedPreviews.snapshot().keys.filterNot { it in existingIds }.forEach { cachedPreviews.remove(it) }
    }

    fun trimMemory(clearAll: Boolean) {
        if (clearAll) {
            cachedPreviews.evictAll()
        } else {
            cachedPreviews.trimToSize(MAX_PREVIEW_CACHE_KB / 2)
        }
    }

    private fun captureBitmap(view: TextureView, maxLongEdge: Int): Bitmap? {
        val vw = view.width.coerceAtLeast(1)
        val vh = view.height.coerceAtLeast(1)
        val scale = (maxLongEdge.toFloat() / maxOf(vw, vh).toFloat()).coerceAtMost(1f)
        val bw = (vw * scale).toInt().coerceAtLeast(64)
        val bh = (vh * scale).toInt().coerceAtLeast(64)
        return try {
            view.getBitmap(bw, bh)?.takeUnless { it.isRecycled }
        } catch (_: Throwable) {
            null
        }
    }
}
