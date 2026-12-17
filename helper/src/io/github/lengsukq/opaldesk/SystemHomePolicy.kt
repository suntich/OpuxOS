package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode

/** Only the Android HOME entry reads this preference. A null override keeps slot resolution in the renderer. */
internal data class SystemHomeChoice(
    val automatic: Boolean = false,
    val overrideMode: WorkspaceLaunchMode? = null,
) {
    companion object {
        fun parse(automatic: Boolean, mode: String?): SystemHomeChoice {
            if (mode == null) return SystemHomeChoice(automatic)
            return WorkspaceLaunchMode.parse(mode)?.let { SystemHomeChoice(automatic, it) } ?: SystemHomeChoice()
        }
    }
}

internal enum class SystemHomeAction { SHOW_APPS, BUSY, ACTIVATE, RESUME, START }

internal object SystemHomePolicy {
    private const val REENTRY_GUARD_MS = 3_000L

    fun shouldAutoEnter(isHomeIntent: Boolean, isRestore: Boolean, isDefaultHome: Boolean,
        onDeviceScreen: Boolean, choice: SystemHomeChoice): Boolean =
        isHomeIntent && !isRestore && isDefaultHome && onDeviceScreen && choice.automatic

    /** An OEM may send a fresh HOME after a failed launch instead of resuming our task. */
    fun decide(
        canEnterLocal: Boolean, transitionPending: Boolean, userStopping: Boolean,
        engineReady: Boolean, phase: DesktopSessionPhase, canResume: Boolean,
        automatic: Boolean, sinceNewLaunchMs: Long,
    ): SystemHomeAction = when {
        !canEnterLocal || transitionPending -> SystemHomeAction.BUSY
        userStopping || !engineReady -> SystemHomeAction.ACTIVATE
        canResume -> SystemHomeAction.RESUME
        phase != DesktopSessionPhase.IDLE -> SystemHomeAction.BUSY
        automatic && sinceNewLaunchMs in 0L until REENTRY_GUARD_MS -> SystemHomeAction.SHOW_APPS
        else -> SystemHomeAction.START
    }
}
