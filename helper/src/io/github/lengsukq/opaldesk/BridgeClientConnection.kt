package io.github.lengsukq.opaldesk

import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.AppPrefs
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.protocol.DaemonStatus
import io.github.lengsukq.opaldesk.protocol.HostBlackoutMode
import java.nio.charset.StandardCharsets

internal fun BridgeClient.requestBinderImpl(ctx: Context?) {
    if (isBinderAliveFast()) return
    val appCtx = ctx?.applicationContext
    ioExec.execute {
        if (getService() != null) return@execute
        try {
            LocalSocket().use { sock ->
                sock.connect(
                    LocalSocketAddress(
                        BridgeProtocol.CTL_SOCKET_NAME,
                        LocalSocketAddress.Namespace.ABSTRACT,
                    ),
                )
                sock.soTimeout = 800
                sock.outputStream.write("NEED_BINDER\n".toByteArray(StandardCharsets.UTF_8))
                sock.outputStream.flush()
            }
        } catch (_: Throwable) {
        }
        if (appCtx != null) {
            try {
                appCtx.sendBroadcast(Intent(BridgeProtocol.ACTION_NEED_BINDER))
            } catch (_: Throwable) {
            }
        }
    }
}

/**
 * Synchronously attempts to bind to an already-running daemon over [BridgeProtocol.CTL_SOCKET_NAME]
 * within [timeoutMs] and returns the refreshed [DaemonStatus] (also hydrating scene and remote flows).
 */
