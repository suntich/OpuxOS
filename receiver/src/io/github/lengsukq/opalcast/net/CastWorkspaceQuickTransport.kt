package io.github.lengsukq.opalcast.net

import io.github.lengsukq.opalcast.policy.UplinkFrame
import org.json.JSONObject

/** Existing v2 WINDOW_ACTION (shared/opalcast/wire.json), not a new raw command or frame type. */
private const val WINDOW_ACTION_FRAME = 0x2B

internal fun OpalCastClient.sendWorkspaceQuick(action: JSONObject): Boolean {
    if (sessionRole != OpalCastClient.SESSION_ROLE_DESKTOP || !running.get() || closed.get() || stopping.get()) return false
    return outQueue.offer(UplinkFrame(WINDOW_ACTION_FRAME, 0, OpalCastClient.safeElapsedRealtimeNanos() / 1000L,
        action.toString().toByteArray(Charsets.UTF_8)))
}
