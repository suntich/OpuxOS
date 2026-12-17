package io.github.lengsukq.opaldesk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Point
import android.os.Build
import android.util.Log
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchState
import io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.external.ResolutionOutputChannel
import io.github.lengsukq.opaldesk.external.SlotResolutionEvalInput
import io.github.lengsukq.opaldesk.external.SlotResolutionPolicy
import io.github.lengsukq.opaldesk.external.WirelessDisplayHelper
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.BridgeService.Companion.TAG
import io.github.lengsukq.opaldesk.BridgeService.Companion.CHANNEL_ID
import io.github.lengsukq.opaldesk.BridgeService.Companion.NOTIF_ID
import io.github.lengsukq.opaldesk.BridgeService.Companion._externalDisplayFlow
import io.github.lengsukq.opaldesk.BridgeService.Companion._detectedExternalDisplaysFlow
import io.github.lengsukq.opaldesk.BridgeService.ExternalDisplayMode
import io.github.lengsukq.opaldesk.BridgeService.ExternalDisplayInfo

@Suppress("DEPRECATION")
internal fun BridgeService.scanExternalDisplays(autoLaunchNew: Boolean) {
    val dm = displayManager ?: return
    val remoteDesktopId = BridgeClient.remoteStatusFlow.value.desktopDisplayId
    val (primaryW, primaryH) = WirelessDisplayHelper.queryPrimaryDisplaySizePx(dm)
    val inspected = WirelessDisplayHelper.inspectExternalDisplays(this, dm, remoteDesktopId)
    val allInfos = inspected.map { item ->
        val d = item.display
        val mode = d.mode
        val modeW = mode?.physicalWidth ?: 0
        val modeH = mode?.physicalHeight ?: 0
        val modeHz = mode?.refreshRate ?: 60f
        val (extXDpi, extYDpi) = WirelessDisplayHelper.queryDisplayRealDpi(d)
        val rawModes = d.supportedModes
            .orEmpty()
            .map {
                ExternalDisplayPolicy.RawExternalMode(
                    width = it.physicalWidth,
                    height = it.physicalHeight,
                    refreshRate = it.refreshRate,
                    isSynthetic = WirelessDisplayHelper.isModeSyntheticOrAnisotropy(it),
                )
            }
        val curated = ExternalDisplayPolicy.curateExternalDisplayModesWithNative(
            rawModes = rawModes,
            nativeW = modeW,
            nativeH = modeH,
            nativeRefreshRate = modeHz,
            xDpi = extXDpi,
            yDpi = extYDpi,
            maxCount = 18,
        )
        val modes = curated.modes.map {
            ExternalDisplayMode(
                width = it.width,
                height = it.height,
                refreshRateHz = it.refreshRateHz,
                isNativePhysical = it.isNativePhysical,
                isAnisotropySynthetic = it.isAnisotropySynthetic,
            )
        }
        val realPt = Point()
        runCatching { d.getRealSize(realPt) }
        val mirrorCollapsed = ExternalDisplayPolicy.isMirroredPrimaryDisplayCollapse(
            nativeW = modeW,
            nativeH = modeH,
            logicalW = realPt.x,
            logicalH = realPt.y,
            primaryW = primaryW,
            primaryH = primaryH,
        )
        val (effW, effH) = ExternalDisplayPolicy.resolveEffectiveDisplaySize(
            modeW = modeW,
            modeH = modeH,
            realW = realPt.x,
            realH = realPt.y,
            primaryW = primaryW,
            primaryH = primaryH,
        )
        val nativeW = if (modeW >= 320) modeW else effW
        val nativeH = if (modeH >= 320) modeH else effH
        ExternalDisplayInfo(
            displayId = d.displayId,
            name = item.displayName,
            width = effW,
            height = effH,
            refreshRateHz = modeHz.roundToInt().coerceAtLeast(24),
            supportedModes = modes,
            transport = item.transport,
            isPresentationCapable = item.isPresentationCapable,
            nativeWidth = nativeW,
            nativeHeight = nativeH,
            hasAnisotropyDistortion = curated.hasAnisotropyDistortion,
            logicalMirrorCollapsed = mirrorCollapsed,
        )
    }
    _detectedExternalDisplaysFlow.value = allInfos

    val activeSession = ExternalTrackpadBridge.sessionFlow.value
    val primary = allInfos.firstOrNull { ExternalDisplayPolicy.isAutoProjectable(it.transport) }
    if (primary == null) {
        _externalDisplayFlow.value = null
        val activeDispStillValid = activeSession.isPhysicalActive &&
            runCatching { dm.getDisplay(activeSession.displayId)?.isValid == true }.getOrDefault(false)
        if (!activeDispStillValid) {
            ExternalAutoLaunchState.tracker.onNoPrimaryExternalDisplay()
        }
        return
    }
    _externalDisplayFlow.value = primary

    val alreadyHostingPrimary = activeSession.isPhysicalActive && activeSession.displayId == primary.displayId
    val autoExternalEnabled = AppPrefs.isAutoExternalDisplayEnabled(this)
    val shouldInspectNewPrimary = autoLaunchNew &&
        !alreadyHostingPrimary &&
        DesktopSessionCoordinator.canProjectPhysical(primary.isWirelessDisplay, primary.displayId) &&
        primary.displayId != ExternalAutoLaunchState.tracker.snapshotDismissedDisplayId() &&
        primary.displayId != ExternalAutoLaunchState.tracker.snapshotLastProjectedDisplayId()
    if (shouldInspectNewPrimary && BridgeClient.statusFlow.value.connected) {
        ProfileConfigStore.hydrate(this)
        val storeState = ProfileConfigStore.stateFlow.value
        val activeSlot = if (storeState.autoMatchTargetSlot) {
            val target = ProfileConfigStore.resolveDisplayTarget(
                isExternalMonitor = true,
                remoteConnected = false,
                externalDisplayName = primary.name,
                externalWidth = primary.width,
                externalHeight = primary.height,
                externalNativeWidth = primary.nativeWidth,
                externalNativeHeight = primary.nativeHeight,
            )
            val (matched, changed) = ProfileConfigStore.autoSelectSlotForTarget(this, target)
            if (changed) {
                OpalLogStore.i(
                    "Slots",
                    "Auto-matched external display '${primary.name}' (${target.key}) -> Slot ${matched.id + 1} '${matched.name}'",
                )
                BridgeClient.syncProfileToDaemonAsync(matched)
            }
            matched
        } else {
            storeState.workingConfig
        }
        val action = SlotResolutionPolicy.evaluate(
            SlotResolutionEvalInput(
                channel = ResolutionOutputChannel.EXTERNAL_DISPLAY,
                slot = activeSlot,
                currentWidth = primary.width,
                currentHeight = primary.height,
                currentFps = primary.refreshRateHz,
                nativeWidth = primary.nativeWidth,
                nativeHeight = primary.nativeHeight,
                isCustomSizeOverride = primary.isCustomSizeOverride,
                hasAnisotropyDistortion = primary.hasAnisotropyDistortion,
                mirrorCollapsed = primary.logicalMirrorCollapsed,
                restoreNativeIfUnset = false,
            ),
        )
        if (primary.transport == ExternalDisplayTransport.WIRED &&
            AppPrefs.isWiredStabilityCompatibilityEnabled(this)
        ) {
            OpalLogStore.i("Slots", "Skipped automatic wired resolution override in compatibility mode")
        } else {
            BridgeClient.dispatchSlotResolutionAction(
                targetDisplayId = primary.displayId,
                action = action,
                slotId = activeSlot.id,
                reason = "external_connect",
            )
        }
        if (ExternalAutoLaunchState.tracker.shouldAutoProject(primary.displayId, autoExternalEnabled)) {
            projectToExternalDisplay(this, primary.displayId, primary.transport, primary.isPresentationCapable)
        }
    }
}

internal fun BridgeService.startSessionForeground(): Boolean = try {
    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        ?: throw IllegalStateException("NotificationManager unavailable")
    val ch = NotificationChannel(
        CHANNEL_ID,
        "OpalDesk 桌面引擎服务",
        NotificationManager.IMPORTANCE_LOW,
    ).apply {
        description = "保持多窗口虚拟屏池与外接显示器自动投射运行"
    }
    nm.createNotificationChannel(ch)

    val openPi = PendingIntent.getActivity(
        this,
        3911,
        Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val notif = Notification.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_opaldesk)
        .setContentTitle("OpalDesk 通用多窗合成引擎")
        .setContentText("点击打开主控台或进入桌面工作站")
        .setContentIntent(openPi)
        .setOngoing(true)
        .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    OpalLogStore.i("Service", "BridgeService foreground promotion complete")
    true
} catch (e: RuntimeException) {
    Log.w(TAG, "startForeground warning", e)
    OpalLogStore.w("Service", "BridgeService foreground promotion failed: ${e.javaClass.simpleName}: ${e.message}")
    false
}
