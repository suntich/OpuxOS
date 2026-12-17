package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import io.github.lengsukq.opaldesk.l10n.packText

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs
import io.github.lengsukq.opaldesk.window.castDockViewBounds

internal data class CastViewerChromeViews(
    val collapsedHandle: CastDockHandle,
    val expandedToolbar: LinearLayout,
    val containsPointer: (Float, Float) -> Boolean,
    val panel: ScrollView,
    val performanceBtn: CastControlChip,
    val updateImeLabel: (String) -> Unit,
    val resetSecondaryControls: () -> Unit,
    val statusLabel: TextView,
    val modeBtn: CastControlChip,
    val compactMode: CastControlChip,
    val quickWorkspaceBtn: TextView,
    val floatMirrorBtn: TextView,
    val bitrateBtn: CastControlChip,
    val bitratePickerBar: HorizontalScrollView,
    val blackoutBtn: CastControlChip,
    val imeBtn: CastControlChip,
    val micBtn: CastControlChip,
    val camBtn: CastControlChip,
    val flipCamBtn: TextView,
    val fullscreenExitChip: TextView,
    val composingPill: TextView,
    val overlayCard: LinearLayout,
    val overlayTitle: TextView,
    val overlaySubtitle: TextView,
    val overlayRetryBtn: TextView,
)

internal data class CastViewerToolbarCallbacks(
    val onScheduleAutoCollapse: (Long) -> Unit,
    val onPanelOpened: () -> Unit,
    val onExpandToolbar: () -> Unit,
    val onCollapseToolbar: () -> Unit,
    val onBack: () -> Unit,
    val onHome: () -> Unit,
    val onToggleDisplayMode: () -> Unit,
    val onPopOutMirror: () -> Unit,
    val onSelectBitrateKbps: (Int) -> Unit,
    val onToggleBlackout: () -> Unit,
    val onToggleIme: () -> Unit,
    val onToggleMic: () -> Unit,
    val onToggleCamera: () -> Unit,
    val onFlipCamera: () -> Unit,
    val onOpenWorkspaceQuick: () -> Unit = {},
    val onOpenAppPicker: () -> Unit,
    val onRefreshKeyFrame: () -> Unit,
    val onTogglePerformance: () -> Unit,
    val onDisconnect: () -> Unit,
    val onExitFullscreen: () -> Unit,
    val onRetryConnect: () -> Unit,
)

/**
 * Pure Framework Views fullscreen toolbar, overlay card, and status state helper for [CastViewerActivity].
 */
internal object CastViewerToolbarHelper {
    fun attachChromeViews(
        activity: Activity,
        rootFrame: FrameLayout,
        initialPeerName: String,
        callbacks: CastViewerToolbarCallbacks,
    ): CastViewerChromeViews {
        val pal = OpalCastTheme.resolve(activity)
        val dp = { v: Int -> OpalCastTheme.dp(activity, v) }

        val collapsedHandle = CastDockHandle(activity, pal).apply {
            elevation = dp(5).toFloat()
            visibility = View.GONE
            setOnClickListener { callbacks.onExpandToolbar() }
        }

        val dragGrip = CastControlChip(activity, pal, true).apply {
            setAction(activity.packString(R.string.viewer_drag_toolbar), CastToolbarGlyph.GRIP)
            minWidth = dp(48)
            isFocusable = false
            setPadding(dp(3), 0, dp(3), 0)
        }
        rootFrame.addView(
            collapsedHandle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ).apply { topMargin = dp(10) },
        )

