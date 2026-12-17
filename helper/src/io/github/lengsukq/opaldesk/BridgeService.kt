package io.github.lengsukq.opaldesk

import android.app.Activity
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Display
import io.github.lengsukq.opaldesk.adb.AdbProcessRunner
import io.github.lengsukq.opaldesk.cast.OpalPeerDiscovery
import io.github.lengsukq.opaldesk.cast.PeerFloatingAppService
import io.github.lengsukq.opaldesk.cast.WifiLowLatencyLock
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchState
import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchTracker
import io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.homeModeForNextLaunch
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.PendingPairingRequest
import io.github.lengsukq.opaldesk.service.BridgeServiceLifecyclePolicy
import io.github.lengsukq.opaldesk.service.DisplayLaunchHelper
import io.github.lengsukq.opaldesk.web.WebActivationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Lightweight foreground session service and automatic USB-C / HDMI external physical monitor watcher.
 *
 * Requires ZERO overlay (`SYSTEM_ALERT_WINDOW`) or Accessibility permissions: when a physical
 * external display is connected, automatically projects [ExternalDesktopActivity] onto that display.
 */
class BridgeService : Service() {
    companion object {
        internal const val TAG = "OpalBridgeService"
        internal const val CHANNEL_ID = "opaldesk_compositor_session"
        internal const val NOTIF_ID = 3910
        private const val PAIRING_CHANNEL_ID = "opaldesk_pairing_requests"
        private const val PAIRING_NOTIF_ID = 3915

        fun updatePairingNotification(ctx: Context?, pending: PendingPairingRequest?) {
            val appCtx = ctx?.applicationContext ?: return
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            // Reverse approvals require the physical QR scan in the app.
            if (pending == null || pending.requiresQrProof) {
                nm.cancel(PAIRING_NOTIF_ID)
                return
            }
            val ch = NotificationChannel(
                PAIRING_CHANNEL_ID,
                "无线投屏连接确认",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "当局域网内其他设备请求连接投屏时立即弹出确认横幅"
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)

            val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val openPi = PendingIntent.getActivity(
                appCtx,
                3916,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            fun buildAction(code: Int, decision: Int, label: String): Notification.Action {
                val i = Intent(appCtx, PairingActionReceiver::class.java).apply {
                    action = PairingActionReceiver.ACTION_PAIRING_DECISION
                    putExtra(PairingActionReceiver.EXTRA_REQUEST_ID, pending.requestId)
                    putExtra(PairingActionReceiver.EXTRA_DECISION, decision)
                }
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    code,
                    i,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                return Notification.Action.Builder(null, label, pi).build()
            }

            val remainingMs = (pending.expiresAtMs - System.currentTimeMillis()).coerceIn(5_000L, 65_000L)
            val peerDesc = if (pending.peerIp.isNotBlank()) "${pending.clientName} (${pending.peerIp})" else pending.clientName
            val notif = Notification.Builder(appCtx, PAIRING_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_opaldesk)
                .setContentTitle("收到投屏连接请求")
                .setContentText("$peerDesc 请求连接本机，是否允许？")
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(openPi)
                .setAutoCancel(false)
                .setTimeoutAfter(remainingMs)
                .addAction(buildAction(3921, BridgeProtocol.PairingDecision.APPROVE_PERMANENT, "永久允许"))
                .addAction(buildAction(3922, BridgeProtocol.PairingDecision.APPROVE_ONCE, "仅本次允许"))
                .addAction(buildAction(3923, BridgeProtocol.PairingDecision.REJECT, "拒绝"))
                .build()
            try {
                nm.notify(PAIRING_NOTIF_ID, notif)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to post pairing notification: ${t.message}")
            }
        }

        internal fun failPhysicalLaunch(displayId: Int, token: Long, reservation: PhysicalLaunchGrant? = null) {
            reservation?.let(DesktopSessionCoordinator::cancelPhysicalLaunch)
            if (ExternalAutoLaunchState.tracker.failLaunch(displayId, token)) {
                DesktopSessionCoordinator.abortPhysicalLaunch(token)
                OpalLogStore.w("OpalExtDesktop", "Physical launch failed displayId=$displayId token=$token")
                BridgeClient.mainHandler.postDelayed({ requestExternalAutoScan() }, ExternalAutoLaunchTracker.RETRY_DELAY_MS)
            }
        }

        internal fun withPhysicalLaunchReservation(displayId: Int, token: Long, launch: (PhysicalLaunchGrant) -> Unit) {
            DesktopSessionCoordinator.reservePhysicalLaunchAsync(displayId) { reservation ->
                if (reservation == null) {
                    failPhysicalLaunch(displayId, token)
                    return@reservePhysicalLaunchAsync
                }
                if (!ExternalAutoLaunchState.tracker.isPending(displayId, token)) {
                    DesktopSessionCoordinator.cancelPhysicalLaunch(reservation)
                    return@reservePhysicalLaunchAsync
                }
                BridgeClient.mainHandler.postDelayed({
                    if (ExternalAutoLaunchState.tracker.isPending(displayId, token)) failPhysicalLaunch(displayId, token, reservation)
                    else DesktopSessionCoordinator.cancelPhysicalLaunch(reservation)
                }, 13_000L)
                launch(reservation)
            }
        }

        internal fun requestExternalAutoScan() {
            val svc = activeInstance ?: return
            svc.handler.post { svc.scheduleDebouncedExternalDisplayAutoScan() }
        }

        @Volatile
        var sUserStopping: Boolean = false

        @Volatile
        private var activeInstance: BridgeService? = null
        private val foregroundStartGate = BridgeServiceLifecyclePolicy.StartGate()
        private val daemonRecoveryGate = BridgeServiceLifecyclePolicy.RecoveryGate()

        /** Recover only with an already enabled activation method and an existing foreground service. */
        internal fun recoverUnexpectedDaemonDeath() {
            val svc = activeInstance ?: return
            svc.handler.postDelayed({
                if (activeInstance !== svc || !svc.foregroundPromoted || sUserStopping ||
                    BridgeClient.isBinderAliveFast() || AdbBootstrap.isBootstrapActive()) return@postDelayed
                if (svc.daemonRecoveryJob?.isActive == true) return@postDelayed
                svc.daemonRecoveryJob = svc.serviceScope.launch {
                    // Binder ping can wait indefinitely for an unresponsive Shizuku process.
                    val (shizukuReady, rootReady) = withContext(Dispatchers.IO) {
                        val shizuku = AppPrefs.isAutoShizukuEnabled(svc) &&
                            io.github.lengsukq.opaldesk.adb.ShizukuBootstrap.isReadyAndGranted()
                        val root = AppPrefs.isAutoRootEnabled(svc) && AdbBootstrap.hasSuBinaryHint()
                        shizuku to root
                    }
                    if (activeInstance !== svc || !svc.foregroundPromoted || sUserStopping ||
                        BridgeClient.isBinderAliveFast() || AdbBootstrap.isBootstrapActive()) return@launch
                    val shizuku = shizukuReady && AppPrefs.isAutoShizukuEnabled(svc)
                    val root = rootReady && AppPrefs.isAutoRootEnabled(svc)
                    if (!shizuku && !root) return@launch
                    if (!daemonRecoveryGate.tryBegin(android.os.SystemClock.elapsedRealtime())) {
                        OpalLogStore.w("Service", "Daemon automatic recovery throttled; manual activation available")
                        return@launch
                    }
                    OpalLogStore.i("Service", "Recovering unexpectedly stopped daemon")
                    if (shizuku) AdbBootstrap.shizukuBootstrapAsync(svc, markAutoShizuku = false, listener = null, automatic = true)
                    else AdbBootstrap.rootBootstrapAsync(svc, markAutoRoot = false, listener = null, automatic = true)
                }
            }, 1500L)
        }

        internal val _externalDisplayFlow = MutableStateFlow<ExternalDisplayInfo?>(null)
        val externalDisplayFlow: StateFlow<ExternalDisplayInfo?> = _externalDisplayFlow.asStateFlow()

        internal val _detectedExternalDisplaysFlow = MutableStateFlow<List<ExternalDisplayInfo>>(emptyList())
        val detectedExternalDisplaysFlow: StateFlow<List<ExternalDisplayInfo>> =
            _detectedExternalDisplaysFlow.asStateFlow()

        fun requestExternalDisplayRescan(delayMs: Long = 0L) {
            val svc = activeInstance ?: return
            if (delayMs > 0L) {
                svc.handler.postDelayed({ svc.scanExternalDisplays(autoLaunchNew = false) }, delayMs)
            } else {
                svc.handler.post { svc.scanExternalDisplays(autoLaunchNew = false) }
            }
        }

        /**
         * Launches [ExternalDesktopActivity] onto [displayId] using the optimal hosting mode:
         * wireless Miracast / Wi-Fi Displays (or user-selected Presentation mode) open on
         * Display 0 and project a native [android.app.Presentation] onto the TV/monitor,
         * while wired USB-C / HDMI monitors default to Direct Extended launch with automatic
         * Presentation fallback.
         */
        fun markExternalDisplayUserDismissed(displayId: Int) {
            ExternalAutoLaunchState.tracker.markUserDismissed(displayId)
            OpalLogStore.i(
                "OpalExtDesktop",
                "User dismissed external desktop on displayId=$displayId (auto-relaunch suppressed until display removed or manual launch)",
            )
        }

        fun projectToDisplay(
            ctx: Context,
            displayId: Int,
            transport: ExternalDisplayTransport = ExternalDisplayTransport.WIRED,
            forcePresentation: Boolean = false,
            isPresentationCapable: Boolean = true,
            userInitiated: Boolean = true,
        ) {
            if (!DesktopSessionCoordinator.canProjectPhysical(transport == ExternalDisplayTransport.WIRELESS_TV, displayId)) {
                OpalLogStore.i("OpalExtDesktop", "Projection blocked by active desktop session")
                if (userInitiated) android.widget.Toast.makeText(ctx, R.string.toast_desktop_session_busy, android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            val dm = activeInstance?.displayManager ?: ctx.getSystemService(DisplayManager::class.java)
            if (displayId <= Display.DEFAULT_DISPLAY ||
                runCatching { dm?.getDisplay(displayId)?.isValid != true }.getOrDefault(true)
            ) {
                OpalLogStore.w("OpalExtDesktop", "Ignoring stale external displayId=$displayId")
                return
            }
            val activeSession = ExternalTrackpadBridge.sessionFlow.value
            if (activeSession.isPhysicalActive && activeSession.displayId == displayId) {
                OpalLogStore.i(
                    "OpalExtDesktop",
                    "Skipped auto-projection for displayId=$displayId (already active in ${activeSession.mode})",
                )
                return
            }
            val launchToken = ExternalAutoLaunchState.tracker.beginLaunch(
                displayId, userInitiated, workspaceMode = homeModeForNextLaunch(),
            )
            if (launchToken < 0L) {
                OpalLogStore.i(
                    "OpalExtDesktop",
                    "Suppressed auto-projection for user-dismissed displayId=$displayId",
                )
                return
            }
            logPrimaryDisplayConfiguration(ctx, "before_launch", displayId)
            val isWireless = transport == ExternalDisplayTransport.WIRELESS_TV
            val displayFlags = activeInstance?.displayManager?.let { dm ->
                runCatching { dm.getDisplay(displayId)?.flags }.getOrNull()
            } ?: if (isPresentationCapable) ExternalDisplayPolicy.FLAG_PRESENTATION else 0
            val preferPresentation = isPresentationCapable && (
                forcePresentation || ExternalAutoLaunchState.stabilityTracker.shouldPreferPresentation(
                    transport = transport,
                    projectionModePref = if (transport == ExternalDisplayTransport.WIRED &&
                        AppPrefs.isWiredStabilityCompatibilityEnabled(ctx)
                    ) AppPrefs.PROJECTION_MODE_PRESENTATION else AppPrefs.getExternalProjectionMode(ctx),
                    isPresentationCapable = isPresentationCapable,
                    displayFlags = displayFlags,
                )
            )
            val intent = Intent(ctx, ExternalDesktopActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                )
                putExtra(ExternalDesktopActivity.EXTRA_TARGET_DISPLAY_ID, displayId)
                putExtra(ExternalDesktopActivity.EXTRA_PREFER_PRESENTATION, preferPresentation)
                putExtra(ExternalDesktopActivity.EXTRA_IS_WIRELESS_DISPLAY, isWireless)
            }
            withPhysicalLaunchReservation(displayId, launchToken) { reservation ->
                intent.putExtra(ExternalDesktopActivity.EXTRA_PHYSICAL_RESERVATION, reservation.generation.toString())
                intent.putExtra(ExternalDesktopActivity.EXTRA_PHYSICAL_LAUNCH_TOKEN, launchToken.toString())
                if (preferPresentation) {
                    if (!DisplayLaunchHelper.launchOnDisplay0(ctx, intent)) failPhysicalLaunch(displayId, launchToken, reservation)
                    return@withPhysicalLaunchReservation
                }
                // Prefer the shell Direct Extended launch; the same reservation covers Presentation fallback.
                val appCtx = ctx.applicationContext
                BridgeClient.launchExternalDesktopOnDisplayAsync(displayId, isWireless, reservation, launchToken) { ok ->
                    if (!ok) {
                        if (!ExternalAutoLaunchState.tracker.isPending(displayId, launchToken)) {
                            OpalLogStore.i(
                                "OpalExtDesktop",
                                "Cancelled fallback launch for user-dismissed displayId=$displayId",
                            )
                            DesktopSessionCoordinator.cancelPhysicalLaunch(reservation)
                            return@launchExternalDesktopOnDisplayAsync
                        }
                        if (runCatching { dm?.getDisplay(displayId)?.isValid != true }.getOrDefault(true)) {
                            failPhysicalLaunch(displayId, launchToken, reservation)
                            return@launchExternalDesktopOnDisplayAsync
                        }
                        intent.putExtra(ExternalDesktopActivity.EXTRA_SHELL_LAUNCHED, true)
                        val fallbackToDisplay0 =
                            ExternalDisplayPolicy.shouldFallbackToDisplay0AfterShellFailure(isPresentationCapable)
                        OpalLogStore.w(
                            "OpalExtDesktop",
                            "Shell direct launch failed for displayId=$displayId " +
                                "(presCapable=$isPresentationCapable) -> falling back to " +
                                if (fallbackToDisplay0) "Display 0 Presentation host" else "client display launch",
                        )
                        val started = if (fallbackToDisplay0) {
                            intent.putExtra(ExternalDesktopActivity.EXTRA_PREFER_PRESENTATION, true)
                            DisplayLaunchHelper.launchOnDisplay0(appCtx, intent)
                        } else {
                            DisplayLaunchHelper.launchOnDisplay(appCtx, intent, displayId)
                        }
                        if (!started) failPhysicalLaunch(displayId, launchToken, reservation)
                    }
                }
            }
        }

        fun ensureStarted(ctx: Context?, requireForegroundProcess: Boolean = false) {
            val appCtx = ctx?.applicationContext ?: return
            val running = activeInstance
            val alreadyFg = running?.foregroundPromoted == true
            if (BridgeServiceLifecyclePolicy.shouldRefreshRunningServiceOnly(sUserStopping, alreadyFg)) {
                running?.refreshActiveSessionFromHost()
                return
            }
            val importance = currentProcessImportance()
            if (!BridgeServiceLifecyclePolicy.shouldStartForegroundService(
                    userStopping = sUserStopping,
                    alreadyForegroundActive = alreadyFg,
                    requireForegroundProcess = requireForegroundProcess,
                    processImportance = importance,
                )
            ) {
                Log.d(TAG, "Skipping startForegroundService (requireFg=$requireForegroundProcess, importance=$importance)")
                return
            }
            if (!foregroundStartGate.tryBegin(android.os.SystemClock.uptimeMillis())) return
            try {
                val intent = Intent(appCtx, BridgeService::class.java)
                val liveActivity = ctx is Activity && !ctx.isFinishing && !ctx.isDestroyed
                if (BridgeServiceLifecyclePolicy.useVisibleActivityStart(Build.VERSION.SDK_INT, liveActivity, importance)) {
                    // A foreground Activity may start a normal service; onCreate
                    // promotes it before any display discovery or IPC.
                    appCtx.startService(intent)
                } else {
                    appCtx.startForegroundService(intent)
                }
            } catch (t: Throwable) {
                foregroundStartGate.finish()
                Log.d(TAG, "startForegroundService deferred: ${t.message}")
            }
        }

        private fun currentProcessImportance(): Int = try {
            val info = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(info)
            info.importance
        } catch (_: Throwable) {
            BridgeServiceLifecyclePolicy.IMPORTANCE_GONE
        }

        fun prepareUninstall(ctx: Context, keepConfig: Boolean, onResult: (Boolean) -> Unit) {
            val appCtx = ctx.applicationContext
            sUserStopping = true
            stopAuxiliaryServicesAndDiscovery(appCtx)
            io.github.lengsukq.opaldesk.cast.PeerCastViewerActivity.stopAll()
            ExternalTrackpadBridge.requestClosePhoneTrackpad()
            ExternalTrackpadBridge.getDirectSink()?.closeExternalDesktop()
            Thread({
                val cleaned = runCatching { BridgeClient.prepareUninstallSync(keepConfig) }.getOrDefault(false)
                runCatching { appCtx.stopService(Intent(appCtx, BridgeService::class.java)) }
                Handler(Looper.getMainLooper()).post { onResult(cleaned) }
            }, "OpalPrepareUninstall").start()
        }

        fun stopAllAndExit(ctx: Context) {
            val appCtx = ctx.applicationContext
            sUserStopping = true
            OpalLogStore.i("Service", "Stopping daemon and helper background services")
            stopAuxiliaryServicesAndDiscovery(appCtx)
            BridgeClient.shutdownDaemonAsync(closeWindows = true, removeTasks = false)
            runCatching { appCtx.stopService(Intent(appCtx, BridgeService::class.java)) }
        }

        /**
         * Performs an ordered full teardown: stops the daemon engine first and waits for it to exit,
         * then stops foreground/auxiliary services, local ADB server, all Activity tasks, and finally
         * terminates the app process itself.
         */
        fun completeExitApp(activity: Activity) {
            val appCtx = activity.applicationContext
            sUserStopping = true
            OpalLogStore.i("Service", "Complete exit requested by user: stopping daemon engine first")
            stopAuxiliaryServicesAndDiscovery(appCtx)
            ExternalTrackpadBridge.requestClosePhoneTrackpad()
            ExternalTrackpadBridge.getDirectSink()?.closeExternalDesktop()

            val finished = AtomicBoolean(false)
            val mainHandler = Handler(Looper.getMainLooper())
            val finishAndTerminate = Runnable {
                if (!finished.compareAndSet(false, true)) return@Runnable
                runCatching { appCtx.stopService(Intent(appCtx, BridgeService::class.java)) }
                runCatching {
                    val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    am?.appTasks?.forEach { task -> runCatching { task.finishAndRemoveTask() } }
                }
                runCatching { activity.finishAffinity() }
                runCatching { activity.finishAndRemoveTask() }
                mainHandler.postDelayed({
                    Process.killProcess(Process.myPid())
                    exitProcess(0)
                }, 120L)
            }

            // Hard safety watchdog so UI exit never stalls if IPC or local ADB hangs,
            // while giving the daemon enough time to finish closing VirtualDisplays and exit first.
            mainHandler.postDelayed(finishAndTerminate, 3500L)
            Thread({
                runCatching {
                    BridgeClient.shutdownDaemonSync(
                        closeWindows = true,
                        removeTasks = false,
                        waitForExitMs = 2000L,
                    )
                }
                runCatching { appCtx.stopService(Intent(appCtx, BridgeService::class.java)) }
                runCatching {
                    if (AdbProcessRunner.getPrivateAdbSocketFile(appCtx).exists()) {
                        AdbProcessRunner.stopLocalAdbServerSync(appCtx)
                    }
                }
                OpalLogStore.flushBlocking(220L)
                mainHandler.post(finishAndTerminate)
            }, "OpalCompleteExit").start()
        }

        private fun stopAuxiliaryServicesAndDiscovery(appCtx: Context) {
            runCatching { WebActivationService.stop(appCtx) }
            runCatching { PeerFloatingAppService.stop(appCtx) }
            runCatching { OpalPeerDiscovery.stopAdvertise() }
            runCatching { OpalPeerDiscovery.stopBrowsing() }
            runCatching { io.github.lengsukq.opaldesk.cast.BleNearbyService.stop() }
            runCatching { io.github.lengsukq.opaldesk.notifications.OpalCallControlBridge.stop(appCtx) }
            runCatching { AdbBootstrap.stopDiscovery() }
            runCatching { AdbBootstrap.cancelPairingNotification(appCtx) }
            runCatching { updatePairingNotification(appCtx, null) }
        }
    }

    data class ExternalDisplayMode(
        val width: Int,
        val height: Int,
        val refreshRateHz: Int,
        val isNativePhysical: Boolean = false,
        val isAnisotropySynthetic: Boolean = false,
    )

    data class ExternalDisplayInfo(
        val displayId: Int,
        val name: String,
        val width: Int,
        val height: Int,
        val refreshRateHz: Int,
        val supportedModes: List<ExternalDisplayMode> = emptyList(),
        val transport: ExternalDisplayTransport = ExternalDisplayTransport.WIRED,
        val isPresentationCapable: Boolean = true,
        val nativeWidth: Int = width,
        val nativeHeight: Int = height,
        val hasAnisotropyDistortion: Boolean = false,
        val logicalMirrorCollapsed: Boolean = false,
    ) {
        val isWirelessDisplay: Boolean
            get() = transport == ExternalDisplayTransport.WIRELESS_TV

        val isCustomSizeOverride: Boolean
            get() = ExternalDisplayPolicy.isCustomForcedOverride(width, height, nativeWidth, nativeHeight)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var daemonRecoveryJob: Job? = null
    private var senderWifiLowLatencyLock: WifiLowLatencyLock? = null
    internal var displayManager: DisplayManager? = null
    private var mediaRouter: MediaRouter? = null
    private var mediaRouterRegistered = false
    private var screenWakeReceiverRegistered = false
    private var pendingWiredAddScanRunnable: Runnable? = null
    private var wiredScanBurstStartMs: Long = -1L

    private fun scheduleDebouncedExternalDisplayAutoScan() {
        if (sUserStopping || activeInstance !== this) return
        val now = android.os.SystemClock.uptimeMillis()
        if (pendingWiredAddScanRunnable == null) wiredScanBurstStartMs = now
        pendingWiredAddScanRunnable?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            pendingWiredAddScanRunnable = null
            wiredScanBurstStartMs = -1L
            if (!sUserStopping && activeInstance === this) {
                scanExternalDisplays(autoLaunchNew = true)
            }
        }
        pendingWiredAddScanRunnable = task
        handler.postDelayed(
            task,
            minOf(
                io.github.lengsukq.opaldesk.external.ExternalDisplayStabilityTracker.WIRED_DISPLAY_SETTLE_DEBOUNCE_MS,
                (1500L - (now - wiredScanBurstStartMs)).coerceAtLeast(0L),
            ),
        )
    }

    @Volatile
    private var foregroundPromoted = false
    private var sessionInitialized = false

    internal fun refreshActiveSessionFromHost() {
        handler.post {
            if (sUserStopping || activeInstance !== this) return@post
            io.github.lengsukq.opaldesk.notifications.OpalCallControlBridge.syncEnabledState(this)
            io.github.lengsukq.opaldesk.cast.BleNearbyService.syncEnabledState(this)
            scanExternalDisplays(autoLaunchNew = false)
            if (pendingWiredAddScanRunnable != null) scheduleDebouncedExternalDisplayAutoScan()
        }
    }

    @Suppress("DEPRECATION")
    private val mediaRouterCallback = object : MediaRouter.SimpleCallback() {
        override fun onRoutePresentationDisplayChanged(router: MediaRouter?, info: MediaRouter.RouteInfo?) {
            handler.post { scheduleDebouncedExternalDisplayAutoScan() }
        }

        override fun onRouteSelected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) {
            if ((type and MediaRouter.ROUTE_TYPE_LIVE_VIDEO) != 0) {
                handler.post { scheduleDebouncedExternalDisplayAutoScan() }
            }
        }

        override fun onRouteUnselected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) {
            if ((type and MediaRouter.ROUTE_TYPE_LIVE_VIDEO) != 0) {
                handler.post { scanExternalDisplays(autoLaunchNew = false) }
            }
        }
    }

