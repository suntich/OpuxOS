package io.github.lengsukq.opaldesk.net

import org.json.JSONException
import org.json.JSONObject

/** The optional v2 DEVICE_STATE terminal marker only applies to an authorized desktop stream. */
internal class CastDesktopEnd(private val desktopRole: Boolean, private val dexMode: Int) {
    private var authorized = false

    fun authorize() { authorized = true }

    fun acceptState(payload: ByteArray): Boolean {
        if (!authorized || !desktopRole || payload.isEmpty()) return false
        val state = try {
            JSONObject(payload.toString(Charsets.UTF_8))
        } catch (_: JSONException) {
            return false
        }
        return acceptState(state.optInt("displayMode", -1).takeUnless { it == -1 }, state.optString("sessionEndReason"))
    }

    internal fun acceptState(reportedMode: Int?, endReason: String): Boolean =
        authorized && desktopRole && reportedMode == dexMode && endReason == "dex_user_exit"
}
