package io.github.lengsukq.opaldesk.extensions.airplay

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.io.Closeable
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Discovered LAN AirPlay / RAOP / HappyCast-compatible receiver. */
internal data class AirPlayReceiver(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val raopPort: Int = -1,
    val model: String = "",
    val deviceId: String = "",
    val srcVers: String = "",
    val features: Long = 0L,
    val serviceTypes: Set<String> = emptySet(),
    val isLegacyHappyCastEndpoint: Boolean = false,
) {
    val label: String
        get() = buildString {
            append(name.ifBlank { host })
            if (model.isNotBlank() && !name.contains(model, ignoreCase = true)) {
                append(" · ").append(model)
            }
            append(" (").append(host).append(')')
        }

    fun supportsScreenMirroring(): Boolean {
        if (features == 0L) return true
        // Bit 7 (Screen) or Bit 48 (TransientPairing) or legacy HappyCast service
        return (features and (1L shl 7)) != 0L || isLegacyHappyCastEndpoint || serviceTypes.contains(AirPlayDiscovery.TYPE_AIRPLAY)
    }

    fun supportsTransientPairing(): Boolean =
        (features and (1L shl 48)) != 0L || (features and (1L shl 51)) != 0L

    fun requiresPinPairing(): Boolean =
        (features and (1L shl 46)) != 0L && !supportsTransientPairing()
}

/**
 * Multi-service LAN AirPlay mDNS/NSD discovery engine modeled after the analyzed sender:
 * discovers _airplay._tcp., _raop._tcp., _leboremote._tcp., and _db_cast_screen._tcp.,
 * holds a WifiManager.MulticastLock, serializes NsdManager.resolveService with backoff,
 * parses 64-bit features bitmasks, unescapes DNS-SD octal escapes, and merges RAOP/HappyCast ports.
 */
