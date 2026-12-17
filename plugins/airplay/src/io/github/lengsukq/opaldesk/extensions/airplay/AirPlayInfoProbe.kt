package io.github.lengsukq.opaldesk.extensions.airplay

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID

/** Negotiated video encoding profile derived from receiver /info displays[0] and user settings. */
internal data class AirPlayVideoProfile(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrateBps: Int,
) {
    val bitrateKbps: Int get() = bitrateBps / 1000

    companion object {
        const val DEFAULT_WIDTH = 1920
        const val DEFAULT_HEIGHT = 1080
        const val DEFAULT_FPS = 60
        const val DEFAULT_BITRATE_BPS = 16_000_000
        const val MIN_LONG_EDGE = 640
        const val MIN_SHORT_EDGE = 360
        const val MIN_ADAPTIVE_BITRATE_BPS = 8_000_000
        private const val REF_PIXEL_RATE = 1920L * 1080L * 60L // 124,416,000

        fun defaultProfile(): AirPlayVideoProfile =
            AirPlayVideoProfile(DEFAULT_WIDTH, DEFAULT_HEIGHT, DEFAULT_FPS, DEFAULT_BITRATE_BPS)

        fun alignEven(value: Int, minVal: Int): Int = (value.coerceAtLeast(minVal)) and -2

        /** Computes adaptive video profile from probed receiver display and optional user settings. */
        fun resolve(display: ReceiverDisplay?, settings: Map<String, String>): AirPlayVideoProfile {
            val maxWidth = display?.width?.takeIf { it > 0 }?.coerceAtMost(4096)
            val maxHeight = display?.height?.takeIf { it > 0 }?.coerceAtMost(4096)
            var width = maxWidth ?: DEFAULT_WIDTH
            var height = maxHeight ?: DEFAULT_HEIGHT
            val maxFps = display?.maxFps?.takeIf { it > 0 }?.coerceAtMost(60) ?: DEFAULT_FPS
            val maxRate = display?.maxBitrateBps?.takeIf { it > 0 }?.coerceAtMost(32_000_000)

            // User resolution override
            when (settings["resolution"]) {
                "1080p" -> { width = 1920; height = 1080 }
                "720p" -> { width = 1280; height = 720 }
                "1440p" -> { width = 2560; height = 1440 }
            }
            // A saved preference is a target, not permission to exceed the receiver limits.
            width = minOf(width, maxWidth ?: width)
            height = minOf(height, maxHeight ?: height)
            val targetFps = settings["fps"]?.toIntOrNull()?.takeIf { it in 15..120 } ?: DEFAULT_FPS
            val fps = minOf(targetFps, maxFps)
            val targetMbps = settings["bitrate"]?.toIntOrNull()?.takeIf { it in 2..32 }
            val requested = targetMbps?.times(1_000_000) ?: maxRate ?: estimateBitrate(width, height, fps)
            val bitrate = minOf(requested, maxRate ?: requested)
            require(bitrate >= 500_000) { "Receiver bitrate below encoder minimum" }

            // Enforce minimum bounds & even alignment
            val landscape = width >= height
            width = alignEven(width, if (landscape) MIN_LONG_EDGE else MIN_SHORT_EDGE)
            height = alignEven(height, if (landscape) MIN_SHORT_EDGE else MIN_LONG_EDGE)
            return AirPlayVideoProfile(width, height, fps, bitrate)
        }

        internal fun estimateBitrate(width: Int, height: Int, fps: Int): Int {
            val scaled = (width.toLong() * height.toLong() * fps.toLong() * DEFAULT_BITRATE_BPS.toLong()) / REF_PIXEL_RATE
            return scaled.coerceAtLeast(MIN_ADAPTIVE_BITRATE_BPS.toLong()).coerceAtMost(24_000_000L).toInt()
        }
    }
}

internal data class ReceiverDisplay(
    val width: Int,
    val height: Int,
    val maxFps: Int,
    val maxBitrateBps: Int,
)

internal data class ReceiverProbeResult(
    val controlPort: Int,
    val name: String,
    val model: String,
    val deviceId: String,
    val features: Long,
    val statusFlags: Long,
    val display: ReceiverDisplay?,
)

/**
 * Multi-port RTSP /info capability prober matching AirPlayReceiverInfoProbe:
 * probes candidate control ports in priority order, parses binary plist displays[0] & features,
 * and returns the working control port + negotiated display capabilities.
 */
internal object AirPlayInfoProbe {
    private const val PROBE_TIMEOUT_MS = 3_000
    private val HAPPYCAST_FALLBACK_PORTS = intArrayOf(52244, 52245, 52246)
    private val BITRATE_KEYS = listOf(
        "maxVideoBitRate",
        "maxVideoBitrate",
        "maxBitRate",
        "maxBitrate",
        "videoBitRate",
        "videoBitrate",
    )

