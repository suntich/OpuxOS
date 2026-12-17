package io.github.lengsukq.opaldesk

import android.content.Context
import android.os.IBinder
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DexImeRuntimeState
import io.github.lengsukq.opaldesk.protocol.DexImeStateParser

internal data class PendingExternalMouseTarget(
    val mode: Int,
    val externalDisplayId: Int,
)

internal fun BridgeClient.replayPendingMouseTargetsSync(svc: IBinder) {
    if (localDesktopMousePinned) {
        transact(svc, BridgeProtocol.Tx.SET_MOUSE_TARGET, oneway = false, writeArgs = { d ->
            d.writeInt(BridgeProtocol.MouseTarget.PIN_LOCAL_DISPLAY0)
            d.writeInt(-1)
        }) { it.readInt() }
    }
    val pendingExt = pendingExternalMouseTarget
    if (pendingExt != null && pendingExt.externalDisplayId > android.view.Display.DEFAULT_DISPLAY) {
        transact(svc, BridgeProtocol.Tx.SET_MOUSE_TARGET, oneway = false, writeArgs = { d ->
            d.writeInt(pendingExt.mode)
            d.writeInt(pendingExt.externalDisplayId)
        }) { it.readInt() }
    }
}

internal fun BridgeClient.setMouseTargetAsyncImpl(
    targetMode: Int,
    externalDisplayId: Int,
    onDone: ((Int) -> Unit)?,
    persist: Boolean = true,
) {
    if (persist) pendingExternalMouseTarget = if (
        externalDisplayId > android.view.Display.DEFAULT_DISPLAY &&
        targetMode != BridgeProtocol.MouseTarget.RELEASE_EXTERNAL
    ) {
        PendingExternalMouseTarget(targetMode, externalDisplayId)
    } else {
        null
    }
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    desktopControlExec.execute {
        val svc = requestedBinder?.takeIf { currentBinderFast() === it && DesktopSessionCoordinator.isControlOriginCurrent(originGrant) }
        val bound = if (svc != null) {
            transact(
                svc,
                BridgeProtocol.Tx.SET_MOUSE_TARGET,
                oneway = false,
                writeArgs = { d ->
                    d.writeInt(targetMode)
                    d.writeInt(externalDisplayId)
                    if (!persist) d.writeInt(0)
                },
            ) { r ->
                val accepted = r.readInt() == 1
                if (accepted && r.dataAvail() >= 4) r.readInt() else null
            }
        } else {
            null
        }
        val status = refreshStatus()
        val ime = refreshDexImeState()
        if (externalDisplayId > android.view.Display.DEFAULT_DISPLAY) {
            OpalLogStore.i("InputFocus", "external_route display=$externalDisplayId mode=$targetMode " +
                "activeBinder=${svc != null} bound=${bound ?: "unknown"} physKbd=${ime.physicalKeyboardDetected} " +
                "connectedMice=${status.connectedMouseCount} routedDisplay=${status.mouseRoutedDisplayId}")
        }
        if (onDone != null) mainHandler.post { onDone(bound ?: 0) }
    }
}

internal fun BridgeClient.setLocalDesktopMousePinAsyncImpl(pinned: Boolean) {
    localDesktopMousePinned = pinned
    val mode = if (pinned) {
        BridgeProtocol.MouseTarget.PIN_LOCAL_DISPLAY0
    } else {
        BridgeProtocol.MouseTarget.UNPIN_LOCAL_DISPLAY0
    }
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    desktopControlExec.execute {
        val svc = requestedBinder?.takeIf { currentBinderFast() === it && DesktopSessionCoordinator.isControlOriginCurrent(originGrant) } ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_MOUSE_TARGET,
            oneway = false,
            writeArgs = { d ->
                d.writeInt(mode)
                d.writeInt(-1)
            },
        ) { it.readInt() }
        refreshDexImeState()
    }
}

internal fun BridgeClient.releaseExternalMouseRoutingAsyncImpl() {
    pendingExternalMouseTarget = null
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    desktopControlExec.execute {
        val svc = requestedBinder?.takeIf { currentBinderFast() === it && DesktopSessionCoordinator.isControlOriginCurrent(originGrant) } ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_MOUSE_TARGET,
            oneway = false,
            writeArgs = { d ->
                d.writeInt(BridgeProtocol.MouseTarget.RELEASE_EXTERNAL)
                d.writeInt(-1)
            },
        ) { it.readInt() }
        refreshStatus()
        refreshDexImeState()
    }
}

