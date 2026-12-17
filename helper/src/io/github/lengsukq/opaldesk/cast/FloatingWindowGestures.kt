package io.github.lengsukq.opaldesk.cast

import android.annotation.SuppressLint
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.cast.PeerFloatingAppService.Companion.TAG

@SuppressLint("ClickableViewAccessibility")
internal fun PeerFloatingAppService.installResizeListener(grip: View) {
    installFloatingResizeListener(
        ctx = this,
        grip = grip,
        getLayoutParams = { layoutParams },
        getRootView = { rootView },
        isMirrorMode = { isMirrorMode },
        getMirrorVideoSize = { mirrorVideoW to mirrorVideoH },
        getChromeHeightPx = ::floatingChromeHeightPx,
        onSizeChanged = { w, h ->
            expandedW = w
            expandedH = h
        },
        onUpdateLayout = ::safeUpdateViewLayout,
        onResizeFinished = {
            floatingDock?.onNormalGeometryChanged()
            if (!isMirrorMode) commitRemoteResize()
        },
    )
}

internal fun PeerFloatingAppService.floatingChromeHeightPx(): Int {
    val strokePx = max(2, (1.25f * resources.displayMetrics.density).roundToInt())
    val topChrome = dp(40) + max(1, dp(1))
    val bottomChrome = if (isMirrorMode) dp(40) + max(1, dp(1)) else 0
    return topChrome + bottomChrome + strokePx * 2
}

internal fun PeerFloatingAppService.snapWindowToMirrorAspect(videoW: Int, videoH: Int) {
    val lp = layoutParams ?: return
    val rv = rootView ?: return
    val dm = resources.displayMetrics
    val matched = FloatingOverlayGeometry.computeAspectMatchedWindowSize(
        videoW = videoW,
        videoH = videoH,
        chromeHeightPx = floatingChromeHeightPx(),
        screenW = dm.widthPixels,
        screenH = dm.heightPixels,
        density = dm.density,
    )
    applyFloatingWindowResizeAndClamp(
        ctx = this,
        lp = lp,
        rv = rv,
        targetW = matched.width,
        targetH = matched.height,
        onUpdated = { w, h, x, y ->
            expandedW = w
            expandedH = h
            savedX = x
            savedY = y
        },
        onUpdateLayout = ::safeUpdateViewLayout,
    )
    floatingDock?.onNormalGeometryChanged()
}

internal fun PeerFloatingAppService.expandMirrorToFullscreen() {
    tearDownSessionOnly()
    expandFloatingMirrorToFullscreen(this, TAG, host, port, peerLabel)
    stopSelf()
}

internal fun PeerFloatingAppService.refreshBlackoutPillAppearance() {
    val btn = blackoutBtnContainer ?: return
    val glyph = blackoutIconView ?: return
    applyFloatingBlackoutPillStyle(btn, glyph, remoteBlackout, resolveFloatingDarkTheme(this))
}

internal fun PeerFloatingAppService.refreshImeButtonAppearance() {
    val btn = imeBtnContainer ?: return
    val glyph = imeIconView ?: return
    applyFloatingImeButtonStyle(btn, glyph, isImeBarVisible, resolveFloatingDarkTheme(this))
}

internal fun PeerFloatingAppService.toggleOrientation() {
    val lp = layoutParams ?: return
    val rv = rootView ?: return
    val dm = resources.displayMetrics
    isLandscape = !isLandscape
    val nextSize = FloatingOverlayGeometry.computeWindowSize(
        screenW = dm.widthPixels,
        screenH = dm.heightPixels,
        density = dm.density,
        isLandscape = isLandscape,
    )
    applyFloatingWindowResizeAndClamp(
        ctx = this,
        lp = lp,
        rv = rv,
        targetW = nextSize.width,
        targetH = nextSize.height,
        onUpdated = { w, h, x, y ->
            expandedW = w
            expandedH = h
            savedX = x
            savedY = y
        },
        onUpdateLayout = ::safeUpdateViewLayout,
    )
    floatingDock?.onNormalGeometryChanged()
    commitRemoteResize()
}

internal fun PeerFloatingAppService.commitRemoteResize() {
    val (streamW, streamH, reqDpi) = computeStreamSpecForView(expandedW, expandedH)
    client?.sendReceiverGeometry(streamW, streamH, reqDpi, null)
}

internal fun PeerFloatingAppService.computeStreamSpecForView(viewW: Int, viewH: Int): Triple<Int, Int, Int> =
    computeFloatingStreamSpec(this, viewW, viewH)
