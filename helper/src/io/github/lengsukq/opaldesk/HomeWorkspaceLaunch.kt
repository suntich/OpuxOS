package io.github.lengsukq.opaldesk

import android.os.SystemClock
import io.github.lengsukq.opaldesk.compositor.WorkspaceLaunchRequest
import io.github.lengsukq.opaldesk.prefs.HomeWorkspaceChoice
import java.util.UUID

/** Exported Activity intents carry no workspace data. Only a confirmed, process-local choice can replay. */
internal object HomeWorkspaceLaunch {
    const val EXTRA = "explicit_workspace_launch"
    private const val VALID_MS = 15_000L
    private data class Pending(val nonce: String, val choice: HomeWorkspaceChoice, val deadline: Long)
    private var pending: Pending? = null

    @Synchronized fun issue(choice: HomeWorkspaceChoice, now: Long = SystemClock.elapsedRealtime()): String =
        UUID.randomUUID().toString().also { pending = Pending(it, choice, now + VALID_MS) }

    @Synchronized fun cancel(nonce: String) {
        if (pending?.nonce == nonce) pending = null
    }

    /** Never reinterpret a failed explicit launch as 'resume the last desktop'. */
    @Synchronized fun consume(sequence: Long, nonce: String?, now: Long = SystemClock.elapsedRealtime()): WorkspaceLaunchRequest? {
        val request = pending ?: return null
        if (nonce == null || nonce != request.nonce) return null
        pending = null
        if (now > request.deadline) return null
        return WorkspaceLaunchRequest(sequence, request.choice.mode, allowAutomatic = false, explicit = request.choice)
    }
}
