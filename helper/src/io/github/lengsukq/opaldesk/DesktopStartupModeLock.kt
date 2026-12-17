package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.external.ExternalAutoLaunchState
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class DesktopStartTarget { LOCAL, REMOTE }

/** Short-lived request ownership, before an Activity is able to claim the daemon renderer. */
internal class DesktopPendingStarts {
    private val _pending = MutableStateFlow<Map<DesktopStartTarget, Long>>(emptyMap())
    val pending = _pending.asStateFlow()
    private var sequence = 0L

    @Synchronized fun begin(target: DesktopStartTarget): Long {
        if (target in _pending.value) return -1L
        val id = ++sequence
        _pending.value = _pending.value + (target to id)
        return id
    }

    fun matches(target: DesktopStartTarget, id: Long) = id > 0 && _pending.value[target] == id

    @Synchronized fun finish(target: DesktopStartTarget, id: Long) {
        if (matches(target, id)) _pending.value = _pending.value - target
    }
}

internal data class DesktopStartupModeLock(val phase: DesktopSessionPhase, val liveMode: WorkspaceLaunchMode?) {
    val locked: Boolean get() = phase != DesktopSessionPhase.IDLE

    companion object {
        fun resolve(
            phase: DesktopSessionPhase,
            pendingInApp: Boolean,
            pendingPhysical: Boolean,
            physicalDesktop: Boolean,
            remoteDesktop: Boolean,
            reportedMode: WorkspaceLaunchMode?,
        ): DesktopStartupModeLock {
            val effective = when {
                phase != DesktopSessionPhase.IDLE -> phase
                physicalDesktop || remoteDesktop -> DesktopSessionPhase.ACTIVE
                pendingInApp || pendingPhysical -> DesktopSessionPhase.STARTING
                else -> DesktopSessionPhase.IDLE
            }
            return DesktopStartupModeLock(effective, reportedMode.takeIf {
                effective != DesktopSessionPhase.IDLE && effective != DesktopSessionPhase.STARTING
            })
        }
    }
}

/** Use live state at the event, not the previous Compose frame, to guard writes. */
internal fun desktopStartupModeLockNow() = DesktopStartupModeLock.resolve(
    phase = DesktopSessionCoordinator.phase.value,
    pendingInApp = DesktopSessionCoordinator.pendingStarts.value.isNotEmpty(),
    pendingPhysical = ExternalAutoLaunchState.tracker.pending.value,
    physicalDesktop = ExternalTrackpadBridge.sessionFlow.value.isPhysicalActive,
    remoteDesktop = BridgeClient.remoteStatusFlow.value.hasActiveDesktopCast,
    reportedMode = DesktopSessionCoordinator.liveWorkspaceMode.value,
)
