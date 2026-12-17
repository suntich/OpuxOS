package io.github.lengsukq.opaldesk

import android.view.Display
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ExternalDesktopMode
import io.github.lengsukq.opaldesk.external.ExternalDesktopSession
import io.github.lengsukq.opaldesk.external.ExternalDisplayPolicy
import io.github.lengsukq.opaldesk.external.ExternalDisplayTransport
import io.github.lengsukq.opaldesk.external.ExternalMonitorPresentation
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.external.WirelessDisplayHelper
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import kotlin.math.roundToInt
import io.github.lengsukq.opaldesk.ExternalDesktopActivity.Companion.TAG
import io.github.lengsukq.opaldesk.ExternalDesktopActivity.Companion.PRESENTATION_RETRY_DELAY_MS

internal fun ExternalDesktopActivity.handleDisplay0Launch(
    inspectedExternal: WirelessDisplayHelper.InspectedDisplay?,
    requestedWireless: Boolean,
    shellLaunched: Boolean,
) {
    cancelPendingRecovery()
    val targetExternal = inspectedExternal?.display
    val isPublicPres = targetExternal != null &&
        targetExternal.isValid &&
        ExternalDisplayPolicy.isPublicPresentationDisplay(targetExternal.flags)
    val isWireless = requestedWireless ||
        inspectedExternal?.transport == ExternalDisplayTransport.WIRELESS_TV
    activeIsWirelessDisplay = isWireless

    if (targetExternal != null) {
        val mode = targetExternal.mode
        val modeDesc = if (mode != null) {
            "${mode.physicalWidth}x${mode.physicalHeight}@${mode.refreshRate.roundToInt()}Hz"
        } else {
            "unknown"
        }
        OpalLogStore.i(
            TAG,
            "Display0 host evaluating external displayId=${targetExternal.displayId} " +
                "name=${inspectedExternal.displayName} flags=0x${Integer.toHexString(targetExternal.flags)} " +
                "type=${inspectedExternal.displayType} state=${targetExternal.state} " +
                "valid=${targetExternal.isValid} publicPres=$isPublicPres mode=$modeDesc " +
                "shellLaunched=$shellLaunched",
        )
    }

    val action = ExternalDisplayPolicy.resolveDisplay0ExternalAction(
        hasTargetDisplay = targetExternal != null,
        isPublicPresentation = isPublicPres,
        shellLaunchAlreadyTried = shellLaunched,
        daemonConnected = BridgeClient.statusFlow.value.connected,
    )
    when (action) {
        ExternalDisplayPolicy.Display0ExternalAction.USE_PRESENTATION -> {
            attemptPresentationWithRecovery(
                targetId = targetExternal!!.displayId,
                displayLabel = inspectedExternal.displayName,
                isWireless = isWireless,
                shellLaunched = shellLaunched,
                retryAttempt = 0,
            )
        }
        ExternalDisplayPolicy.Display0ExternalAction.RELAUNCH_DIRECT_VIA_SHELL -> {
            escalateToShellDirectLaunch(
                targetId = targetExternal!!.displayId,
                isWireless = isWireless,
                reason = "target lacks FLAG_PRESENTATION (flags=0x${Integer.toHexString(targetExternal.flags)})",
            )
        }
        ExternalDisplayPolicy.Display0ExternalAction.FALLBACK_LOCAL_ONLY -> {
            enterDisplay0LocalFallback(
                notifyExternalUnavailable = targetExternal != null,
            )
        }
    }
}

