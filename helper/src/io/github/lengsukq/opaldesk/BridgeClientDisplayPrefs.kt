package io.github.lengsukq.opaldesk

import android.content.Context
import android.os.IBinder
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.external.ResolutionOutputChannel
import io.github.lengsukq.opaldesk.external.SlotResolutionAction
import io.github.lengsukq.opaldesk.external.SlotResolutionEvalInput
import io.github.lengsukq.opaldesk.external.SlotResolutionPolicy
import io.github.lengsukq.opaldesk.prefs.ProfileConfigStore
import io.github.lengsukq.opaldesk.prefs.WorkspaceProfileConfig
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.HostBlackoutMode
import kotlin.math.roundToInt

internal fun BridgeClient.setExternalDisplayModeAsyncImpl(
    displayId: Int,
    width: Int,
    height: Int,
    fps: Float,
    scalingMode: Int,
    onDone: ((Boolean) -> Unit)?,
) {
    ioExec.execute {
        val svc = getService()
        val ok = if (svc != null) {
            transact(
                svc,
                BridgeProtocol.Tx.SET_EXTERNAL_DISPLAY_MODE,
                oneway = false,
                writeArgs = { d ->
                    d.writeInt(displayId)
                    d.writeInt(width)
                    d.writeInt(height)
                    d.writeInt((fps * 100f).toInt())
                    d.writeInt(scalingMode)
                },
            ) { it.readInt() != 0 } ?: false
        } else {
            false
        }
        if (ok) {
            if (displayId < 0) {
                val activeRemoteId = _remoteStatusFlow.value.desktopDisplayId
                remoteCustomResolutionOverriddenDisplayId =
                    if ((width > 0 || height > 0 || fps > 0f) && activeRemoteId > 0) activeRemoteId else -1
            } else if (displayId > 0) {
                externalNative1To1ActiveDisplayId =
                    if (scalingMode == BridgeProtocol.ExternalScaling.NATIVE_1TO1) displayId else -1
            }
            refreshRemoteStatus()
            refreshStatus()
            BridgeService.requestExternalDisplayRescan(0L)
            BridgeService.requestExternalDisplayRescan(350L)
        }
        if (onDone != null) mainHandler.post { onDone(ok) }
    }
}

internal fun BridgeClient.syncSlotDisplayPrefsSync(svc: IBinder, profile: WorkspaceProfileConfig) {
    val prefs = profile.displayPreferences
    transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
        d.writeInt(profile.targetFps)
        d.writeInt(profile.windowDpiScalePct)
        prefs.windowSupersampleMode?.let { d.writeInt(it) }
    }) { it.readInt() }
    syncSlotCastPrefsSync(svc, profile)
}

internal fun BridgeClient.syncSlotCastPrefsSync(svc: IBinder, profile: WorkspaceProfileConfig) {
    val prefs = profile.displayPreferences
    transact(svc, BridgeProtocol.Tx.SET_CAST_AUDIO_BITRATE, oneway = false, writeArgs = { d -> d.writeInt(prefs.audioBitrate) }) { it.readInt() }
    transact(svc, BridgeProtocol.Tx.SET_PSEUDO_BLACKOUT_MODE, oneway = false, writeArgs = { d -> d.writeInt(if (prefs.pseudoBlackout) 1 else 0) }) { it.readInt() }
}

internal fun BridgeClient.updateMouseTouchCompatibilityAsyncImpl(enabled: Boolean) {
    ioExec.execute {
        val svc = getService() ?: return@execute
        transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
            repeat(5) { d.writeInt(-1) }
            d.writeInt(if (enabled) 1 else 0)
        }) { it.readInt() }
        refreshStatus()
    }
}

internal fun BridgeClient.updateFollowAppOrientationAsyncImpl(enabled: Boolean) {
    ioExec.execute {
        val svc = getService() ?: return@execute
        transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
            repeat(4) { d.writeInt(-1) }
            d.writeInt(if (enabled) 1 else 0)
        }) { it.readInt() }
        refreshStatus()
    }
}