internal class AirPlayDiscovery(
    private val context: Context,
    private val onReceiverUpdated: (AirPlayReceiver) -> Unit,
) : Closeable {
    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val resolving = AtomicBoolean(false)
    private val listeners = ArrayList<NsdManager.DiscoveryListener>()
    private val receiversById = ConcurrentHashMap<String, AirPlayReceiver>()
    private val hostToId = ConcurrentHashMap<String, String>()
    private val pendingQueue = LinkedBlockingDeque<ResolveRequest>()
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "airplay-nsd").apply { isDaemon = true }
    }
    private var multicastLock: WifiManager.MulticastLock? = null

    private data class ResolveRequest(val info: NsdServiceInfo, val serviceType: String, val attempt: Int = 0)

    fun start(): Boolean {
        if (closed.get() || !started.compareAndSet(false, true)) return false
        val nsd = nsdManager ?: return false
        acquireMulticastLock()
        for (type in SERVICE_TYPES) {
            val listener = createDiscoveryListener(type)
            runCatching {
                nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            }.onSuccess { listeners.add(listener) }
        }
        return listeners.isNotEmpty()
    }

    fun snapshot(): List<AirPlayReceiver> = receiversById.values.toList()

    fun findById(id: String): AirPlayReceiver? = receiversById[id]

    private fun createDiscoveryListener(serviceType: String): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (closed.get()) return
                pendingQueue.offerLast(ResolveRequest(serviceInfo, serviceType, 0))
                scheduleNextResolve(0L)
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }

    private fun scheduleNextResolve(delayMs: Long) {
        if (closed.get()) return
        runCatching {
            scheduler.schedule({ drainResolveQueue() }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun drainResolveQueue() {
        if (closed.get() || !resolving.compareAndSet(false, true)) return
        val next = pendingQueue.pollFirst()
        if (next == null) {
            resolving.set(false)
            return
        }
        val nsd = nsdManager
        if (nsd == null) {
            resolving.set(false)
            return
        }
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(next.info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    resolving.set(false)
                    if (!closed.get() && next.attempt < RESOLVE_RETRIES) {
                        val retryDelay = if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE) RETRY_BUSY_MS else RETRY_ERROR_MS
                        pendingQueue.offerLast(next.copy(attempt = next.attempt + 1))
                        scheduleNextResolve(retryDelay)
                    } else {
                        scheduleNextResolve(PACING_MS)
                    }
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    resolving.set(false)
                    if (!closed.get()) {
                        handleResolved(resolved, next.serviceType)
                        scheduleNextResolve(PACING_MS)
                    }
                }
            })
        } catch (_: RuntimeException) {
            resolving.set(false)
            scheduleNextResolve(RETRY_ERROR_MS)
        }
    }

    private fun handleResolved(info: NsdServiceInfo, serviceType: String) {
        val host = info.host?.hostAddress?.takeIf { it.isNotBlank() && !it.contains(':') } ?: return
        val port = info.port
        if (port !in 1..65535) return
        val txt = LinkedHashMap<String, String>()
        info.attributes?.forEach { (k, v) ->
            if (k != null && v != null) {
                txt[k.lowercase(Locale.US)] = String(v, StandardCharsets.UTF_8).trim()
            }
        }
        val rawName = unescapeDnsLabel(info.serviceName.orEmpty())
        val existingId = hostToId[host]
        val merged = mergeDiscoveredService(
            existing = existingId?.let { receiversById[it] },
            serviceType = serviceType,
            rawName = rawName,
            host = host,
            port = port,
            txt = txt,
        ) ?: return
        receiversById[merged.id] = merged
        hostToId[host] = merged.id
        onReceiverUpdated(merged)
    }

    private fun acquireMulticastLock() {
        runCatching {
            val lock = wifiManager?.createMulticastLock("opaldesk-airplay-nsd")
            lock?.setReferenceCounted(false)
            lock?.acquire()
            multicastLock = lock
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val nsd = nsdManager
        listeners.forEach { listener ->
            runCatching { nsd?.stopServiceDiscovery(listener) }
        }
        listeners.clear()
        pendingQueue.clear()
        scheduler.shutdownNow()
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    companion object {
        const val TYPE_AIRPLAY = "_airplay._tcp."
        const val TYPE_RAOP = "_raop._tcp."
        const val TYPE_LEBO = "_leboremote._tcp."
        const val TYPE_DB_CAST = "_db_cast_screen._tcp."

        val SERVICE_TYPES = listOf(TYPE_AIRPLAY, TYPE_RAOP, TYPE_LEBO, TYPE_DB_CAST)

        private const val RESOLVE_RETRIES = 3
        private const val RETRY_BUSY_MS = 250L
        private const val RETRY_ERROR_MS = 180L
        private const val PACING_MS = 100L

        /** Unescapes DNS-SD octal escape sequences (\DDD) and backslash escapes into UTF-8 text. */
        internal fun unescapeDnsLabel(input: String): String {
            if (!input.contains('\\')) return input.trim()
            val out = ArrayList<Byte>(input.length)
            var i = 0
            while (i < input.length) {
                val c = input[i]
                if (c == '\\' && i + 3 < input.length &&
                    input[i + 1] in '0'..'9' && input[i + 2] in '0'..'9' && input[i + 3] in '0'..'9'
                ) {
                    val value = ((input[i + 1] - '0') * 100) + ((input[i + 2] - '0') * 10) + (input[i + 3] - '0')
                    if (value in 0..255) {
                        out.add(value.toByte())
                        i += 4
                        continue
                    }
                }
                if (c == '\\' && i + 1 < input.length) {
                    val next = input[i + 1]
                    for (b in next.toString().toByteArray(StandardCharsets.UTF_8)) out.add(b)
                    i += 2
                    continue
                }
                for (b in c.toString().toByteArray(StandardCharsets.UTF_8)) out.add(b)
                i++
            }
            return String(out.toByteArray(), StandardCharsets.UTF_8).trim()
        }

        /** Parses AirPlay 64-bit features string ("0x5A7FFFF7,0x1E" or single hex value). */
        internal fun parseFeaturesBitmask(raw: String?): Long {
            if (raw.isNullOrBlank()) return 0L
            val parts = raw.split(',')
            val low = parseHexUnsigned(parts[0])
            val high = if (parts.size > 1) parseHexUnsigned(parts[1]) else 0L
            return (low and 0xFFFF_FFFFL) or ((high and 0xFFFF_FFFFL) shl 32)
        }

        private fun parseHexUnsigned(token: String): Long {
            val cleaned = token.trim().removePrefix("0x").removePrefix("0X")
            return cleaned.toLongOrNull(16) ?: 0L
        }

        /** Extracts clean display name from RAOP "<MAC>@<Name>" format. */
        internal fun cleanServiceName(serviceType: String, rawName: String): String {
            if (serviceType == TYPE_RAOP) {
                val at = rawName.indexOf('@')
                if (at in 1 until rawName.length - 1) return rawName.substring(at + 1).trim()
            }
            return rawName.trim()
        }

        /** Merges a newly resolved mDNS service record into an existing receiver for the same host. */
        internal fun mergeDiscoveredService(
            existing: AirPlayReceiver?,
            serviceType: String,
            rawName: String,
            host: String,
            port: Int,
            txt: Map<String, String>,
        ): AirPlayReceiver? {
            val normalizedType = if (serviceType.endsWith('.')) serviceType else "$serviceType."
            val deviceId = txt["deviceid"]?.takeIf { it.isNotBlank() }
                ?: txt["devicemac"]?.takeIf { it.isNotBlank() }
                ?: existing?.deviceId.orEmpty()
            val stableId = deviceId.lowercase(Locale.US).ifBlank { existing?.id ?: host }
            val featuresRaw = txt["features"] ?: txt["ft"]
            val parsedFeatures = parseFeaturesBitmask(featuresRaw)
            val features = if (parsedFeatures != 0L) parsedFeatures else (existing?.features ?: 0L)
            val model = txt["model"]?.takeIf { it.isNotBlank() }
                ?: txt["rmodel"]?.takeIf { it.isNotBlank() }
                ?: txt["am"]?.takeIf { it.isNotBlank() }
                ?: existing?.model.orEmpty()
            val srcVers = txt["srcvers"]?.takeIf { it.isNotBlank() } ?: existing?.srcVers.orEmpty()
            val cleanedName = cleanServiceName(normalizedType, rawName)
            val name = when {
                normalizedType == TYPE_AIRPLAY && cleanedName.isNotBlank() -> cleanedName
                existing != null && existing.name.isNotBlank() -> existing.name
                else -> cleanedName.ifBlank { host }
            }
            val isRaop = normalizedType == TYPE_RAOP
            val isLegacyHappyCast = normalizedType == TYPE_LEBO || normalizedType == TYPE_DB_CAST ||
                (existing?.isLegacyHappyCastEndpoint == true) ||
                txt.containsKey("mirror") || txt.containsKey("rhd")
            val txtRaopPort = txt["raop"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: -1
            val raopPort = when {
                isRaop -> port
                txtRaopPort > 0 -> txtRaopPort
                else -> existing?.raopPort ?: -1
            }
            val primaryPort = when {
                normalizedType == TYPE_AIRPLAY -> port
                existing != null && existing.port > 0 && existing.serviceTypes.contains(TYPE_AIRPLAY) -> existing.port
                isRaop && existing != null && existing.port > 0 -> existing.port
                else -> port
            }
            return AirPlayReceiver(
                id = stableId,
                name = name,
                host = host,
                port = primaryPort,
                raopPort = raopPort,
                model = model,
                deviceId = deviceId,
                srcVers = srcVers,
                features = features,
                serviceTypes = (existing?.serviceTypes ?: emptySet()) + normalizedType,
                isLegacyHappyCastEndpoint = isLegacyHappyCast,
            )
        }
    }
}