    /** Builds ordered, deduplicated list of RTSP control ports to probe. */
    internal fun candidatePorts(receiver: AirPlayReceiver): List<Int> {
        val ports = LinkedHashSet<Int>()
        fun addIfValid(p: Int) {
            if (p in 1..65535) ports.add(p)
        }
        if (receiver.isLegacyHappyCastEndpoint) addIfValid(receiver.raopPort)
        addIfValid(receiver.port)
        if (!receiver.isLegacyHappyCastEndpoint) addIfValid(receiver.raopPort)
        addIfValid(7000)
        for (p in HAPPYCAST_FALLBACK_PORTS) addIfValid(p)
        return ports.toList()
    }

    /** Probes candidate ports and returns the first valid /info response, or null if unreachable. */
    fun probe(
        receiver: AirPlayReceiver,
        socketFactory: () -> Socket = { Socket() },
    ): ReceiverProbeResult? {
        for (port in candidatePorts(receiver)) {
            val result = probePort(receiver, port, socketFactory)
            if (result != null) return result
        }
        return null
    }

    private fun probePort(
        receiver: AirPlayReceiver,
        port: Int,
        socketFactory: () -> Socket,
    ): ReceiverProbeResult? {
        val socket = socketFactory()
        return try {
            socket.connect(InetSocketAddress(receiver.host, port), PROBE_TIMEOUT_MS)
            AirPlayRtspClient(
                socket = socket,
                sessionId = UUID.randomUUID().toString(),
                clientInstance = "1122334455667788",
                timeoutMs = PROBE_TIMEOUT_MS,
            ).use { rtsp ->
                val resp = rtsp.getInfo()
                if (resp.statusCode in 200..299 && resp.body.isNotEmpty()) {
                    parseInfoPlist(resp.body, port, receiver)
                } else if (resp.statusCode == 403 || resp.statusCode == 470) {
                    // Receiver reachable on this port but requires pairing before /info
                    ReceiverProbeResult(
                        controlPort = port,
                        name = receiver.name,
                        model = receiver.model,
                        deviceId = receiver.deviceId,
                        features = receiver.features,
                        statusFlags = 0L,
                        display = null,
                    )
                } else {
                    null
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Parses an AirPlay /info binary plist payload into ReceiverProbeResult. */
    @Suppress("UNCHECKED_CAST")
    internal fun parseInfoPlist(
        body: ByteArray,
        port: Int,
        fallback: AirPlayReceiver,
    ): ReceiverProbeResult {
        val root = BinaryPlist.decode(body) as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected dictionary in /info plist")
        val name = (root["name"] as? String)?.takeIf { it.isNotBlank() } ?: fallback.name
        val model = (root["model"] as? String)?.takeIf { it.isNotBlank() } ?: fallback.model
        val deviceId = (root["deviceID"] as? String)?.takeIf { it.isNotBlank() }
            ?: (root["macAddress"] as? String)?.takeIf { it.isNotBlank() }
            ?: fallback.deviceId
        val features = numberToLong(root["features"]) ?: fallback.features
        val statusFlags = numberToLong(root["statusFlags"]) ?: 0L
        val displays = root["displays"] as? List<*>
        val firstDisplay = displays?.firstOrNull() as? Map<String, Any?>
        val display = firstDisplay?.let { parseDisplay(it) }
        return ReceiverProbeResult(
            controlPort = port,
            name = name,
            model = model,
            deviceId = deviceId,
            features = features,
            statusFlags = statusFlags,
            display = display,
        )
    }

    internal fun parseDisplay(dict: Map<String, Any?>): ReceiverDisplay {
        val width = numberToInt(dict["widthPixels"]) ?: numberToInt(dict["width"]) ?: 0
        val height = numberToInt(dict["heightPixels"]) ?: numberToInt(dict["height"]) ?: 0
        val maxFps = numberToInt(dict["maxFPS"]) ?: numberToInt(dict["refreshRate"]) ?: 0
        var bitrate = 0
        for (key in BITRATE_KEYS) {
            val raw = numberToInt(dict[key])
            if (raw != null && raw > 0) {
                bitrate = if (raw < 100_000) raw * 1_000 else raw
                break
            }
        }
        return ReceiverDisplay(width = width, height = height, maxFps = maxFps, maxBitrateBps = bitrate)
    }

    private fun numberToLong(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> value.toLong()
        is String -> AirPlayDiscovery.parseFeaturesBitmask(value).takeIf { it != 0L } ?: value.toLongOrNull()
        else -> null
    }

    private fun numberToInt(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is Double -> value.toInt()
        is String -> value.toIntOrNull()
        else -> null
    }
}