internal fun ExternalDesktopActivity.attemptPresentationWithRecovery(
    targetId: Int,
    displayLabel: String,
    isWireless: Boolean,
    shellLaunched: Boolean,
    retryAttempt: Int,
) {
    if (isFinishing || isDestroyed) return
    val freshDisplay = displayManager?.getDisplay(targetId)
    val freshPublicPres = freshDisplay != null &&
        freshDisplay.isValid &&
        ExternalDisplayPolicy.isPublicPresentationDisplay(freshDisplay.flags)

    if (freshDisplay != null && freshPublicPres) {
        val (primaryW, primaryH) = WirelessDisplayHelper.queryPrimaryDisplaySizePx(displayManager)
        if (isWireless || !AppPrefs.isWiredStabilityCompatibilityEnabled(this)) {
            lastAutoNormalizedDisplayId = maybeAutoNormalizeExternalDisplay(
                this, freshDisplay, primaryW, primaryH, lastAutoNormalizedDisplayId,
            )
        }
        val pres = ExternalMonitorPresentation(
            hostActivity = this,
            targetDisplay = freshDisplay,
            displayLabelOverride = displayLabel,
            primaryWidthPx = primaryW,
            primaryHeightPx = primaryH,
            onPickCustomWallpaper = { launchExternalWallpaperPicker() },
            onOpenConsole = { openConsoleOnPrimaryDisplay(this) },
            onExitDesktop = { exitExternalDesktopByUser(this@attemptPresentationWithRecovery, targetDisplayId) },
            isWireless = isWireless,
        )
        try {
            pres.show()
            presentation = pres
            targetDisplayId = freshDisplay.displayId
            activePresentationLabel = displayLabel
            runningInPresentationMode = true
            presentationSummary = pres.monitorSummary
            BridgeClient.setDexImeSessionActive("external_desktop", true)
            ExternalTrackpadBridge.publishSession(
                owner = this,
                session = ExternalDesktopSession(
                    mode = ExternalDesktopMode.PRESENTATION,
                    displayId = freshDisplay.displayId,
                    displayName = displayLabel,
                    widthPx = pres.displayWidthPx,
                    heightPx = pres.displayHeightPx,
                    refreshRateHz = pres.refreshRateHz,
                    isRemoteCastDisplay = false,
                    isWirelessDisplay = isWireless,
                ),
            )
            val showTrackpad = presentationTrackpadState.syncForEntryOrResume(
                AppPrefs.isAutoShowPhoneTrackpadEnabled(this),
            )
            ExternalTrackpadBridge.setPhoneTrackpadVisible(showTrackpad, presentationTrackpadCloser)
            syncExternalMouseRouting(this, freshDisplay.displayId)
            OpalLogStore.i(
                TAG,
                "Started PRESENTATION mode: targetDisplayId=${freshDisplay.displayId} " +
                    "${pres.displayWidthPx}x${pres.displayHeightPx}@${pres.refreshRateHz}Hz " +
                    "wireless=$isWireless retry=$retryAttempt",
            )
            bindPresentationTrackpadContent(
                activity = this,
                pres = pres,
                trackpadState = presentationTrackpadState,
                getPresentationSummary = { presentationSummary },
                getTargetDisplayId = { targetDisplayId },
                getActiveIsWirelessDisplay = { activeIsWirelessDisplay },
                onOpenTrackpad = {
                    presentationTrackpadState.setManualVisibility(true)
                    ExternalTrackpadBridge.setPhoneTrackpadVisible(true, presentationTrackpadCloser)
                },
                onDismissPresentation = ::dismissPresentation,
            )
            return
        } catch (t: Throwable) {
            runCatching { pres.dismiss() }
            OpalLogStore.w(
                TAG,
                "Presentation.show failed (displayId=$targetId flags=0x${Integer.toHexString(freshDisplay.flags)} " +
                    "state=${freshDisplay.state} retry=$retryAttempt): ${t.javaClass.simpleName}: ${t.message}",
            )
        }
    } else {
        OpalLogStore.w(
            TAG,
            "Presentation skipped: displayId=$targetId freshNull=${freshDisplay == null} " +
                "valid=${freshDisplay?.isValid} flags=0x${Integer.toHexString(freshDisplay?.flags ?: 0)}",
        )
    }

    runningInPresentationMode = false
    ExternalTrackpadBridge.clearSessionIfOwner(this)

    val recovery = ExternalDisplayPolicy.resolvePresentationFailureAction(
        retryAttempt = retryAttempt,
        isPublicPresentation = freshPublicPres,
        shellLaunchAlreadyTried = shellLaunched,
        daemonConnected = BridgeClient.statusFlow.value.connected,
    )
    when (recovery) {
        ExternalDisplayPolicy.PresentationFailureAction.RETRY_PRESENTATION -> {
            val r = Runnable {
                pendingRecoveryRunnable = null
                attemptPresentationWithRecovery(
                    targetId = targetId,
                    displayLabel = displayLabel,
                    isWireless = isWireless,
                    shellLaunched = shellLaunched,
                    retryAttempt = retryAttempt + 1,
                )
            }
            pendingRecoveryRunnable = r
            handler.postDelayed(r, PRESENTATION_RETRY_DELAY_MS)
        }
        ExternalDisplayPolicy.PresentationFailureAction.ESCALATE_DIRECT_VIA_SHELL -> {
            escalateToShellDirectLaunch(
                targetId = targetId,
                isWireless = isWireless,
                reason = "Presentation.show rejected on displayId=$targetId",
            )
        }
        ExternalDisplayPolicy.PresentationFailureAction.FALLBACK_LOCAL_ONLY -> {
            enterDisplay0LocalFallback(notifyExternalUnavailable = true)
        }
    }
}

internal fun ExternalDesktopActivity.escalateToShellDirectLaunch(
    targetId: Int,
    isWireless: Boolean,
    reason: String,
) {
    val appCtx = applicationContext
    runningInPresentationMode = false
    targetDisplayId = Display.DEFAULT_DISPLAY
    ExternalTrackpadBridge.clearSessionIfOwner(this)
    afterDesktopRelease = { scheduleShellDirectLaunchFallback(appCtx, targetId, isWireless, reason) }
    finishAndRemoveTask()
}

internal fun ExternalDesktopActivity.enterDisplay0LocalFallback(notifyExternalUnavailable: Boolean) {
    DesktopSessionCoordinator.reclassifyLocalFallback(this)
    runningInPresentationMode = false
    targetDisplayId = Display.DEFAULT_DISPLAY
    ExternalTrackpadBridge.clearSessionIfOwner(this)
    BridgeClient.setDexImeSessionActive("external_desktop", true)
    if (notifyExternalUnavailable && !fallbackNoticeShown) {
        fallbackNoticeShown = true
        Toast.makeText(
            this,
            "外接屏暂不支持独立副屏投射（可能处于系统镜像模式），当前在主屏渲染",
            Toast.LENGTH_LONG,
        ).show()
    }
    bindDirectExtendedWorkspaceUi(Display.DEFAULT_DISPLAY)
    applyImmersiveFullscreen(window)
}

internal fun ExternalDesktopActivity.cancelPendingRecovery() {
    pendingRecoveryRunnable?.let { handler.removeCallbacks(it) }
    pendingRecoveryRunnable = null
}