internal fun BridgeClient.onHostTaskRemovedImpl(hasPhysicalExternal: Boolean) {
    localDesktopMousePinned = false
    if (!hasPhysicalExternal) pendingExternalMouseTarget = null
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    desktopControlExec.execute {
        val start = android.os.SystemClock.elapsedRealtime()
        val svc = requestedBinder?.takeIf { currentBinderFast() === it && DesktopSessionCoordinator.isControlOriginCurrent(originGrant) } ?: run {
            OpalLogStore.w("InputFocus", "task_removed skipped daemon_disconnected")
            return@execute
        }
        if (_statusFlow.value.hostScreenOff && !_remoteStatusFlow.value.connected && !hasPhysicalExternal) {
            val wakeResult = transact(
                svc,
                BridgeProtocol.Tx.SET_HOST_SCREEN_POWER,
                oneway = false,
                writeArgs = { d -> d.writeInt(1) },
            ) { it.readInt() }
            OpalLogStore.i("InputFocus", "task_removed wake_result=$wakeResult")
        }
        val releaseMode = if (!hasPhysicalExternal && !_remoteStatusFlow.value.connected) {
            BridgeProtocol.MouseTarget.RELEASE_EXTERNAL
        } else {
            BridgeProtocol.MouseTarget.UNPIN_LOCAL_DISPLAY0
        }
        val result = transact(
            svc,
            BridgeProtocol.Tx.SET_MOUSE_TARGET,
            oneway = false,
            writeArgs = { d ->
                d.writeInt(releaseMode)
                d.writeInt(-1)
            },
        ) { it.readInt() }
        refreshStatus()
        OpalLogStore.i("InputFocus", "task_removed releaseMode=$releaseMode result=$result ext=$hasPhysicalExternal cast=${_remoteStatusFlow.value.connected} elapsedMs=${android.os.SystemClock.elapsedRealtime() - start}")
    }
}

internal fun BridgeClient.setPointerSpeedAsyncImpl(sensitivity: Float) {
    inputExec.execute {
        val svc = getService() ?: return@execute
        transact(
            svc,
            BridgeProtocol.Tx.SET_POINTER_SPEED,
            oneway = true,
            writeArgs = { d -> d.writeFloat(sensitivity) },
            readReply = { Unit },
        )
    }
}

internal fun BridgeClient.sendLocalImeFocus(
    focused: Boolean,
    hostDisplayId: Int,
    oneway: Boolean,
    onAck: (() -> Unit)?,
) {
    val original = currentBinderFast()
    val grant = DesktopSessionCoordinator.commandGrant()
    inputExec.execute {
        val svc = original?.takeIf { currentBinderFast() === it && DesktopSessionCoordinator.isControlOriginCurrent(grant) }
        if (svc != null) {
            transact(
                svc,
                BridgeProtocol.Tx.SET_LOCAL_IME_FOCUS,
                oneway = oneway,
                writeArgs = { d ->
                    d.writeInt(if (focused) 1 else 0)
                    d.writeInt(hostDisplayId.coerceAtLeast(0))
                },
                readReply = { r -> if (!oneway && r.dataAvail() >= 4) r.readInt() else 1 },
            )
        }
        if (onAck != null) {
            mainHandler.post(onAck)
        }
    }
}

internal fun BridgeClient.syncDexImeConfigSync(svc: IBinder, ctx: Context) {
    val displayMode = AppPrefs.getDexImeDisplayMode(ctx)
    val lockedIme = AppPrefs.getDexLockedImeId(ctx)
    val muteOnCast = AppPrefs.isMuteHostImeOnCastEnabled(ctx)
    val hardKbd = AppPrefs.getHardKbdSoftImeMode(ctx)
    val autoBridgeCast = AppPrefs.isAutoBridgeImeOnCastEnabled(ctx)
    transact(svc, BridgeProtocol.Tx.SET_DEX_IME_CONFIG, oneway = false, writeArgs = { d ->
        d.writeInt(displayMode)
        d.writeString(lockedIme)
        d.writeInt(if (muteOnCast) 1 else 0)
        d.writeInt(hardKbd)
        d.writeInt(if (autoBridgeCast) 1 else 0)
    }) { r ->
        r.readInt()
        if (r.dataAvail() > 0) r.readString()
    }
}