internal fun BridgeClient.updateDefaultWindowPresetAsyncImpl(preset: Int) {
    if (preset !in BridgeProtocol.WindowPreset.PORTRAIT..BridgeProtocol.WindowPreset.DESKTOP) return
    ioExec.execute {
        val svc = getService() ?: return@execute
        transact(svc, BridgeProtocol.Tx.UPDATE_DISPLAY_PREFS, oneway = false, writeArgs = { d ->
            d.writeInt(-1) // Leave FPS unchanged.
            d.writeInt(-1) // Leave DPI unchanged.
            d.writeInt(-1) // Leave supersampling unchanged.
            d.writeInt(preset)
        }) { it.readInt() }
        refreshStatus()
    }
}

internal fun hostScreenStateLabel(status: DaemonStatus): Int = when (status.hostBlackoutMode) {
    HostBlackoutMode.PHYSICAL_REQUESTED -> R.string.tile_host_screen_off_sub
    HostBlackoutMode.OVERLAY_PREFERRED -> R.string.host_screen_overlay_active
    HostBlackoutMode.UNKNOWN -> R.string.host_screen_state_unknown
}

internal fun hostPowerMessage(
    screenOn: Boolean, accepted: Boolean?, status: DaemonStatus?, pseudoRequested: Boolean = false,
): Int = when {
    accepted == false && screenOn -> R.string.toast_host_screen_wake_failed
    accepted == false && pseudoRequested -> R.string.toast_host_screen_overlay_failed
    accepted == false -> R.string.toast_host_screen_unsupported
    accepted == null || status?.connected != true || status.restartRequired || status.hostScreenOff == screenOn ->
        R.string.toast_host_screen_unconfirmed
    screenOn -> R.string.toast_host_screen_on
    else -> when (status.hostBlackoutMode) {
        HostBlackoutMode.PHYSICAL_REQUESTED -> R.string.toast_host_screen_off_hint
        HostBlackoutMode.OVERLAY_PREFERRED -> R.string.toast_host_screen_overlay
        HostBlackoutMode.UNKNOWN -> R.string.toast_host_screen_unconfirmed
    }
}

internal fun BridgeClient.requestHostPowerFeedback(screenOn: Boolean, onFeedback: (Int) -> Unit) =
    setHostScreenPowerAsyncImpl(screenOn, null, onFeedback)

internal fun BridgeClient.restoreHostScreenAsync() =
    setHostScreenPowerAsyncImpl(screenOn = true, onDone = null, automaticRestore = true)

// A blackout may still be queued at disposal. Only skip a restore when we have actually
// observed the transition from off to on, never on stale/unknown state or explicit input.
internal fun redundantHostRestore(automatic: Boolean, wasOff: Boolean, now: DaemonStatus): Boolean =
    automatic && wasOff && now.connected && !now.restartRequired && !now.hostScreenOff

