package io.github.lengsukq.opaldesk.extensions.airplay

import java.security.GeneralSecurityException

internal class AirPlayAuthFailure(val reason: String) : GeneralSecurityException(reason)

/** A known receiver is pinned until the user forgets it. No rejection can open a media path. */
internal object AirPlayHandshake {
    fun authenticate(
        remembered: Boolean,
        mode: String,
        transientAdvertised: Boolean,
        verifyRemembered: () -> AirPlayPairVerify.SessionKeys,
        transient: () -> AirPlayPairVerify.SessionKeys,
        pairPin: () -> AirPlayPairVerify.SessionKeys,
    ): AirPlayPairVerify.SessionKeys {
        if (remembered) {
            return try {
                verifyRemembered()
            } catch (rejected: AirPlayAuthFailure) {
                throw rejected
            } catch (_: Exception) {
                throw AirPlayAuthFailure("airplay_verify")
            }
        }
        if (mode == "pin") return pairPin()
        if (transientAdvertised) {
            return try {
                transient()
            } catch (_: Exception) {
                throw AirPlayAuthFailure("airplay_pair_rejected")
            }
        }
        if (mode == "transient") throw AirPlayAuthFailure("airplay_pair_rejected")
        return pairPin()
    }
}