    private val screenWakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_SCREEN_ON || action == Intent.ACTION_USER_PRESENT) {
                if (BridgeClient.statusFlow.value.hostScreenOff) {
                    BridgeClient.restoreHostScreenAsync()
                }
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            val name = runCatching { displayManager?.getDisplay(displayId)?.name }.getOrNull()
            if (ExternalDisplayPolicy.isInternalOpalDisplayName(name)) return
            scheduleDebouncedExternalDisplayAutoScan()
        }
        override fun onDisplayRemoved(displayId: Int) {
            ExternalAutoLaunchState.tracker.onDisplayRemoved(displayId)
            if (ExternalAutoLaunchState.stabilityTracker.onExternalDisplayRemoved(displayId)) {
                OpalLogStore.w(
                    "OpalExtDesktop",
                    "Detected premature external display teardown on displayId=$displayId -> latching standard Presentation mode",
                )
            }
            scanExternalDisplays(autoLaunchNew = false)
        }
        override fun onDisplayChanged(displayId: Int) {
            val name = runCatching { displayManager?.getDisplay(displayId)?.name }.getOrNull()
            if (ExternalDisplayPolicy.isInternalOpalDisplayName(name)) return
            scanExternalDisplays(autoLaunchNew = false)
            if (displayId > Display.DEFAULT_DISPLAY && pendingWiredAddScanRunnable != null) {
                scheduleDebouncedExternalDisplayAutoScan()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        foregroundPromoted = startSessionForeground()
        if (foregroundPromoted) foregroundStartGate.finish()
        // Allow onStartCommand one immediate promotion retry before stopping.
        // Keep registration idempotent even if onCreate promotion was denied.
    }

    private fun initializeSessionOnce() {
        if (sessionInitialized || !foregroundPromoted || sUserStopping || activeInstance !== this) return
        sessionInitialized = true
        displayManager = (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.also { dm ->
            dm.registerDisplayListener(displayListener, handler)
        }
        @Suppress("DEPRECATION")
        runCatching {
            val mr = getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter
            if (mr != null) {
                mr.addCallback(
                    MediaRouter.ROUTE_TYPE_LIVE_VIDEO,
                    mediaRouterCallback,
                )
                mediaRouter = mr
                mediaRouterRegistered = true
            }
        }
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenWakeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenWakeReceiver, filter)
            }
            screenWakeReceiverRegistered = true
        }
        senderWifiLowLatencyLock = WifiLowLatencyLock(this, "OpalDesk:WifiCastTx")
        AppPrefs.hydrateFlows(this)
        io.github.lengsukq.opaldesk.cast.UsbAdbSenderController.start(this)
        io.github.lengsukq.opaldesk.ddns.DdnsManager.start(this, serviceScope)
        serviceScope.launch {
            var castWasActive = false
            BridgeClient.remoteStatusFlow.collect { remote ->
                val castActive = remote.connected || remote.moonlightActive
                if (castWasActive && !castActive) scheduleDebouncedExternalDisplayAutoScan()
                castWasActive = castActive
                val needLowLatency = remote.connected && BridgeProtocol.RemoteSink.isWireless(remote.sinkType)
                if (needLowLatency) {
                    senderWifiLowLatencyLock?.acquire()
                } else {
                    senderWifiLowLatencyLock?.release()
                }
                io.github.lengsukq.opaldesk.cast.BleNearbyService.onRemoteStatusUpdated(remote)
            }
        }
        // Defer display/telephony/BLE scans past onCreate so FGS startup returns immediately.
        handler.post {
            if (sUserStopping || activeInstance !== this) return@post
            io.github.lengsukq.opaldesk.notifications.OpalCallControlBridge.syncEnabledState(this)
            io.github.lengsukq.opaldesk.cast.BleNearbyService.syncEnabledState(this)
            scanExternalDisplays(autoLaunchNew = true)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundPromoted) {
            val promoted = startSessionForeground()
            foregroundPromoted = promoted
            if (!promoted) {
                foregroundStartGate.finish()
                OpalLogStore.w("Service", "Foreground promotion denied by OS -> stopping cleanly to avoid Background ANR")
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        foregroundStartGate.finish()
        // Return from Android's startup callbacks before optional discovery,
        // preference hydration, and other initialization.
        handler.post {
            if (activeInstance !== this || sUserStopping || !foregroundPromoted) return@post
            initializeSessionOnce()
            refreshActiveSessionFromHost()
        }
        // Use START_NOT_STICKY so Android 14-17 never cold-restarts BridgeService with a null
        // Intent in the background after Recents swipe/kill (which cannot promote to FGS).
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val hasPhysicalExternal = ExternalTrackpadBridge.sessionFlow.value.isPhysicalActive
        val remote = BridgeClient.remoteStatusFlow.value
        val hasRemoteCast = remote.connected || remote.moonlightEnabled || remote.moonlightActive
        val wirelessListening = remote.wifiEnabled
        // Android also calls onTaskRemoved for ExternalDesktopActivity.finishAndRemoveTask().
        // Check for a live console, excluding cached Recents entries with no activities.
        val consoleClass = MainActivity::class.java.name
        val consoleTaskRunning = rootIntent?.component?.className != consoleClass && runCatching {
            getSystemService(ActivityManager::class.java)?.appTasks.orEmpty().any { task ->
                val info = runCatching { task.taskInfo }.getOrNull()
                info != null && info.numActivities > 0 && info.baseIntent.component?.className == consoleClass
            }
        }.getOrDefault(false)
        OpalLogStore.i(
            "Service",
            "Task removed (consoleRunning=$consoleTaskRunning, ext=$hasPhysicalExternal, cast=$hasRemoteCast)",
        )
        BridgeClient.onHostTaskRemoved(hasPhysicalExternal = hasPhysicalExternal)
        if (BridgeServiceLifecyclePolicy.shouldStopSelfOnTaskRemoved(
                hasPhysicalExternal, hasRemoteCast, wirelessListening, consoleTaskRunning,
            )
        ) {
            OpalLogStore.i("Service", "No active external/cast session on task removal -> stopping BridgeService cleanly")
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        io.github.lengsukq.opaldesk.cast.UsbAdbSenderController.stop()
        OpalLogStore.i("Service", "onDestroy ext=${ExternalTrackpadBridge.sessionFlow.value.isPhysicalActive} cast=${BridgeClient.remoteStatusFlow.value.connected} hostOff=${BridgeClient.statusFlow.value.hostScreenOff} foreground=$foregroundPromoted")
        io.github.lengsukq.opaldesk.automation.LocalMcpRuntime.stop()
        foregroundPromoted = false
        foregroundStartGate.finish()
        if (activeInstance === this) activeInstance = null
        pendingWiredAddScanRunnable?.let { handler.removeCallbacks(it) }
        pendingWiredAddScanRunnable = null
        io.github.lengsukq.opaldesk.ddns.DdnsManager.stop()
        serviceScope.cancel()
        runCatching { io.github.lengsukq.opaldesk.cast.BleNearbyService.stop() }
        runCatching { io.github.lengsukq.opaldesk.notifications.OpalCallControlBridge.stop(this) }
        senderWifiLowLatencyLock?.release()
        senderWifiLowLatencyLock = null
        if (screenWakeReceiverRegistered) {
            runCatching { unregisterReceiver(screenWakeReceiver) }
            screenWakeReceiverRegistered = false
        }
        if (mediaRouterRegistered) {
            @Suppress("DEPRECATION")
            runCatching { mediaRouter?.removeCallback(mediaRouterCallback) }
            mediaRouterRegistered = false
        }
        mediaRouter = null
        displayManager?.unregisterDisplayListener(displayListener)
        displayManager = null
        _externalDisplayFlow.value = null
        _detectedExternalDisplaysFlow.value = emptyList()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        BridgeClient.onTrimMemory(level)
    }

    fun projectToExternalDisplay(
        ctx: Context,
        displayId: Int,
        transport: ExternalDisplayTransport = ExternalDisplayTransport.WIRED,
        isPresentationCapable: Boolean = true,
    ) = projectToDisplay(
        ctx = ctx,
        displayId = displayId,
        transport = transport,
        isPresentationCapable = isPresentationCapable,
        userInitiated = false,
    )

    override fun onBind(intent: Intent?): IBinder? = null

}