internal fun BridgeClient.setHostScreenPowerAsyncImpl(
    screenOn: Boolean, onDone: ((Boolean) -> Unit)?, onFeedback: ((Int) -> Unit)? = null,
    automaticRestore: Boolean = false,
) {
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    val wasOff = _statusFlow.value.hostScreenOff
    desktopControlExec.execute {
        // Wake is a Display 0 recovery operation, not owned by a renderer lease.
        // Keep daemon identity checks; only blackout requests require the originating session.
        val svc = requestedBinder?.takeIf { currentBinderFast() === it &&
            (screenOn || DesktopSessionCoordinator.isControlOriginCurrent(originGrant)) }
        if (screenOn && svc != null && redundantHostRestore(automaticRestore, wasOff, _statusFlow.value)) {
            return@execute
        }
        val start = android.os.SystemClock.elapsedRealtime()
        OpalLogStore.i("ScreenPower", "request on=$screenOn daemon=${svc != null} previouslyOff=${_statusFlow.value.hostScreenOff} cast=${_remoteStatusFlow.value.connected}")
        val pseudoRequested = !screenOn && ProfileConfigStore.workingConfig.displayPreferences.pseudoBlackout
        // Do not use a stale slot mode when syncing the user's choice failed. Wake is independent.
        val modeReady = screenOn || (svc != null &&
            transact(svc, BridgeProtocol.Tx.SET_PSEUDO_BLACKOUT_MODE, oneway = false, writeArgs = { d ->
                d.writeInt(if (pseudoRequested) 1 else 0)
            }) { it.readInt() } == 1)
        val accepted = if (svc != null && modeReady) {
            transact(
                svc,
                BridgeProtocol.Tx.SET_HOST_SCREEN_POWER,
                oneway = false,
                writeArgs = { d -> d.writeInt(if (screenOn) 1 else 0) },
            ) { it.readInt() != 0 }
        } else null
        val ok = accepted == true
        val status = refreshStatus().takeIf { svc != null && currentBinderFast() === svc }
        val message = hostPowerMessage(screenOn, accepted, status, pseudoRequested)
        val result = "result on=$screenOn pseudo=$pseudoRequested modeReady=$modeReady accepted=$accepted reportedOff=${status?.hostScreenOff}" +
            " mode=${status?.hostBlackoutMode} uid=${status?.daemonUid} rootEnhanced=${status?.rootEnhanced}" +
            " lastActivationAttempt=${AdbBootstrap.lastActivationAttemptLabel()} elapsedMs=${android.os.SystemClock.elapsedRealtime() - start}"
        if (ok && message != R.string.toast_host_screen_unconfirmed) OpalLogStore.i("ScreenPower", result)
        else OpalLogStore.w("ScreenPower", result)
        if (onDone != null || onFeedback != null) mainHandler.post {
            onDone?.invoke(ok)
            onFeedback?.invoke(message)
        }
    }
}

internal fun BridgeClient.tryWakeHostScreenFromKeyEventImpl(event: android.view.KeyEvent): Boolean {
    if (!_statusFlow.value.hostScreenOff) return false
    val isWakeKey = when (event.keyCode) {
        android.view.KeyEvent.KEYCODE_VOLUME_UP,
        android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
        android.view.KeyEvent.KEYCODE_POWER,
        android.view.KeyEvent.KEYCODE_WAKEUP -> true
        else -> false
    }
    if (!isWakeKey) return false
    if (event.action == android.view.KeyEvent.ACTION_DOWN) {
        setHostScreenPowerAsync(true)
    }
    return true
}

internal fun BridgeClient.updateDisplayPrefsAsyncImpl(
    targetFps: Int,
    windowDpiScalePct: Int,
    windowSupersampleMode: Int,
) {
    ProfileConfigStore.persistWorkingDisplayPrefs(
        ctx = appContext,
        targetFps = targetFps,
        windowDpiScalePct = windowDpiScalePct,
        windowSupersampleMode = windowSupersampleMode,
    )
    desktopControlExec.execute {
        val svc = getService() ?: return@execute
        syncSlotDisplayPrefsSync(svc, ProfileConfigStore.workingConfig)
        refreshStatus()
        refreshSceneSnapshot()
    }
}

internal fun BridgeClient.launchExternalDesktopOnDisplayAsyncImpl(
    displayId: Int,
    isWireless: Boolean,
    reservation: PhysicalLaunchGrant,
    launchToken: Long,
    onDone: ((Boolean) -> Unit)?,
) {
    if (displayId <= 0) {
        if (onDone != null) mainHandler.post { onDone(false) }
        return
    }
    ioExec.execute {
        val svc = reservation.daemon.takeIf { currentBinderFast() === it }
        val ok = if (svc != null) {
            transact(
                svc,
                BridgeProtocol.Tx.LAUNCH_EXTERNAL_DESKTOP,
                oneway = false,
                writeArgs = { d ->
                    d.writeInt(displayId)
                    d.writeInt(if (isWireless) 1 else 0)
                    d.writeLong(reservation.generation)
                    d.writeLong(launchToken)
                },
            ) { it.readInt() != 0 } ?: false
        } else {
            false
        }
        if (onDone != null) mainHandler.post { onDone(ok) }
    }
}