        val barInner = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(3), dp(4), dp(3))
            background = OpalCastTheme.floatingBarSurface(activity, pal, 99)
        }
        barInner.addView(dragGrip)

        val statusLabel = TextView(activity).apply {
            text = initialPeerName
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), 0, dp(8), 0)
        }


        fun addToolChip(
            label: String,
            glyph: CastToolbarGlyph,
            danger: Boolean = false,
            activeTint: Int = pal.accent,
            parent: LinearLayout = barInner,
            onClick: () -> Unit,
        ): CastControlChip {
            val iconOnly = parent === barInner
            val tv = CastControlChip(activity, pal, iconOnly, danger, activeTint).apply {
                setAction(label, glyph)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                minWidth = dp(48)
                maxLines = 2
                setOnFocusChangeListener { _, focused ->
                    if (focused) callbacks.onScheduleAutoCollapse(60_000L)
                }
                setOnClickListener {
                    callbacks.onScheduleAutoCollapse(5_000L)
                    onClick()
                }
            }
            parent.addView(
                tv,
                LinearLayout.LayoutParams(if (iconOnly) dp(48) else ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(2)
                },
            )
            return tv
        }

        val configuration = activity.resources.configuration
        @Suppress("DEPRECATION")
        val locale = if (android.os.Build.VERSION.SDK_INT >= 24) configuration.locales[0] else configuration.locale
        val zh = locale.language == "zh"
        val extraControls = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val panel = ScrollView(activity).apply {
            visibility = View.GONE
            background = OpalCastTheme.floatingBarSurface(activity, pal, 22)
            isFillViewport = true
            addView(extraControls)
        }
        val barScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            isFocusable = false
            addView(barInner)
        }
        val expandedToolbar = object : LinearLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = if (rootFrame.width > 0) castDockViewBounds(rootFrame).width else MeasureSpec.getSize(widthMeasureSpec)
                val width = minOf(available, MeasureSpec.getSize(widthMeasureSpec))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), heightMeasureSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            elevation = dp(6).toFloat()
            addView(barScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(panel, LinearLayout.LayoutParams(dp(344), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        rootFrame.addView(expandedToolbar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { topMargin = dp(14); leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(8) })

        lateinit var bitratePickerBar: HorizontalScrollView
        lateinit var moreChip: CastControlChip
        val shield = View(activity).apply {
            visibility = View.GONE
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnGenericMotionListener { _, _ -> true }
        }
        rootFrame.addView(shield, rootFrame.indexOfChild(expandedToolbar))

        fun resetSecondaryControls() {
            val hadFocus = panel.hasFocus()
            panel.visibility = View.GONE
            moreChip.isSelected = false
            shield.visibility = View.GONE
            moreChip.setAction(activity.packString(R.string.workspace_more_controls), CastToolbarGlyph.MORE)
            bitratePickerBar.visibility = View.GONE
            if (hadFocus) moreChip.requestFocus()
            callbacks.onScheduleAutoCollapse(5_000L)
        }

        shield.setOnClickListener { resetSecondaryControls() }
        val back = addToolChip(packText("ui.cast_viewer_toolbar_helper.remote_back.9f79130a", "Remote back", "远端返回", zh), CastToolbarGlyph.BACK, onClick = callbacks.onBack)
        val home = addToolChip(activity.packString(R.string.common_home), CastToolbarGlyph.HOME, onClick = callbacks.onHome)
        val imeBtn = addToolChip(activity.packString(R.string.viewer_chip_keyboard), CastToolbarGlyph.KEYBOARD, onClick = callbacks.onToggleIme)
        val modeBtn = addToolChip(activity.packString(R.string.viewer_chip_to_mirror), CastToolbarGlyph.MIRROR, onClick = callbacks.onToggleDisplayMode)
        moreChip = addToolChip(activity.packString(R.string.workspace_more_controls), CastToolbarGlyph.MORE) {
            if (panel.visibility == View.VISIBLE) {
                resetSecondaryControls()
            } else {
                callbacks.onPanelOpened()
                panel.visibility = View.VISIBLE
                panel.scrollTo(0, 0)
                moreChip.isSelected = true
                shield.visibility = View.VISIBLE
                moreChip.setAction(activity.packString(R.string.workspace_fewer_controls), CastToolbarGlyph.MORE)
            }
        }
        addToolChip(packText("ui.cast_viewer_toolbar_helper.end_cast.af798671", "End cast", "结束投屏", zh), CastToolbarGlyph.DISCONNECT,
            danger = true, onClick = callbacks.onDisconnect)
        addToolChip(activity.packString(R.string.viewer_chip_collapse), CastToolbarGlyph.COLLAPSE, onClick = callbacks.onCollapseToolbar)

        extraControls.addView(statusLabel)
        fun heading(label: String) {
            extraControls.addView(TextView(activity).apply {
                text = label
                textSize = 12f
                setTextColor(pal.inkSecondary)
                setPadding(dp(4), dp(10), 0, dp(4))
            })
        }
        fun pair(): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            extraControls.addView(this, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) })
        }
        fun tool(row: LinearLayout, id: Int, glyph: CastToolbarGlyph, activeTint: Int = pal.accent, action: () -> Unit): CastControlChip =
            addToolChip(activity.getString(id), glyph, activeTint = activeTint, parent = row, onClick = action).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) }
            }

        val compactActions = pair()
        tool(compactActions, R.string.common_home, CastToolbarGlyph.HOME, action = callbacks.onHome)
        val compactMode = tool(compactActions, R.string.viewer_chip_to_mirror, CastToolbarGlyph.MIRROR, action = callbacks.onToggleDisplayMode)

        heading(packText("ui.cast_viewer_toolbar_helper.display_quality.b8b32fcb", "Display & quality", "显示与画质", zh))
        val display = pair()
        val bitrateBtn = tool(display, R.string.workspace_bitrate_auto, CastToolbarGlyph.BITRATE) {
            bitratePickerBar.visibility = if (bitratePickerBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        val performanceBtn = tool(display, R.string.workspace_performance, CastToolbarGlyph.PERFORMANCE, action = callbacks.onTogglePerformance)
        extraControls.addView(TextView(activity).apply {
            text = packText("ui.cast_viewer_toolbar_helper.bitrate_changes_apply_now_and.e8b5e901", "Bitrate changes apply now and to future casts.", "码率立即生效，并保存为下次投屏的默认值。", zh)
            textSize = 12f
            setTextColor(pal.inkSecondary)
            setPadding(dp(6), dp(6), dp(6), dp(4))
        })
        val refresh = pair()
        tool(refresh, R.string.common_refresh, CastToolbarGlyph.REFRESH, action = callbacks.onRefreshKeyFrame)
        val fullscreenExitChip = tool(refresh, R.string.viewer_exit_fullscreen, CastToolbarGlyph.EXIT_FULLSCREEN, action = callbacks.onExitFullscreen).apply { visibility = View.GONE }
        heading(packText("ui.cast_viewer_toolbar_helper.audio_video.fc106ba4", "Audio & video", "音视频", zh))
        val av = pair()
        val micBtn = tool(av, R.string.viewer_chip_mic, CastToolbarGlyph.MIC, pal.emerald, callbacks.onToggleMic)
        val camBtn = tool(av, R.string.viewer_chip_camera, CastToolbarGlyph.CAMERA, pal.emerald, callbacks.onToggleCamera)
        val flipCamBtn = tool(pair(), R.string.viewer_chip_flip_camera, CastToolbarGlyph.FLIP_CAMERA, action = callbacks.onFlipCamera).apply { visibility = View.GONE }
        heading(packText("ui.cast_viewer_toolbar_helper.apps_windows.5c17c7fe", "Apps & windows", "应用与窗口", zh))
        val apps = pair()
        tool(apps, R.string.viewer_chip_app_window, CastToolbarGlyph.APPS, action = callbacks.onOpenAppPicker)
        val quickWorkspaceBtn = tool(apps, R.string.quick_title, CastToolbarGlyph.APPS, action = callbacks.onOpenWorkspaceQuick)
            .apply { visibility = View.GONE }
        val floatMirrorBtn = tool(apps, R.string.viewer_chip_float_window, CastToolbarGlyph.FLOAT, action = callbacks.onPopOutMirror)
        heading(packText("ui.cast_viewer_toolbar_helper.device_controls.cf337fd4", "Device controls", "设备控制", zh))
        val blackoutBtn = tool(pair(), R.string.viewer_chip_screen_off, CastToolbarGlyph.POWER, pal.amber, callbacks.onToggleBlackout)
        heading(packText("ui.cast_viewer_toolbar_helper.toolbar_position.7e3e495c", "Toolbar position", "工具栏位置", zh))
        val dock = CastViewerDock(rootFrame, expandedToolbar, collapsedHandle, dragGrip, callbacks.onScheduleAutoCollapse)
        val dockControls = pair()
        lateinit var edgeToggle: CastControlChip
        edgeToggle = tool(dockControls, if (dock.enabled) R.string.cast_edge_on else R.string.cast_edge_off, CastToolbarGlyph.GRIP) {
            dock.toggle()
            edgeToggle.setAction(activity.getString(if (dock.enabled) R.string.cast_edge_on else R.string.cast_edge_off), CastToolbarGlyph.GRIP)
            edgeToggle.isSelected = dock.enabled
        }
        edgeToggle.isSelected = dock.enabled
        tool(dockControls, R.string.cast_edge_reset, CastToolbarGlyph.REFRESH, action = { dock.reset() })

        // Keep the full action name available to accessibility even on icon-only phone layouts.
        fun adapt(width: Int) {
            if (width <= 0) return
            val config = activity.resources.configuration
            val compact = compactCastToolbar(width / activity.resources.displayMetrics.density, config.fontScale)
            home.visibility = if (compact) View.GONE else View.VISIBLE
            modeBtn.visibility = home.visibility
            compactActions.visibility = if (compact) View.VISIBLE else View.GONE
            val targetPanelWidth = minOf(dp(344), (castDockViewBounds(rootFrame).width - dp(8)).coerceAtLeast(1))
            if (panel.layoutParams.width != targetPanelWidth) {
                panel.layoutParams = panel.layoutParams.apply { this.width = targetPanelWidth }
            }
        }
        rootFrame.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) adapt(right - left)
        }
        adapt(rootFrame.width)

        val bitrateRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = OpalCastTheme.floatingBarSurface(activity, pal, 16)
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        ReceiverPrefs.BITRATE_PRESETS_KBPS.forEachIndexed { idx, kbps ->
            val tv = TextView(activity).apply {
                tag = kbps
                text = if (kbps == 0) activity.packString(R.string.workspace_auto) else "${kbps / 1000} Mbps"
                setTextColor(pal.inkPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                background = OpalCastTheme.roundedDrawable(activity, pal.chipBg, 10, pal.border, 0.8f)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                isFocusable = true
                minHeight = dp(48)
                setOnFocusChangeListener { _, focused -> if (focused) callbacks.onScheduleAutoCollapse(60_000L) }
                setOnClickListener {
                    callbacks.onScheduleAutoCollapse(5_000L)
                    bitratePickerBar.visibility = View.GONE
                    callbacks.onSelectBitrateKbps(kbps)
                }
            }
            bitrateRow.addView(
                tv,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) leftMargin = dp(6)
                },
            )
        }
        bitratePickerBar = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(bitrateRow)
        }
        extraControls.addView(bitratePickerBar, extraControls.indexOfChild(display) + 1)
        bitratePickerBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val selected = (0 until bitrateRow.childCount).map { bitrateRow.getChildAt(it) }.firstOrNull { it.isSelected }
            if (selected != null) bitratePickerBar.scrollTo(
                (selected.left - (bitratePickerBar.width - selected.width) / 2).coerceAtLeast(0), 0,
            )
        }

        val composingPill = TextView(activity).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = OpalCastTheme.roundedDrawable(activity, 0xE60D9488.toInt(), 12, 0x66FFFFFF, 1f)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
        }
        rootFrame.addView(
            composingPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = dp(18) },
        )

        val overlayCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = OpalCastTheme.videoChromeSurface(activity, 24)
            setPadding(dp(24), dp(22), dp(24), dp(22))
        }
        val overlayTitle = TextView(activity).apply {
            text = initialPeerName
            setTextColor(0xFFF0FDF9.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val overlaySubtitle = TextView(activity).apply {
            text = activity.packString(R.string.viewer_connecting_tls)
            setTextColor(0xFFB8C2D1.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        }
        val overlayBtnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val overlayRetryBtn = OpalCastTheme.buildPillButton(
            activity,
            activity.packString(R.string.common_reconnect),
            pal.accent,
            Color.WHITE,
        ) { callbacks.onRetryConnect() }.apply { visibility = View.GONE }
        val backBtn = OpalCastTheme.buildPillButton(
            activity,
            activity.packString(R.string.viewer_back_home),
            0x22FFFFFF,
            0xFFE6FFFA.toInt(),
            0x33FFFFFF,
        ) { callbacks.onDisconnect() }
        overlayBtnRow.addView(
            overlayRetryBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(10)
            },
        )
        overlayBtnRow.addView(backBtn)

        overlayCard.addView(overlayTitle)
        overlayCard.addView(
            overlaySubtitle,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(16)
            },
        )
        overlayCard.addView(overlayBtnRow)
        rootFrame.addView(
            overlayCard,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )

        rootFrame.setOnApplyWindowInsetsListener { _, insets ->
            rootFrame.post {
                adapt(rootFrame.width)
                dock.reflow()
            }
            insets
        }

        return CastViewerChromeViews(
            collapsedHandle = collapsedHandle,
            expandedToolbar = expandedToolbar,
            containsPointer = { x, y -> dock.containsPointer(x, y) },
            resetSecondaryControls = ::resetSecondaryControls,
            statusLabel = statusLabel,
            modeBtn = modeBtn,
            compactMode = compactMode,
            panel = panel,
            performanceBtn = performanceBtn,
            updateImeLabel = { imeBtn.setAction(it, CastToolbarGlyph.KEYBOARD) },
            quickWorkspaceBtn = quickWorkspaceBtn,
            floatMirrorBtn = floatMirrorBtn,
            bitrateBtn = bitrateBtn,
            bitratePickerBar = bitratePickerBar,
            blackoutBtn = blackoutBtn,
            imeBtn = imeBtn,
            micBtn = micBtn,
            camBtn = camBtn,
            flipCamBtn = flipCamBtn,
            fullscreenExitChip = fullscreenExitChip,
            composingPill = composingPill,
            overlayCard = overlayCard,
            overlayTitle = overlayTitle,
            overlaySubtitle = overlaySubtitle,
            overlayRetryBtn = overlayRetryBtn,
        )
    }

    fun refreshToolbarStates(
        activity: Activity,
        chrome: CastViewerChromeViews,
        displayMode: Int,
        remoteBlackout: Boolean,
        imeVis: Boolean,
        micEnabled: Boolean,
        cameraEnabled: Boolean,
        bitrateKbps: Int = 0,
    ) {
        val pal = OpalCastTheme.resolve(activity)
        val isMirror = (displayMode == OpalCastClient.DISPLAY_MODE_MIRROR)
        val modeLabel = activity.getString(if (isMirror) R.string.viewer_chip_to_desktop else R.string.viewer_chip_to_mirror)
        val modeGlyph = if (isMirror) CastToolbarGlyph.DESKTOP else CastToolbarGlyph.MIRROR
        chrome.modeBtn.setAction(modeLabel, modeGlyph)
        chrome.compactMode.setAction(modeLabel, modeGlyph)
        chrome.modeBtn.isSelected = isMirror
        chrome.compactMode.isSelected = isMirror
        chrome.floatMirrorBtn.visibility = if (isMirror) View.VISIBLE else View.GONE
        chrome.bitrateBtn.setAction(if (bitrateKbps <= 0) activity.packString(R.string.workspace_bitrate_auto) else activity.packString(R.string.workspace_bitrate_value, bitrateKbps / 1000), CastToolbarGlyph.BITRATE)
        chrome.bitrateBtn.isSelected = bitrateKbps > 0
        val presets = chrome.bitratePickerBar.getChildAt(0) as LinearLayout
        for (index in 0 until presets.childCount) {
            val chip = presets.getChildAt(index) as TextView
            chip.isSelected = chip.tag == bitrateKbps
            chip.setTextColor(if (chip.isSelected) pal.accent else pal.inkPrimary)
        }
        chrome.blackoutBtn.setAction(activity.getString(if (remoteBlackout) R.string.viewer_chip_screen_on else R.string.viewer_chip_screen_off), CastToolbarGlyph.POWER)
        chrome.updateImeLabel(activity.getString(if (imeVis) R.string.viewer_chip_hide_keyboard else R.string.viewer_chip_keyboard))
        chrome.imeBtn.isSelected = imeVis
        chrome.collapsedHandle.showMediaActive(micEnabled || cameraEnabled)
        chrome.micBtn.isSelected = micEnabled
        chrome.camBtn.isSelected = cameraEnabled
        chrome.blackoutBtn.isSelected = remoteBlackout
        chrome.micBtn.setAction(activity.getString(if (micEnabled) R.string.viewer_chip_mute_mic else R.string.viewer_chip_mic), CastToolbarGlyph.MIC)
        chrome.camBtn.setAction(activity.getString(if (cameraEnabled) R.string.viewer_chip_stop_camera else R.string.viewer_chip_camera), CastToolbarGlyph.CAMERA)
        chrome.flipCamBtn.visibility = if (cameraEnabled) View.VISIBLE else View.GONE
    }
}
