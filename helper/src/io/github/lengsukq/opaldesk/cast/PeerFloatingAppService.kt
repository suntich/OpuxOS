package io.github.lengsukq.opaldesk.cast

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opaldesk.net.CastPort
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.window.CastContentPointer
import io.github.lengsukq.opaldesk.window.FloatingCastDock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Receiver-side system floating window overlay ([WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY])
 * that streams a single standalone app (`SESSION_ROLE_STANDALONE_APP`) from a paired remote OpalDesk
 * device so the user can operate local apps simultaneously while interacting with the remote app.
 *
 * Strictly gated behind standard Android [Settings.canDrawOverlays] permission (zero OEM hacks).
 */
class PeerFloatingAppService : Service() {

    data class ActiveFloatingInfo(
        val host: String,
        val port: Int,
        val peerName: String,
        val appPackage: String,
        val appLabel: String,
        val isMirror: Boolean = false,
    )

    companion object {
        internal const val TAG = "OpalFloatingApp"
        private const val CHANNEL_ID = "opaldesk_floating_app"
        private const val NOTIF_ID = 3930
        private const val MUTEX_TAG = "floating_app"
        const val MIRROR_SENTINEL_PKG = "__opaldesk_mirror__"

        const val ACTION_START = "io.github.lengsukq.opaldesk.FLOATING_APP_START"
        const val ACTION_STOP = "io.github.lengsukq.opaldesk.FLOATING_APP_STOP"

        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_PEER_LABEL = "peer_label"
        const val EXTRA_APP_PACKAGE = "app_pkg"
        const val EXTRA_APP_ACTIVITY = "app_cls"
        const val EXTRA_APP_LABEL = "app_label"
        const val EXTRA_APP_USER_ID = "app_user_id"
        const val EXTRA_HANDOVER_TOKEN = "handover_token"
        const val EXTRA_IS_MIRROR = "is_mirror"

        private val _activeFlow = MutableStateFlow<ActiveFloatingInfo?>(null)
        val activeFlow: StateFlow<ActiveFloatingInfo?> = _activeFlow.asStateFlow()

        fun start(
            ctx: Context,
            host: String,
            port: Int,
            peerLabel: String,
            appPackage: String,
            appActivity: String,
            appLabel: String,
            appUserId: Int = 0,
            handoverToken: String = "",
        ): Boolean {
            return startFloatingOverlayApp(
                ctx = ctx,
                host = host,
                port = port,
                peerLabel = peerLabel,
                appPackage = appPackage,
                appActivity = appActivity,
                appLabel = appLabel,
                appUserId = appUserId,
                handoverToken = handoverToken,
                isMirror = false,
            )
        }

        fun startMirror(
            ctx: Context,
            host: String,
            port: Int,
            peerLabel: String,
            handoverToken: String = "",
        ): Boolean {
            return startFloatingOverlayApp(
                ctx = ctx,
                host = host,
                port = port,
                peerLabel = peerLabel,
                appPackage = MIRROR_SENTINEL_PKG,
                appActivity = "",
                appLabel = "",
                appUserId = 0,
                handoverToken = handoverToken,
                isMirror = true,
            )
        }

        fun stop(ctx: Context) {
            try {
                ctx.applicationContext.stopService(Intent(ctx.applicationContext, PeerFloatingAppService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    internal var rootView: View? = null
    internal var layoutParams: WindowManager.LayoutParams? = null
    private var bubbleView: View? = null
    internal var floatingDock: FloatingCastDock? = null
    private val contentPointer = CastContentPointer()

    private var textureView: TextureView? = null
    private var activeSurface: Surface? = null
    private var statusDotView: View? = null
    private var titleTextView: TextView? = null
    internal var blackoutBtnContainer: FrameLayout? = null
    internal var blackoutIconView: MirrorGlyphIconView? = null
    internal var imeBtnContainer: FrameLayout? = null
    internal var imeIconView: MirrorGlyphIconView? = null
    private var overlayBanner: LinearLayout? = null
    private var overlayBannerText: TextView? = null
    private var overlayRetryBtn: TextView? = null
    private var imeInputBar: LinearLayout? = null
    private var imeEditText: EditText? = null

    internal var client: OpalCastPeerClient? = null
    private var wifiLowLatencyLock: WifiLowLatencyLock? = null
    internal var host: String = ""
    internal var port: Int = CastPort.DEFAULT
    internal var peerLabel: String = ""
    private var appPackage: String = ""
    private var appActivity: String = ""
    private var appLabel: String = ""
    private var appUserId: Int = 0
    private var handoverToken: String = ""
    internal var isMirrorMode = false
    private var attachedMirrorMode: Boolean? = null
    internal var remoteBlackout = false
    internal var mirrorVideoW = 1080
    internal var mirrorVideoH = 2400
    private var lastSnappedMirrorW = 0
    private var lastSnappedMirrorH = 0
    internal var isLandscape = false
    private var isCollapsed = false
    internal var isImeBarVisible = false
    private var lastInputModality: io.github.lengsukq.opaldesk.ime.InputModality =
        io.github.lengsukq.opaldesk.ime.InputModality.UNKNOWN
    private var lastTouchDownUptimeMs: Long = 0L

    internal var expandedW = 0
    internal var expandedH = 0
    internal var savedX = 48
    internal var savedY = 140

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(io.github.lengsukq.opaldesk.prefs.OpalLocalePolicy.wrapContext(newBase))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val nextHost = intent?.getStringExtra(EXTRA_HOST).orEmpty().trim()
        val nextPort = if (intent?.hasExtra(EXTRA_PORT) == true) intent.getIntExtra(EXTRA_PORT, 0) else CastPort.DEFAULT
        val nextIsMirror = intent?.getBooleanExtra(EXTRA_IS_MIRROR, false) == true
        val nextPkg = intent?.getStringExtra(EXTRA_APP_PACKAGE).orEmpty().trim()
            .ifBlank { if (nextIsMirror) MIRROR_SENTINEL_PKG else "" }
        val nextCls = if (nextIsMirror) "" else intent?.getStringExtra(EXTRA_APP_ACTIVITY).orEmpty().trim()
        val nextUserId = if (nextIsMirror) 0 else (intent?.getIntExtra(EXTRA_APP_USER_ID, 0) ?: 0).coerceAtLeast(0)
        val nextPeerLabel = intent?.getStringExtra(EXTRA_PEER_LABEL).orEmpty().ifBlank { nextHost }
        val nextAppLabel = intent?.getStringExtra(EXTRA_APP_LABEL).orEmpty().ifBlank {
            if (nextIsMirror) getString(R.string.floating_mirror_title, nextPeerLabel) else nextPkg
        }
        val nextHandover = intent?.getStringExtra(EXTRA_HANDOVER_TOKEN).orEmpty().trim()

        // Always satisfy startForegroundService() contract before any early validation stopSelf().
        startForegroundNotification(
            nextAppLabel.ifBlank { getString(if (nextIsMirror) R.string.picker_mirror_btn else R.string.floating_remote_app) },
            nextPeerLabel.ifBlank { getString(R.string.common_peer_device) },
            nextIsMirror,
        )

        if (!Settings.canDrawOverlays(this)) {
            OpalLogStore.w(TAG, "Aborting start: SYSTEM_ALERT_WINDOW permission not granted")
            Toast.makeText(this, getString(R.string.floating_need_overlay), Toast.LENGTH_SHORT).show()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        if (nextPort !in 1..65535) {
            Toast.makeText(this, R.string.cast_invalid_port, Toast.LENGTH_SHORT).show()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        if (nextHost.isEmpty() || (!nextIsMirror && nextPkg.isEmpty())) {
            OpalLogStore.w(TAG, "Aborting start: missing host or appPackage (mirror=$nextIsMirror pkg='$nextPkg')")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        // Strict one-way casting mutex guard
        val remoteSt = BridgeClient.remoteStatusFlow.value
        val check = OpalPeerCastMutex.validateStartReceiving(
            daemonSending = remoteSt.blocksPeerReceiving,
            sendingPeerName = remoteSt.peerName,
            targetHost = nextHost,
            selfLanIp = remoteSt.lanIp,
        )
        if (!check.allowed || !OpalPeerCastMutex.beginReceiving(nextHost, nextPort, nextPeerLabel, MUTEX_TAG)) {
            OpalLogStore.w(TAG, "Aborting start: cast mutex rejected (${check.reason.ifBlank { "busy" }})")
            Toast.makeText(this, check.reason.ifBlank { getString(R.string.floating_start_blocked) }, Toast.LENGTH_LONG).show()
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        OpalPeerDiscovery.stopAdvertise()
        if (remoteSt.wifiEnabled) {
            BridgeClient.setWifiStreamEnabledAsync(false)
        }

        floatingDock?.resetForSession()
        val modeChanged = (attachedMirrorMode != null && attachedMirrorMode != nextIsMirror)
        host = nextHost
        port = nextPort
        peerLabel = nextPeerLabel
        appPackage = nextPkg
        appActivity = nextCls
        appLabel = nextAppLabel
        appUserId = nextUserId
        handoverToken = nextHandover
        isMirrorMode = nextIsMirror
        remoteBlackout = false
        lastSnappedMirrorW = 0
        lastSnappedMirrorH = 0

        _activeFlow.value = ActiveFloatingInfo(host, port, peerLabel, appPackage, appLabel, isMirror = isMirrorMode)
        if (!isMirrorMode) {
            AppPrefs.recordAppLaunch(this, nextPkg)
        }

        tearDownSessionOnly()
        if (modeChanged) {
            removeAllOverlayViews()
            attachedMirrorMode = null
        }
        ensureFloatingWindowAttached()
        connectRemoteSession()
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        floatingDock?.onDisplayChanged()
    }

    override fun onDestroy() {
        tearDownSessionOnly()
        removeAllOverlayViews()
        attachedMirrorMode = null
        _activeFlow.value = null
        OpalPeerCastMutex.endReceiving(MUTEX_TAG)
        super.onDestroy()
    }

    internal fun tearDownSessionOnly() {
        if (isImeBarVisible) hideImeBar()
        contentPointer.reset()
        client?.stop()
        client = null
        wifiLowLatencyLock?.release()
    }

    private fun connectRemoteSession() {
        updateOverlayStatus("正在连接 $peerLabel…", dotColor = 0xFFF59E0B.toInt(), showRetry = false)
        val pendingHandover = handoverToken
        handoverToken = "" // single-use in memory only
        val (peerClient, wifiLock) = createAndStartFloatingPeerClient(
            ctx = this,
            mainHandler = mainHandler,
            host = host,
            port = port,
            isMirrorMode = isMirrorMode,
            appPackage = appPackage,
            appActivity = appActivity,
            appUserId = appUserId,
            expandedW = expandedW,
            expandedH = expandedH,
            handoverToken = pendingHandover,
            existingWifiLock = wifiLowLatencyLock,
            activeSurface = activeSurface,
            callbacks = FloatingSessionCallbacks(
                onWaitingForApproval = {
                    updateOverlayStatus("等待对方设备点击允许…", dotColor = 0xFFF59E0B.toInt(), showRetry = false)
                },
                onAuthenticated = { peerName, _, _ ->
                    peerLabel = peerName.ifBlank { peerLabel }
                    if (isMirrorMode) {
                        appLabel = "$peerLabel · 主屏镜像"
                        titleTextView?.text = peerLabel
                    }
                    _activeFlow.value = ActiveFloatingInfo(
                        host, port, peerLabel, appPackage, appLabel, isMirror = isMirrorMode,
                    )
                    val startHint = if (isMirrorMode) "正在镜像 $peerLabel 主屏…" else "正在启动 $appLabel…"
                    updateOverlayStatus(startHint, dotColor = 0xFF10B981.toInt(), showRetry = false)
                },
                onRemoteBlackoutChanged = { blackout ->
                    remoteBlackout = blackout
                    refreshBlackoutPillAppearance()
                },
                onVideoSizeChanged = { width, height, _ ->
                    val safeW = width.coerceAtLeast(2)
                    val safeH = height.coerceAtLeast(2)
                    try { textureView?.surfaceTexture?.setDefaultBufferSize(safeW, safeH) } catch (_: Throwable) {}
                    floatingDock?.updateVideoSize(safeW, safeH)
                    if (isMirrorMode) {
                        mirrorVideoW = safeW
                        mirrorVideoH = safeH
                        reconcileMirrorFrameIfExpanded()
                    }
                    statusDotView?.background = circleDrawable(0xFF28C840.toInt())
                    overlayBanner?.visibility = View.GONE
                },
                onRemoteImeRequest = { show, _ ->
                    if (show && !isCollapsed && floatingDock?.compact != true && floatingDock?.moving != true) {
                        val physKbd = hasConnectedPhysicalKeyboard(this)
                        val elapsedTouch = if (lastTouchDownUptimeMs > 0L) {
                            (android.os.SystemClock.uptimeMillis() - lastTouchDownUptimeMs).coerceAtLeast(0L)
                        } else {
                            Long.MAX_VALUE
                        }
                        val shouldShowSoft = io.github.lengsukq.opaldesk.ime.OpalDeskImeChannelCore
                            .shouldAutoShowSoftKeyboardForModality(
                                physicalKeyboardDetected = physKbd,
                                showImeWithHardKeyboardMode = AppPrefs.hardKbdSoftImeModeFlow.value,
                                lastModality = lastInputModality,
                                msSinceLastPointerDown = elapsedTouch,
                            )
                        showImeBar(showSoftKeyboard = shouldShowSoft)
                    } else if (!show && isImeBarVisible) {
                        hideImeBar()
                    }
                },
                onError = { message ->
                    OpalLogStore.w(TAG, "Remote floating session error (mirror=$isMirrorMode pkg=$appPackage): $message")
                    updateOverlayStatus(message, dotColor = 0xFFEF4444.toInt(), showRetry = true)
                },
                onDisconnected = { reason ->
                    OpalLogStore.i(TAG, "Remote floating session disconnected (mirror=$isMirrorMode pkg=$appPackage): $reason")
                    if (isImeBarVisible) hideImeBar()
                    if (reason == "app_exited" || reason == "Session closed" || reason == "Replaced by new session") {
                        stopSelf()
                        return@FloatingSessionCallbacks
                    }
                    if (overlayBanner?.visibility != View.VISIBLE || overlayRetryBtn?.visibility != View.VISIBLE) {
                        updateOverlayStatus(reason.ifBlank { "连接已断开" }, dotColor = 0xFFEF4444.toInt(), showRetry = true)
                    }
                },
            ),
        )
        client = peerClient
        wifiLowLatencyLock = wifiLock
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureFloatingWindowAttached() {
        if (rootView != null) {
            titleTextView?.text = if (isMirrorMode) peerLabel else appLabel
            if (isCollapsed) expandFromBubble()
            return
        }
        val windowManager = wm ?: return
        val bounds = computeInitialFloatingBounds(
            ctx = this,
            isMirrorMode = isMirrorMode,
            isLandscape = isLandscape,
            mirrorVideoW = mirrorVideoW,
            mirrorVideoH = mirrorVideoH,
            chromeHeightPx = floatingChromeHeightPx(),
        )
        expandedW = bounds.width
        expandedH = bounds.height
        savedX = bounds.x
        savedY = bounds.y

        AppPrefs.hydrateFlows(this)
        val theme = resolveFloatingOverlayTheme(this)
        val container = buildFloatingRootContainer(
            ctx = this,
            theme = theme,
            onOutsideTouch = {
                if (isImeBarVisible) hideImeBar()
            },
            onDispatchOverlayKey = ::handleFloatingOverlayKeyEvent,
        )
        container.setOnGenericMotionListener { v, ev ->
            floatingDock?.let { it.compact || it.moving } == true ||
                client?.handleGenericMouseMotion(ev, v.width, v.height) == true
        }

        // ---- Authentic macOS Liquid Frosted Glass Title Bar (40dp) ----
        val headerRefs = buildFloatingHeaderBar(
            ctx = this,
            isMirrorMode = isMirrorMode,
            isDark = theme.isDark,
            headerBg = theme.headerBg,
            titleInk = theme.titleInk,
            pillBg = theme.pillBg,
            pillBorder = theme.pillBorder,
            pillInk = theme.pillInk,
            initialTitle = if (isMirrorMode) peerLabel else appLabel,
            remoteBlackout = remoteBlackout,
            onClose = { stopSelf() },
            onCollapse = { collapseToBubble() },
            onZoomOrRotate = { if (isMirrorMode) expandMirrorToFullscreen() else toggleOrientation() },
            onToggleBlackout = {
                val next = !remoteBlackout
                remoteBlackout = next
                refreshBlackoutPillAppearance()
                client?.sendSystemAction(OpalCastPeerClient.SYS_TOGGLE_BLACKOUT, if (next) 1 else 0)
            },
            onBack = { client?.sendSystemAction(OpalCastPeerClient.SYS_BACK) },
            onToggleIme = ::toggleImeBar,
        )
        statusDotView = headerRefs.statusDotView
        titleTextView = headerRefs.titleTextView
        blackoutBtnContainer = headerRefs.blackoutBtnContainer
        blackoutIconView = headerRefs.blackoutIconView
        imeBtnContainer = headerRefs.imeBtnContainer
        imeIconView = headerRefs.imeIconView
        if (isMirrorMode) {
            refreshBlackoutPillAppearance()
            refreshImeButtonAppearance()
        }
        container.addView(headerRefs.headerView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        // Hairline macOS titlebar separator
        container.addView(
            View(this).apply { setBackgroundColor(theme.dividerColor) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max(1, dp(1))),
        )

        // ---- Optional Inline IME Input Bar (hidden by default so touches outside go to local apps) ----
        val (imeBar, edit) = buildFloatingImeInputBar(
            ctx = this,
            isDark = theme.isDark,
            imeBarBg = theme.imeBarBg,
            titleInk = theme.titleInk,
            appLabel = appLabel,
            onSendText = ::sendImeBarText,
        )
        imeEditText = edit
        imeInputBar = imeBar
        container.addView(imeBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- Live Zero-Flicker Opaque TextureView Content Area + Status Overlay + Corner Resize Handle ----
        val bodyRefs = buildFloatingContentBody(
            ctx = this,
            canvasBg = theme.canvasBg,
            bannerBg = theme.bannerBg,
            titleInk = theme.titleInk,
            getClient = { client },
            allowInput = { floatingDock?.let { !it.compact && !it.moving } ?: true },
            contentPointer = contentPointer,
            onPointerDown = { isMouse ->
                if (isMouse) {
                    lastInputModality = io.github.lengsukq.opaldesk.ime.InputModality.MOUSE
                } else {
                    lastInputModality = io.github.lengsukq.opaldesk.ime.InputModality.TOUCH
                    lastTouchDownUptimeMs = android.os.SystemClock.uptimeMillis()
                }
            },
            onSurfaceReady = { surf ->
                activeSurface?.release()
                activeSurface = surf
                client?.attachSurface(surf)
            },
            onSurfaceDestroyed = {
                client?.attachSurface(null)
                activeSurface?.release()
                activeSurface = null
            },
            onFirstFrameUpdated = {
                if (overlayBanner?.visibility == View.VISIBLE) {
                    overlayBanner?.visibility = View.GONE
                }
            },
            onRetry = {
                tearDownSessionOnly()
                connectRemoteSession()
            },
        )
        val body = bodyRefs.bodyView
        textureView = bodyRefs.textureView
        overlayBanner = bodyRefs.overlayBanner
        overlayBannerText = bodyRefs.overlayBannerText
        overlayRetryBtn = bodyRefs.overlayRetryBtn

        // Sleek macOS 2-line diagonal bottom-right resize grip matching CompositorWindowNode
        val resizeGrip = buildFloatingResizeGripView(this, theme.isDark)
        installResizeListener(resizeGrip)
        if (!isMirrorMode) {
            body.addView(
                resizeGrip,
                FrameLayout.LayoutParams(dp(34), dp(34), Gravity.BOTTOM or Gravity.END),
            )
        }

        container.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        if (isMirrorMode) {
            // Refined symmetric macOS/Liquid-Glass bottom navigation bezel with vector icons (Back / Home / Recents)
            container.addView(
                View(this).apply { setBackgroundColor(theme.dividerColor) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max(1, dp(1))),
            )
            val bottomFrame = buildFloatingMirrorBottomBar(
                ctx = this,
                isDark = theme.isDark,
                headerBg = theme.headerBg,
                resizeGrip = resizeGrip,
                onBack = { client?.sendSystemAction(OpalCastPeerClient.SYS_BACK) },
                onHome = { client?.sendSystemAction(OpalCastPeerClient.SYS_HOME) },
                onRecents = { client?.sendSystemAction(OpalCastPeerClient.SYS_RECENTS) },
            )
            container.addView(
                bottomFrame,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)),
            )
        }

        val lp = buildFloatingOverlayLayoutParams(expandedW, expandedH, savedX, savedY)

        try {
            windowManager.addView(container, lp)
            rootView = container
            layoutParams = lp
            attachedMirrorMode = isMirrorMode
            floatingDock = FloatingCastDock(
                container, bodyRefs.textureView, headerRefs.headerView, resizeGrip,
                scope = if (isMirrorMode) "mirror_overlay" else "app_overlay",
                restoreLabel = getString(R.string.cast_edge_restore_window),
                windowManager = { wm }, params = { layoutParams }, update = ::safeUpdateViewLayout,
                canStartDrag = { !contentPointer.forwarding },
                onBeforeDock = { if (isImeBarVisible) hideImeBar() },
                onNormalPosition = { savedX = it.x; savedY = it.y },
                onRestored = ::reconcileMirrorFrameIfExpanded,
            ).also { it.onDisplayChanged() }
            OpalLogStore.i(
                TAG,
                "Attached overlay ${expandedW}x${expandedH} at ($savedX,$savedY) " +
                    "screen=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels} " +
                    "density=${resources.displayMetrics.density} mirror=$isMirrorMode landscape=$isLandscape pkg=$appPackage",
            )
        } catch (t: Throwable) {
            OpalLogStore.e(TAG, "Failed to attach floating overlay", t)
            Toast.makeText(this, "无法创建悬浮窗：${t.message}", Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    private fun reconcileMirrorFrameIfExpanded() {
        if (!isMirrorMode || floatingDock?.let { it.compact || it.moving } == true) return
        if (mirrorVideoW == lastSnappedMirrorW && mirrorVideoH == lastSnappedMirrorH) return
        lastSnappedMirrorW = mirrorVideoW
        lastSnappedMirrorH = mirrorVideoH
        snapWindowToMirrorAspect(mirrorVideoW, mirrorVideoH)
    }

    private fun showImeBar(showSoftKeyboard: Boolean = true) {
        val lp = layoutParams ?: return
        val rv = rootView ?: return
        val bar = imeInputBar ?: return
        val edit = imeEditText ?: return
        isImeBarVisible = true
        refreshImeButtonAppearance()
        showFloatingImeBarOverlay(
            ctx = this,
            tag = TAG,
            mainHandler = mainHandler,
            lp = lp,
            rv = rv,
            bar = bar,
            edit = edit,
            showSoftKeyboard = showSoftKeyboard,
            isStillVisible = { isImeBarVisible },
            onUpdateLayout = ::safeUpdateViewLayout,
        )
    }

    private fun toggleImeBar() {
        if (!isImeBarVisible) showImeBar(showSoftKeyboard = true) else hideImeBar()
    }

    private fun hideImeBar() {
        isImeBarVisible = false
        refreshImeButtonAppearance()
        hideFloatingImeBarOverlay(
            ctx = this,
            lp = layoutParams,
            rv = rootView,
            bar = imeInputBar,
            edit = imeEditText,
            onUpdateLayout = ::safeUpdateViewLayout,
        )
    }

    private fun sendImeBarText() {
        val edit = imeEditText ?: return
        val txt = edit.text?.toString().orEmpty()
        if (txt.isNotEmpty()) {
            client?.sendTextEvent(txt, commitPaste = true)
            edit.setText("")
        } else {
            client?.sendKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, 0, 0)
            client?.sendKeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER, 0, 0)
        }
    }

    private fun handleFloatingOverlayKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
            io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher.isPhysicalKeyboardEvent(event)
        ) {
            lastInputModality = io.github.lengsukq.opaldesk.ime.InputModality.KEYBOARD
        }
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK ||
            event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
        ) {
            if (isImeBarVisible) {
                if (event.action == android.view.KeyEvent.ACTION_UP) {
                    hideImeBar()
                }
                return true
            }
        }
        if (!isImeBarVisible) return false
        if (event.action != android.view.KeyEvent.ACTION_DOWN && event.action != android.view.KeyEvent.ACTION_UP) {
            return false
        }
        if (!io.github.lengsukq.opaldesk.ui.WorkstationKeyDispatcher.isForwardableKey(event.keyCode)) {
            return false
        }
        val editEmpty = imeEditText?.text.isNullOrEmpty()
        val isEmptyNavKey = editEmpty && when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_DEL,
            android.view.KeyEvent.KEYCODE_FORWARD_DEL,
            android.view.KeyEvent.KEYCODE_DPAD_UP,
            android.view.KeyEvent.KEYCODE_DPAD_DOWN,
            android.view.KeyEvent.KEYCODE_DPAD_LEFT,
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
            android.view.KeyEvent.KEYCODE_TAB,
            -> true
            else -> false
        }
        if (isDirectWorkstationShortcut(event) || isEmptyNavKey) {
            client?.sendKeyEvent(event.action, event.keyCode, event.metaState, event.repeatCount)
            return true
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun collapseToBubble() {
        if (isCollapsed) return
        hideImeBar()
        isCollapsed = true
        rootView?.visibility = View.GONE

        val windowManager = wm ?: return
        val (pill, bLp) = buildFloatingCollapseBubble(
            ctx = this,
            isMirrorMode = isMirrorMode,
            appLabel = appLabel,
            savedX = savedX,
            savedY = savedY,
            onUpdateLayout = ::safeUpdateViewLayout,
            onExpand = ::expandFromBubble,
        )
        try {
            windowManager.addView(pill, bLp)
            bubbleView = pill
        } catch (_: Throwable) {
            expandFromBubble()
        }
    }

    private fun expandFromBubble() {
        isCollapsed = false
        bubbleView?.let { b ->
            try { wm?.removeView(b) } catch (_: Throwable) {}
        }
        bubbleView = null
        rootView?.visibility = View.VISIBLE
        client?.requestKeyFrame()
    }

    private fun updateOverlayStatus(text: String, dotColor: Int, showRetry: Boolean) {
        statusDotView?.background = circleDrawable(dotColor)
        overlayBannerText?.text = text
        overlayRetryBtn?.visibility = if (showRetry) View.VISIBLE else View.GONE
        overlayBanner?.visibility = View.VISIBLE
    }

    private fun removeAllOverlayViews() {
        floatingDock?.release()
        floatingDock = null
        isCollapsed = false
        bubbleView?.let { v ->
            try { wm?.removeView(v) } catch (_: Throwable) {}
        }
        bubbleView = null
        rootView?.let { v ->
            try { wm?.removeView(v) } catch (_: Throwable) {}
        }
        rootView = null
        layoutParams = null
        activeSurface?.release()
        activeSurface = null
    }

    internal fun safeUpdateViewLayout(view: View, params: WindowManager.LayoutParams) {
        try {
            wm?.updateViewLayout(view, params)
        } catch (_: Throwable) {
        }
    }

    private fun circleDrawable(color: Int): GradientDrawable = floatingCircleDrawable(color)

    internal fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun stopForegroundAndSelf() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun startForegroundNotification(appTitle: String, hostName: String, mirror: Boolean = false) {
        startFloatingForegroundNotification(
            service = this,
            tag = TAG,
            channelId = CHANNEL_ID,
            notifId = NOTIF_ID,
            appTitle = appTitle,
            hostName = hostName,
            mirror = mirror,
        )
    }
}