internal fun BridgeClient.enableConnectedExternalDisplaysAsyncImpl(onDone: (Int) -> Unit) {
    ioExec.execute {
        val svc = getService()
        val count = if (svc != null) transact(svc, BridgeProtocol.Tx.ENABLE_CONNECTED_EXTERNAL_DISPLAYS,
            oneway = false, writeArgs = {}) { it.readInt() } ?: 0 else 0
        mainHandler.post { onDone(count) }
    }
}

internal fun BridgeClient.setGlobalCustomDpiAsyncImpl(ctx: Context?, globalCustomDpi: Int) {
    bindAppContext(ctx)
    val updated = ProfileConfigStore.setWorkingGlobalCustomDpi(globalCustomDpi)
    val gen = globalDpiGen.incrementAndGet()
    dpiExec.execute {
        val current = ProfileConfigStore.workingConfig
        if (globalDpiGen.get() != gen || current.id != updated.id ||
            current.globalCustomDpi != updated.globalCustomDpi) return@execute
        val svc = getService() ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_ADVANCED_DPI_CONFIG,
            oneway = false,
            writeArgs = { d ->
                d.writeInt(updated.globalCustomDpi)
                d.writeInt(0)
                d.writeString("")
            },
        ) { it.readInt() }
        if (globalDpiGen.get() == gen) {
            refreshStatus()
            refreshSceneSnapshot()
        }
    }
}

internal fun BridgeClient.setAppCustomDpiAsyncImpl(ctx: Context?, pkg: String, customDpi: Int) {
    bindAppContext(ctx)
    val clamped = ProfileConfigStore.normalizeAppDisplayPreference(customDpi)
    val updated = ProfileConfigStore.persistWorkingAppDisplayPreference(ctx, pkg, clamped)
    // App edits must not cancel a queued global DPI update. Coalesce only within this package.
    val gen = appDpiGenByPkg.merge(pkg, 1L, Long::plus)
    dpiExec.execute {
        val current = ProfileConfigStore.workingConfig
        if (appDpiGenByPkg[pkg] != gen || current.id != updated.id ||
            (current.appCustomDpis[pkg] ?: 0) != clamped) return@execute
        val svc = getService() ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_APP_CUSTOM_DPI,
            oneway = false,
            writeArgs = { d ->
                d.writeString(pkg)
                d.writeInt(clamped)
            },
        ) { it.readInt() }
        if (appDpiGenByPkg[pkg] == gen) {
            refreshSceneSnapshot()
        }
    }
}

internal fun BridgeClient.syncProfileToDaemonAsyncImpl(
    profile: WorkspaceProfileConfig,
    onDone: (() -> Unit)?,
) {
    val revision = ProfileConfigStore.stateFlow.value.loadRevision
    desktopControlExec.execute {
        val current = ProfileConfigStore.stateFlow.value
        if (current.loadRevision != revision || current.activeSlotId != profile.id) return@execute
        val svc = getService()
        if (svc != null) {
            syncProfileToDaemonSync(svc, current.workingConfig)
            refreshStatus()
            refreshSceneSnapshot()
        }
        if (onDone != null) mainHandler.post(onDone)
    }
}

