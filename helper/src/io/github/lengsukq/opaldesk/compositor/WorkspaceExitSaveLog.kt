package io.github.lengsukq.opaldesk.compositor

import android.os.SystemClock
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.prefs.WorkspaceLaunchMode
import java.util.Locale

internal enum class ExitSaveFailure {
    BINDING_NOT_READY,
    DIALOG_OWNER_CHANGED,
    RENDERER_CHANGED,
    RENDERER_NOT_READY,
    WORKSPACE_NOT_SETTLED,
    PRIOR_DRAFT_PROTECTED,
    LAYOUT_WITHOUT_RENDERER,
    WORKSPACE_CHANGED_DURING_SAVE,
    FRESH_SCENE_UNAVAILABLE,
    SNAPSHOT_CHANGED,
    SNAPSHOT_INCOMPLETE,
    MEMORY_WRITE_REJECTED,
    OTHER_MODE_DRAFT_NOT_SETTLED,
    PROFILE_SAVE_FAILED,
    UNEXPECTED_SAVE_FAILURE,
}

/** No arguments or stored content are logged. Repeat taps cannot crowd out the report. */
internal object WorkspaceExitSaveLog {
    private val throttle = WorkspaceExitSaveThrottle()

    fun failure(reason: ExitSaveFailure, includeLayout: Boolean, mode: WorkspaceLaunchMode?) {
        if (!throttle.permit(reason, SystemClock.elapsedRealtime())) return
        OpalLogStore.w("WorkspaceExit", "save_failed reason=${reason.name.lowercase(Locale.ROOT)}" +
            " mode=${mode?.name?.lowercase(Locale.ROOT) ?: "unknown"} includeLayout=$includeLayout")
    }
}

internal class WorkspaceExitSaveThrottle {
    private val lastMs = LongArray(ExitSaveFailure.entries.size) { -REPEAT_INTERVAL_MS }

    @Synchronized
    fun permit(reason: ExitSaveFailure, elapsedMs: Long): Boolean {
        if (elapsedMs - lastMs[reason.ordinal] < REPEAT_INTERVAL_MS) return false
        lastMs[reason.ordinal] = elapsedMs
        return true
    }

    private companion object {
        const val REPEAT_INTERVAL_MS = 5_000L
    }
}
