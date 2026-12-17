package io.github.lengsukq.opaldesk.input

import android.os.IBinder
import android.os.SystemClock
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/** Session-only experiment, independent of the legacy IME IPC ordering. */
internal object BetaPeripheralLockClient {
    data class State(
        val enabled: Boolean = false,
        val pending: Boolean = false,
        val failed: Boolean = false,
        val bound: Int = 0,
        val transitioning: Int = 0,
        val unsupported: Int = 0,
        val recovery: Int = 0,
        val penExternal: Boolean = true,
        val touchExternal: Boolean = true,
        val diagnostics: String = "",
        val globalSupported: Boolean = false,
        val global: Boolean = false,
        val globalTarget: GlobalTarget = GlobalTarget.WAITING,
    ) {
        val nativeMotionEnabled: Boolean get() = enabled && !global
    }

    enum class GlobalTarget {
        WAITING, ACTIVE, SYSTEM_CONFLICT, UNSUPPORTED_DISPLAY
    }

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val executor by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "OpalBetaLock").apply { isDaemon = true } } }
    private var epoch = 0L
    private var generation = 0L
    private var desired = false
    private var lastActive = false
    private var desiredGlobal = false
    private var lastGlobalDisplay = -1
    private var polling = false
    private var penExternal = true
    private var touchExternal = true

    @Synchronized
    fun reset() {
        epoch++
        desired = false
        lastActive = false
        desiredGlobal = false
        lastGlobalDisplay = -1
        polling = false
        penExternal = true
        touchExternal = true
        mutableState.value = State()
    }

    private fun readConfiguration(parcel: android.os.Parcel, parsed: State?): State? {
        val available = parcel.dataAvail()
        if (parsed == null || (available != 8 && available != 16)) return null
        val updated = parsed.copy(penExternal = parcel.readInt() != 0, touchExternal = parcel.readInt() != 0)
        if (parcel.dataAvail() == 0) return updated
        val global = parcel.readInt() != 0
        val target = GlobalTarget.entries.getOrNull(parcel.readInt()) ?: return null
        return updated.copy(globalSupported = true, global = global, globalTarget = target)
    }

    @Synchronized
    fun setEnabled(enabled: Boolean, global: Boolean = false) {
        val current = mutableState.value
        if (current.pending || (global && !current.globalSupported)
            || (desired && desiredGlobal != global)
            || (desired == enabled && !current.failed)) return
        val service = BridgeClient.getService() ?: return
        desired = enabled
        desiredGlobal = global
        lastGlobalDisplay = wiredDisplayId(global)
        lastActive = isSessionActive(global, lastGlobalDisplay)
        send(service, enabled, lastActive)
    }

    @Synchronized
    fun setRouting(pen: Boolean, touch: Boolean) {
        if (mutableState.value.pending || !desired || desiredGlobal) return
        val service = BridgeClient.getService() ?: return
        penExternal = pen
        touchExternal = touch
        lastActive = BridgeClient.activeDexSessionTags.isNotEmpty()
        send(service, desired, lastActive)
    }

    @Synchronized
    fun onSessionChanged() {
        if (!desired) return
        val display = wiredDisplayId(desiredGlobal)
        val active = isSessionActive(desiredGlobal, display)
        if (active == lastActive && display == lastGlobalDisplay) return
        val service = BridgeClient.getService() ?: return
        lastActive = active
        lastGlobalDisplay = display
        send(service, desired, active)
    }

    private fun wiredDisplayId(global: Boolean): Int {
        if (!global) return -1
        val session = ExternalTrackpadBridge.sessionFlow.value
        return if (session.isPhysicalActive && !session.isWirelessDisplay && !session.isRemoteCastDisplay) session.displayId else -1
    }

    private fun isSessionActive(global: Boolean, display: Int): Boolean =
        if (global) display > 0 else BridgeClient.activeDexSessionTags.isNotEmpty()

    private fun send(service: IBinder, enabled: Boolean, active: Boolean) {
        val connection = epoch
        generation = maxOf(generation + 1L, SystemClock.elapsedRealtimeNanos())
        val sequence = generation
        val pen = penExternal
        val touch = touchExternal
        val global = desiredGlobal
        val globalDisplay = lastGlobalDisplay
        val supportsGlobal = mutableState.value.globalSupported
        mutableState.value = mutableState.value.copy(pending = true, failed = false)
        executor.execute {
            synchronized(this) {
                if (connection != epoch || BridgeClient.getService() !== service) return@execute
            }
            val result = BridgeClient.transact(
                service, BridgeProtocol.Tx.SET_BETA_PERIPHERAL_LOCK, oneway = false,
                writeArgs = {
                    it.writeInt(if (enabled) 1 else 0)
                    it.writeInt(if (active) 1 else 0)
                    it.writeLong(sequence)
                    it.writeInt(if (pen) 1 else 0)
                    it.writeInt(if (touch) 1 else 0)
                    if (supportsGlobal) {
                        it.writeInt(if (global) 1 else 0)
                        it.writeInt(globalDisplay)
                    }
                },
            ) {
                val ok = it.readInt() != 0
                ok to readConfiguration(it, parse(it.readString()))
            }
            synchronized(this) {
                if (connection == epoch && sequence == generation && BridgeClient.getService() === service) {
                    val actual = result?.second
                    mutableState.value = (actual ?: mutableState.value).copy(pending = false,
                        failed = result?.first != true || actual == null,
                        penExternal = actual?.penExternal ?: mutableState.value.penExternal,
                        touchExternal = actual?.touchExternal ?: mutableState.value.touchExternal,
                        diagnostics = mutableState.value.diagnostics)
                    desired = actual?.enabled ?: false
                    desiredGlobal = actual?.global ?: false
                    penExternal = mutableState.value.penExternal
                    touchExternal = mutableState.value.touchExternal
                }
            }
        }
    }

    @Synchronized
    fun refreshStatus(includeDiagnostics: Boolean = false) {
        if (polling || mutableState.value.pending) return
        val service = BridgeClient.getService() ?: return
        val connection = epoch
        val sequence = generation
        polling = true
        executor.execute {
            val actual = BridgeClient.transact(service, BridgeProtocol.Tx.GET_BETA_PERIPHERAL_STATE,
                oneway = false, writeArgs = {
                    it.writeInt(if (includeDiagnostics) 1 else 0)
                    it.writeInt(1)
                }) {
                val parsed = parse(it.readString())
                val diagnostics = if (it.dataAvail() > 0) it.readString().orEmpty() else ""
                readConfiguration(it, parsed)?.copy(diagnostics = diagnostics)
            }
            synchronized(this) {
                if (connection == epoch) {
                    polling = false
                    if (sequence == generation && BridgeClient.getService() === service && actual != null) {
                        mutableState.value = actual.copy(failed = mutableState.value.failed,
                            diagnostics = if (includeDiagnostics) actual.diagnostics else mutableState.value.diagnostics)
                        desired = actual.enabled
                        desiredGlobal = actual.global
                        penExternal = actual.penExternal
                        touchExternal = actual.touchExternal
                    }
                }
            }
        }
    }

    private fun parse(value: String?): State? {
        val parts = value?.split(",") ?: return null
        if (parts.size != 5) return null
        val numbers = parts.map { it.toIntOrNull() ?: return null }
        return State(enabled = numbers[0] == 1, bound = numbers[1],
            transitioning = numbers[2], unsupported = numbers[3], recovery = numbers[4])
    }
}