internal fun BridgeClient.dispatchSlotResolutionAction(
    targetDisplayId: Int,
    action: SlotResolutionAction,
    slotId: Int,
    reason: String,
) {
    when (action) {
        is SlotResolutionAction.ApplyCustom -> {
            OpalLogStore.i(
                "Slots",
                "Applying Slot ${slotId + 1} custom resolution ${action.spec.width}x${action.spec.height}@${action.spec.fps}Hz " +
                    "(scaling=${action.scalingMode}) [$reason]",
            )
            setExternalDisplayModeAsync(
                displayId = targetDisplayId,
                width = action.spec.width,
                height = action.spec.height,
                fps = action.spec.fps.toFloat(),
                scalingMode = action.scalingMode,
            )
        }
        is SlotResolutionAction.ApplyNative1To1 -> {
            OpalLogStore.i(
                "Slots",
                "Applying Slot ${slotId + 1} 1:1 native ${action.nativeWidth}x${action.nativeHeight} [$reason]",
            )
            setExternalDisplayModeAsync(
                displayId = targetDisplayId,
                width = action.nativeWidth,
                height = action.nativeHeight,
                fps = 0f,
                scalingMode = BridgeProtocol.ExternalScaling.NATIVE_1TO1,
            )
        }
        is SlotResolutionAction.AutoNormalizeNative -> {
            OpalLogStore.i(
                "Slots",
                "Auto-normalizing displayId=$targetDisplayId to native ${action.nativeWidth}x${action.nativeHeight} [$reason]",
            )
            setExternalDisplayModeAsync(
                displayId = targetDisplayId,
                width = action.nativeWidth,
                height = action.nativeHeight,
                fps = 0f,
                scalingMode = BridgeProtocol.ExternalScaling.SMART_AUTO,
            )
        }
        is SlotResolutionAction.RestoreNative -> {
            OpalLogStore.i(
                "Slots",
                "Restoring native/negotiated resolution for Slot ${slotId + 1} (scaling=${action.scalingMode}) [$reason]",
            )
            setExternalDisplayModeAsync(
                displayId = targetDisplayId,
                width = 0,
                height = 0,
                fps = 0f,
                scalingMode = action.scalingMode,
            )
        }
        SlotResolutionAction.NoOp -> Unit
    }
}

internal fun BridgeClient.applySlotResolutionForCurrentOutputImpl(
    slot: WorkspaceProfileConfig,
    ext: BridgeService.ExternalDisplayInfo?,
    remote: io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus,
    previousNative1To1Active: Boolean,
    restoreNativeIfUnset: Boolean,
    reason: String,
) {
    if (!_statusFlow.value.connected) return
    // GameStream negotiates its own resolution before PLAY. Never apply a
    // local/OpalCast slot to the active Moonlight output.
    if (remote.moonlightActive) return
    when {
        ext != null -> {
            val action = SlotResolutionPolicy.evaluate(
                SlotResolutionEvalInput(
                    channel = ResolutionOutputChannel.EXTERNAL_DISPLAY,
                    slot = slot,
                    currentWidth = ext.width,
                    currentHeight = ext.height,
                    currentFps = ext.refreshRateHz,
                    nativeWidth = ext.nativeWidth,
                    nativeHeight = ext.nativeHeight,
                    isCustomSizeOverride = ext.isCustomSizeOverride,
                    previousNative1To1Active = previousNative1To1Active ||
                        externalNative1To1ActiveDisplayId == ext.displayId,
                    hasAnisotropyDistortion = ext.hasAnisotropyDistortion,
                    mirrorCollapsed = ext.logicalMirrorCollapsed,
                    restoreNativeIfUnset = restoreNativeIfUnset,
                ),
            )
            dispatchSlotResolutionAction(
                targetDisplayId = ext.displayId,
                action = action,
                slotId = slot.id,
                reason = "${reason}_ext",
            )
        }
        remote.hasActiveDesktopCast -> {
            val curHz = (remote.fpsX100 / 100f).roundToInt().coerceAtLeast(24)
            val isOverridden = remoteCustomResolutionOverriddenDisplayId > 0 &&
                remoteCustomResolutionOverriddenDisplayId == remote.desktopDisplayId
            val action = SlotResolutionPolicy.evaluate(
                SlotResolutionEvalInput(
                    channel = ResolutionOutputChannel.REMOTE_CAST,
                    slot = slot,
                    currentWidth = remote.width,
                    currentHeight = remote.height,
                    currentFps = curHz,
                    isCustomSizeOverride = isOverridden,
                    restoreNativeIfUnset = restoreNativeIfUnset,
                ),
            )
            dispatchSlotResolutionAction(
                targetDisplayId = -1,
                action = action,
                slotId = slot.id,
                reason = "${reason}_cast",
            )
        }
    }
}

