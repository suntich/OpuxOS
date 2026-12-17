package io.github.lengsukq.opaldesk.external

import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure JVM-testable coordinator tracking auto-projected external displays, explicit user
 * dismissals ("退出外接桌面" / "退出投屏"), and launch generations so async/delayed fallback
 * launches never reopen the external desktop after the user exits.
 */
internal class ExternalAutoLaunchTracker(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }) {
    companion object {
        const val RETRY_DELAY_MS = 1_000L
        private const val MAX_FAILURES = 3
    }
    private var lastProjectedDisplayId: Int = -1
    private var userDismissedDisplayId: Int = -1
    private var launchGeneration: Long = 1L
    private val _pending = MutableStateFlow(false)
    val pending = _pending.asStateFlow()
    private var ready = false
        set(value) {
            field = value
            _pending.value = lastProjectedDisplayId > 0 && !value
        }
    private var workspaceMode: WorkspaceLaunchMode? = null
    private data class Failure(val count: Int, val retryAfterMs: Long)
    private val failures = mutableMapOf<Int, Failure>()

    private fun retryAllowed(displayId: Int): Boolean = failures[displayId]?.let {
        it.count < MAX_FAILURES && nowMs() >= it.retryAfterMs
    } ?: true

    @Synchronized
    fun currentLaunchToken(): Long = launchGeneration

    @Synchronized
    fun shouldAutoProject(
        primaryDisplayId: Int,
        autoExternalEnabled: Boolean,
    ): Boolean {
        if (!autoExternalEnabled || primaryDisplayId <= 0) return false
        if (lastProjectedDisplayId > 0 && !ready) return false
        if (primaryDisplayId == userDismissedDisplayId) return false
        if (primaryDisplayId == lastProjectedDisplayId) return false
        if (!retryAllowed(primaryDisplayId)) return false
        return true
    }

    /**
     * Records a display launch attempt and returns a generation token, or `-1L` when
     * auto-launch is suppressed because the user explicitly dismissed [displayId].
     */
    @Synchronized
    fun beginLaunch(
        displayId: Int,
        userInitiated: Boolean,
        workspaceMode: WorkspaceLaunchMode? = null,
    ): Long {
        if (displayId <= 0) return -1L
        // Even explicit taps must not invalidate a reservation already in flight.
        if (lastProjectedDisplayId > 0 && !ready) return -1L
        if (!userInitiated && (displayId == userDismissedDisplayId || displayId == lastProjectedDisplayId)) return -1L
        if (!userInitiated && !retryAllowed(displayId)) return -1L
        if (userInitiated) {
            userDismissedDisplayId = -1
        }
        lastProjectedDisplayId = displayId
        this.workspaceMode = workspaceMode
        ready = false
        launchGeneration += 1L
        return launchGeneration
    }

    @Synchronized
    fun isLaunchTokenActive(
        displayId: Int,
        token: Long,
    ): Boolean =
        token >= 1L &&
            token == launchGeneration &&
            displayId > 0 &&
            displayId == lastProjectedDisplayId &&
            displayId != userDismissedDisplayId

    @Synchronized
    fun workspaceModeForLaunch(displayId: Int, token: Long): WorkspaceLaunchMode? =
        workspaceMode.takeIf { isLaunchTokenActive(displayId, token) }

    @Synchronized
    fun markReady(displayId: Int, token: Long): Boolean {
        if (!isLaunchTokenActive(displayId, token)) return false
        ready = true
        failures.remove(displayId)
        return true
    }

    @Synchronized
    fun beginFallback(displayId: Int, token: Long): Long {
        if (!isLaunchTokenActive(displayId, token)) return -1L
        ready = false
        return ++launchGeneration
    }

    @Synchronized
    fun isPending(displayId: Int, token: Long): Boolean = isLaunchTokenActive(displayId, token) && !ready

    @Synchronized
    fun failLaunch(displayId: Int, token: Long): Boolean {
        if (!isLaunchTokenActive(displayId, token) || ready) return false
        lastProjectedDisplayId = -1
        workspaceMode = null
        ready = false
        launchGeneration++
        failures[displayId] = Failure((failures[displayId]?.count ?: 0) + 1, nowMs() + RETRY_DELAY_MS)
        return true
    }

    @Synchronized
    fun markUserDismissed(displayId: Int) {
        launchGeneration += 1L
        val effectiveId = if (displayId > 0) displayId else lastProjectedDisplayId
        if (effectiveId > 0) {
            userDismissedDisplayId = effectiveId
        }
        lastProjectedDisplayId = -1
        workspaceMode = null
        ready = false
    }

    @Synchronized
    fun onDisplayRemoved(displayId: Int) {
        if (displayId == lastProjectedDisplayId) {
            lastProjectedDisplayId = -1
            workspaceMode = null
            launchGeneration += 1L
            ready = false
        }
        if (displayId == userDismissedDisplayId) {
            userDismissedDisplayId = -1
        }
        failures.remove(displayId)
    }

    @Synchronized
    fun onNoPrimaryExternalDisplay() {
        // A transient empty enumeration is not proof of removal. The display listener
        // invalidates the specific launch when its actual display disappears.
    }

    @Synchronized
    fun snapshotDismissedDisplayId(): Int = userDismissedDisplayId

    @Synchronized
    fun snapshotLastProjectedDisplayId(): Int = lastProjectedDisplayId

    @Synchronized
    fun reset() {
        lastProjectedDisplayId = -1
        userDismissedDisplayId = -1
        workspaceMode = null
        launchGeneration++
        ready = false
        failures.clear()
    }
}

internal object ExternalAutoLaunchState {
    val tracker = ExternalAutoLaunchTracker()
    val stabilityTracker = ExternalDisplayStabilityTracker()
}
