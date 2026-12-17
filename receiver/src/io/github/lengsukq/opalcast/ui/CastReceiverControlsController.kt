package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import android.graphics.Color
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opaldesk.window.CAST_TOOLBAR_RECOVERY_MS
import io.github.lengsukq.opaldesk.window.CastDockPreferences
import io.github.lengsukq.opaldesk.window.CastToolbarVisibility
import io.github.lengsukq.opaldesk.window.castFullscreenActions
import io.github.lengsukq.opaldesk.window.castToolbarVisibility

/** Owns only receiving-window controls; never intercepts input on the cast canvas. */
internal class CastReceiverControlsController(
    root: FrameLayout,
    private val canvas: View,
    private val chrome: CastViewerChromeViews,
    private val handler: Handler,
    private val isConnected: () -> Boolean,
    private val isSharingMedia: () -> Boolean,
    private val canExitRemoteAppFullscreen: () -> Boolean,
    private val onExitRemoteAppFullscreen: () -> Unit,
    private val onImmersiveModeChanged: (Boolean) -> Unit,
    private val onExpansionChanged: () -> Unit,
) {
    private val preferences = CastDockPreferences(root.context)
    private var shown = preferences.toolbarVisible
    private var handleStyle = preferences.handleStyle
    var useImmersiveMode = true
        private set
    private var recovery = false
    private var stoppedForReturn = false
    var expanded = shown
        private set
    private val mode get() = castToolbarVisibility(shown, expanded, recovery)

    private val mediaStatus = TextView(root.context).apply {
        text = context.packString(R.string.cast_tools_media_active)
        setTextColor(Color.WHITE)
        textSize = 11f
        val horizontal = OpalCastTheme.dp(context, 10)
        val vertical = OpalCastTheme.dp(context, 6)
        setPadding(horizontal, vertical, horizontal, vertical)
        background = OpalCastTheme.roundedDrawable(context, 0xDF17212F.toInt(), 16)
        visibility = View.GONE
    }
    private val exitLocalFullscreen = fullscreenExitChip(root, R.string.cast_exit_local_fullscreen) {
        useImmersiveMode = false
        onImmersiveModeChanged(false)
        refreshIndicators()
    }
    private val exitRemoteFullscreen =
        fullscreenExitChip(root, R.string.viewer_exit_fullscreen, onExitRemoteAppFullscreen)
    val fullscreenExitRow: View

    private fun fullscreenExitChip(root: FrameLayout, label: Int, action: () -> Unit) =
        CastControlChip(root.context, OpalCastTheme.resolve(root.context), iconOnly = false).apply {
            setAction(context.getString(label), CastToolbarGlyph.EXIT_FULLSCREEN)
            minimumHeight = OpalCastTheme.dp(context, 48)
            minimumWidth = OpalCastTheme.dp(context, 48)
            setOnClickListener { action() }
            visibility = View.GONE
        }

    private val expireRecovery = object : Runnable {
        override fun run() {
            if (expanded || !recovery) return
            if (chrome.collapsedHandle.interacting) {
                handler.postDelayed(this, CAST_TOOLBAR_RECOVERY_MS)
                return
            }
            recovery = false
            render()
        }
    }

    init {
        root.addView(mediaStatus, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = OpalCastTheme.dp(root.context, 16) })
        val exits = LinearLayout(root.context).apply {
            addView(exitLocalFullscreen)
            addView(exitRemoteFullscreen, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = OpalCastTheme.dp(root.context, 6) })
        }
        fullscreenExitRow = exits
        root.addView(exits, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { topMargin = OpalCastTheme.dp(root.context, 8) })
        AndroidApiCompat.applySafeAreaPadding(exits)
        render()
    }

    fun onStart() {
        shown = preferences.toolbarVisible
        handleStyle = preferences.handleStyle
        recovery = !shown && stoppedForReturn && isConnected()
        stoppedForReturn = false
        if (!shown) setExpanded(false) else render()
    }

    fun onStop(changingConfiguration: Boolean) {
        stoppedForReturn = !changingConfiguration
        recovery = false
        dispose()
    }

    fun revealForRemoteFullscreen() {
        if (shown) setExpanded(true)
    }

    fun setExpanded(open: Boolean) {
        expanded = open && (shown || recovery)
        render()
        handler.removeCallbacks(expireRecovery)
        if (!expanded && recovery) handler.postDelayed(expireRecovery, CAST_TOOLBAR_RECOVERY_MS)
        onExpansionChanged()
    }

    private fun render() {
        val visibility = mode
        if (visibility != CastToolbarVisibility.EXPANDED) {
            if (chrome.expandedToolbar.hasFocus() || chrome.bitratePickerBar.hasFocus() ||
                (visibility == CastToolbarVisibility.HIDDEN && chrome.collapsedHandle.hasFocus())
            ) canvas.requestFocus()
            chrome.bitratePickerBar.visibility = View.GONE
            chrome.resetSecondaryControls()
        }
        chrome.expandedToolbar.visibility = if (visibility == CastToolbarVisibility.EXPANDED) View.VISIBLE else View.GONE
        chrome.collapsedHandle.visibility = if (visibility == CastToolbarVisibility.COLLAPSED) View.VISIBLE else View.GONE
        chrome.collapsedHandle.applyStyle(handleStyle, shown && visibility == CastToolbarVisibility.COLLAPSED)
        refreshIndicators()
    }

    fun refreshIndicators() {
        val fullscreen = castFullscreenActions(mode, isConnected(), useImmersiveMode, canExitRemoteAppFullscreen())
        setExitVisibility(exitLocalFullscreen, fullscreen.local)
        setExitVisibility(exitRemoteFullscreen, fullscreen.remoteApp)
        mediaStatus.visibility =
            if (isConnected() && isSharingMedia() && mode == CastToolbarVisibility.HIDDEN) View.VISIBLE else View.GONE
    }

    private fun setExitVisibility(chip: View, visible: Boolean) {
        if (!visible && chip.hasFocus()) canvas.requestFocus()
        chip.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun exitControlFocused(): Boolean = exitLocalFullscreen.hasFocus() || exitRemoteFullscreen.hasFocus()

    fun dispose() {
        handler.removeCallbacks(expireRecovery)
        chrome.collapsedHandle.stop()
    }
}