internal fun BridgeClient.switchProfileSlotAndApplyDisplayAsyncImpl(
    ctx: Context?,
    slotId: Int,
    onDone: ((WorkspaceProfileConfig) -> Unit)?,
) {
    bindAppContext(ctx)
    val previousSlot = ProfileConfigStore.workingConfig
    val loaded = ProfileConfigStore.loadSlot(ctx, slotId)
    val ext = BridgeService.externalDisplayFlow.value
    val remote = _remoteStatusFlow.value

    applySlotResolutionForCurrentOutputImpl(
        slot = loaded,
        ext = ext,
        remote = remote,
        previousNative1To1Active = previousSlot.externalNative1To1,
        restoreNativeIfUnset = true,
        reason = "manual_switch",
    )

    syncProfileToDaemonAsyncImpl(loaded) {
        onDone?.invoke(loaded)
    }
}

internal fun BridgeClient.syncProfileToDaemonSync(
    svc: IBinder,
    profile: WorkspaceProfileConfig,
    reconnect: Boolean = false,
) {
    transact(
        svc,
        BridgeProtocol.Tx.UPDATE_COMPOSITOR_CONFIG,
        oneway = false,
        writeArgs = { d ->
            d.writeInt(profile.inputBackendMode)
            d.writeInt(profile.maxVdCount)
            d.writeInt(-1)
            d.writeInt(-1)
            d.writeInt(-1)
        },
    ) { it.readInt() }
    syncSlotDisplayPrefsSync(svc, profile)
    // Reconnection must not replace the daemon's newer persisted window memory
    // with the last explicitly saved slot. Explicit slot switches still apply
    // their saved bounds, without dropping entries absent from the slot.
    if (reconnect) {
        val json = transact(svc, BridgeProtocol.Tx.GET_ADVANCED_CONFIG_STATE, oneway = false, writeArgs = {}) {
            it.readString().orEmpty()
        }
        ProfileConfigStore.mergeDaemonBoundsIntoWorking(json)
    } else {
        transact(
            svc,
            BridgeProtocol.Tx.SYNC_APP_WINDOW_BOUNDS,
            oneway = false,
            writeArgs = { d -> d.writeString(profile.formatAppBoundsForDaemon()) },
        ) { it.readInt() }
    }
    transact(
        svc,
        BridgeProtocol.Tx.SET_ADVANCED_DPI_CONFIG,
        oneway = false,
        writeArgs = { d ->
            d.writeInt(profile.globalCustomDpi)
            d.writeInt(1)
            d.writeString(profile.formatAppDpisForDaemon())
        },
    ) { it.readInt() }
}

internal fun BridgeClient.pullDaemonWindowBoundsSyncImpl() {
    val svc = getService() ?: return
    val json = transact(svc, BridgeProtocol.Tx.GET_ADVANCED_CONFIG_STATE, oneway = false, writeArgs = {}) {
        it.readString().orEmpty()
    }
    ProfileConfigStore.mergeDaemonBoundsIntoWorking(json)
}

internal fun BridgeClient.pullDaemonWindowBoundsAsyncImpl(onDone: (() -> Unit)?) {
    ioExec.execute {
        pullDaemonWindowBoundsSync()
        if (onDone != null) mainHandler.post(onDone)
    }
}