internal fun BridgeClient.connectAndRefreshStatusSyncImpl(ctx: Context?, timeoutMs: Long = 900L): DaemonStatus {
    bindAppContext(ctx)
    if (getService() != null) {
        val st = refreshStatus()
        if (st.connected) {
            refreshSceneSnapshot()
            refreshRemoteStatus()
            return st
        }
    }
    val latch = java.util.concurrent.CountDownLatch(1)
    val listener = Runnable { latch.countDown() }
    binderReadyListeners.add(listener)
    try {
        if (getService() == null) {
            var daemonListening = false
            try {
                LocalSocket().use { sock ->
                    sock.connect(
                        LocalSocketAddress(
                            BridgeProtocol.CTL_SOCKET_NAME,
                            LocalSocketAddress.Namespace.ABSTRACT,
                        ),
                    )
                    sock.soTimeout = timeoutMs.toInt().coerceIn(250, 1500)
                    sock.outputStream.write("NEED_BINDER\n".toByteArray(StandardCharsets.UTF_8))
                    sock.outputStream.flush()
                    sock.inputStream.read()
                    daemonListening = true
                }
            } catch (_: Throwable) {
            }
            val appCtx = ctx?.applicationContext ?: appContext
            if (appCtx != null) {
                try {
                    appCtx.sendBroadcast(Intent(BridgeProtocol.ACTION_NEED_BINDER))
                } catch (_: Throwable) {
                }
            }
            if (getService() == null) {
                val waitMs = if (daemonListening) timeoutMs.coerceAtLeast(300L) else minOf(timeoutMs, 260L)
                try {
                    latch.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    } finally {
        binderReadyListeners.remove(listener)
    }
    val st = refreshStatus()
    if (st.connected) {
        refreshSceneSnapshot()
        refreshRemoteStatus()
    }
    return st
}


internal fun BridgeClient.refreshStatusImpl(): DaemonStatus {
    val svc = getService()
    if (svc == null) {
        val disconnected = DaemonStatus(connected = false)
        _statusFlow.value = disconnected
        return disconnected
    }
    return transact(svc, BridgeProtocol.Tx.GET_DAEMON_STATUS, oneway = false, writeArgs = {}) { reply ->
        val protocol = reply.readInt()
        if (protocol != BridgeProtocol.PROTOCOL_VERSION) return@transact DaemonStatus(
            connected = true, protocolVersion = protocol,
            versionState = io.github.lengsukq.opaldesk.protocol.DaemonVersionState.RESTART_REQUIRED)
        DaemonStatus(
            connected = true,
            protocolVersion = protocol,
            daemonUid = reply.readInt(),
            injectStatus = reply.readInt(),
            inputBackendMode = reply.readInt(),
            activeVdCount = reply.readInt(),
            maxVdCount = reply.readInt(),
            windowCount = reply.readInt(),
            rootEnhanced = reply.readInt() != 0,
            canvasWidth = reply.readInt(),
            canvasHeight = reply.readInt(),
            canvasDpi = reply.readInt(),
            targetFps = reply.readInt(),
            windowDpiScalePct = reply.readInt(),
            mouseTargetMode = reply.readInt(),
            boundMouseCount = reply.readInt(),
            connectedMouseCount = reply.readInt(),
            mouseRoutedDisplayId = reply.readInt(),
            hostScreenOff = reply.readInt() != 0,
            globalCustomDpi = reply.readInt(),
            remoteMicEnabled = reply.readInt() != 0,
            remoteCameraEnabled = reply.readInt() != 0,
            audioRouteMode = reply.readInt(),
            windowSupersampleMode = reply.readInt(),
            forcePhoneSpeaker = reply.readInt() != 0,
            daemonJarSha256 = reply.readString(),
            defaultWindowPreset = reply.readInt().coerceIn(0, 2),
            followAppOrientation = reply.readInt() != 0,
            mouseTouchCompatibility = reply.readInt() != 0,
            nativeMotionPassthrough = reply.readInt() != 0,
            nativeKeyPassthrough = reply.readInt() != 0,
            hostBlackoutMode = if (reply.dataAvail() >= 4) HostBlackoutMode.fromWire(reply.readString())
                else HostBlackoutMode.UNKNOWN,
        )
    }?.let { st ->
        st.copy(versionState = io.github.lengsukq.opaldesk.protocol.DaemonVersionPolicy.evaluate(
            st.connected, st.protocolVersion, expectedDaemonSha256(), st.daemonJarSha256))
    }?.also { st ->
        if (currentBinderIdentity() !== svc) return _statusFlow.value
        if (st.restartRequired && !_statusFlow.value.restartRequired) {
            OpalLogStore.w("IPC", "Running daemon differs from bundled engine; reactivation required")
        }
        _statusFlow.value = st
        if (st.connected && !st.restartRequired && !st.rootEnhanced && io.github.lengsukq.opaldesk.prefs.AppPrefs.remoteCameraEnabledFlow.value) {
            io.github.lengsukq.opaldesk.prefs.AppPrefs.setRemoteCameraEnabled(appContext, false)
        }
    } ?: DaemonStatus(connected = false).also { _statusFlow.value = it }
}

internal fun BridgeClient.shutdownDaemonSyncImpl(
    closeWindows: Boolean = true,
    removeTasks: Boolean = false,
    waitForExitMs: Long = 0L,
) {
    localDesktopMousePinned = false
    pendingExternalMouseTarget = null
    val svc = getService()
    var sentShutdownViaBinder = false
    if (svc != null) {
        transact(
            svc,
            BridgeProtocol.Tx.SET_MOUSE_TARGET,
            oneway = false,
            writeArgs = { d ->
                d.writeInt(BridgeProtocol.MouseTarget.RELEASE_EXTERNAL)
                d.writeInt(-1)
            },
        ) { it.readInt() }
        if (closeWindows) {
            transact(
                svc,
                BridgeProtocol.Tx.CLOSE_ALL_WINDOWS,
                oneway = false,
                writeArgs = { d -> d.writeDesktopGrant(DesktopSessionCoordinator.commandGrant()); d.writeInt(if (removeTasks) 1 else 0) },
            ) { it.readInt() }
        }
        sentShutdownViaBinder = (
            transact(svc, BridgeProtocol.Tx.SHUTDOWN, oneway = false, writeArgs = {}) { it.readInt() } != null
            )
    }
    if (!sentShutdownViaBinder) {
        // Fallback to abstract control socket so daemon shutdown & mouse/focus cleanup never
        // get skipped if the Activity exited before Binder finished connecting!
        sendControlSocketShutdown(timeoutMs = 1500)
    }
    if (waitForExitMs > 0L) {
        waitForDaemonControlSocketExit(waitForExitMs)
    }
    resetAfterShutdown()
}

private fun BridgeClient.sendControlSocketShutdown(timeoutMs: Int): Boolean {
    return try {
        LocalSocket().use { sock ->
            sock.connect(
                LocalSocketAddress(
                    BridgeProtocol.CTL_SOCKET_NAME,
                    LocalSocketAddress.Namespace.ABSTRACT,
                ),
            )
            sock.soTimeout = timeoutMs
            sock.outputStream.write("SHUTDOWN\n".toByteArray(StandardCharsets.UTF_8))
            sock.outputStream.flush()
            sock.inputStream.read()
        }
        true
    } catch (_: Throwable) {
        false
    }
}

private fun BridgeClient.waitForDaemonControlSocketExit(timeoutMs: Long) {
    val deadline = System.currentTimeMillis() + timeoutMs
    var fallbackSent = false
    while (System.currentTimeMillis() < deadline) {
        val stillListening = try {
            LocalSocket().use { sock ->
                sock.connect(
                    LocalSocketAddress(
                        BridgeProtocol.CTL_SOCKET_NAME,
                        LocalSocketAddress.Namespace.ABSTRACT,
                    ),
                )
            }
            true
        } catch (_: Throwable) {
            false
        }
        if (!stillListening) return
        if (!fallbackSent && System.currentTimeMillis() + (timeoutMs / 2) >= deadline) {
            fallbackSent = true
            sendControlSocketShutdown(timeoutMs = 800)
        }
        try {
            Thread.sleep(80L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return
        }
    }
}
