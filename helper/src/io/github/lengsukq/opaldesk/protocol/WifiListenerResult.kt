package io.github.lengsukq.opaldesk.protocol

/** Effective settings reported by SET_WIFI_STREAM_ENABLED, including failed binds. */
internal data class WifiListenerResult(
    val enabled: Boolean,
    val port: Int,
    val fingerprint: String,
    val scope: Int,
    val error: String = "",
) {
    fun applyTo(previous: RemoteStreamStatus): RemoteStreamStatus = previous.copy(
        wifiEnabled = enabled,
        wifiPort = port,
        certFingerprint = fingerprint,
        tlsBindScope = scope,
        // An invitation is specific to the previous listener. Only a full status can supply a new one.
        publicIpv6Invite = "",
        publicIpv6Address = "",
    )
}