internal fun BridgeClient.setDexImeConfigAsyncImpl(
    ctx: Context?,
    displayMode: Int,
    lockedImeId: String,
    muteHostOnCast: Boolean,
    showWithHardKbd: Int,
    autoBridgeImeOnCast: Boolean,
    onDone: ((ok: Boolean, activeImeId: String) -> Unit)?,
) {
    if (ctx != null) {
        AppPrefs.setDexImeDisplayMode(ctx, displayMode)
        AppPrefs.setDexLockedImeId(ctx, lockedImeId)
        AppPrefs.setMuteHostImeOnCastEnabled(ctx, muteHostOnCast)
        AppPrefs.setHardKbdSoftImeMode(ctx, showWithHardKbd)
        AppPrefs.setAutoBridgeImeOnCastEnabled(ctx, autoBridgeImeOnCast)
    }
    ioExec.execute {
        val svc = getService()
        if (svc == null) {
            if (onDone != null) mainHandler.post { onDone(false, "") }
            return@execute
        }
        val result = transact(svc, BridgeProtocol.Tx.SET_DEX_IME_CONFIG, oneway = false, writeArgs = { d ->
            d.writeInt(displayMode)
            d.writeString(lockedImeId.trim())
            d.writeInt(if (muteHostOnCast) 1 else 0)
            d.writeInt(showWithHardKbd)
            d.writeInt(if (autoBridgeImeOnCast) 1 else 0)
        }) { r ->
            val ok = r.readInt() != 0
            val activeIme = if (r.dataAvail() > 0) r.readString().orEmpty() else ""
            ok to activeIme
        }
        refreshDexImeState()
        if (onDone != null) {
            mainHandler.post { onDone(result?.first == true, result?.second.orEmpty()) }
        }
    }
}

internal fun BridgeClient.setDexImeSessionActiveImpl(tag: String, active: Boolean) {
    val wasActive = activeDexSessionTags.isNotEmpty()
    if (active) {
        activeDexSessionTags.add(tag)
    } else {
        activeDexSessionTags.remove(tag)
    }
    val nowActive = activeDexSessionTags.isNotEmpty()
    io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient.onSessionChanged()
    if (wasActive == nowActive) return
    val requestedBinder = currentBinderFast()
    val originGrant = DesktopSessionCoordinator.commandGrant()
    desktopControlExec.execute {
        val svc = requestedBinder?.takeIf { currentBinderFast() === it && DesktopSessionCoordinator.isControlOriginCurrent(originGrant) } ?: return@execute
        transact(svc, BridgeProtocol.Tx.SET_DEX_IME_SESSION_ACTIVE, oneway = false, writeArgs = { d ->
            d.writeInt(if (nowActive) 1 else 0)
        }) { it.readInt() }
        refreshDexImeState()
    }
}

internal fun BridgeClient.refreshDexImeStateImpl(): DexImeRuntimeState {
    val svc = getService()
    if (svc == null) {
        val empty = DexImeRuntimeState()
        _imeStateFlow.value = empty
        return empty
    }
    val json = transact(svc, BridgeProtocol.Tx.GET_SYSTEM_IME_STATE, oneway = false, writeArgs = {}) { r ->
        r.readString().orEmpty()
    }
    return DexImeStateParser.parse(json).also { _imeStateFlow.value = it }
}

internal fun BridgeClient.refreshDexImeStateAsyncImpl(onDone: ((DexImeRuntimeState) -> Unit)?) {
    ioExec.execute {
        val state = refreshDexImeState()
        if (onDone != null) mainHandler.post { onDone(state) }
    }
}

internal fun BridgeClient.notifyBridgeImeEventAsyncImpl(
    eventType: Int,
    imeDisplayId: Int,
    inputType: Int,
    pkg: String,
    onYieldResult: ((String) -> Unit)?,
) {
    inputExec.execute {
        val svc = getService()
        if (svc == null) {
            if (onYieldResult != null) mainHandler.post { onYieldResult("") }
            return@execute
        }
        val oneway = onYieldResult == null && eventType != BridgeProtocol.BridgeImeEvent.YIELD_TO_DISPLAY0
        val yieldedImeId = transact(
            svc,
            BridgeProtocol.Tx.NOTIFY_BRIDGE_IME_EVENT,
            oneway = oneway,
            writeArgs = { d ->
                d.writeInt(eventType)
                d.writeInt(imeDisplayId)
                d.writeInt(inputType)
                d.writeString(pkg)
            },
        ) { r ->
            if (!oneway) {
                r.readInt()
                if (r.dataAvail() > 0) r.readString().orEmpty() else ""
            } else {
                ""
            }
        }.orEmpty()
        if (eventType == BridgeProtocol.BridgeImeEvent.YIELD_TO_DISPLAY0) {
            ioExec.execute { refreshDexImeState() }
        }
        if (onYieldResult != null) {
            mainHandler.post { onYieldResult(yieldedImeId) }
        }
    }
}
