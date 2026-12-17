package io.github.lengsukq.opaldesk.widgets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Each surface opts in only to the metrics it actually renders. */
internal enum class WidgetMetric { BATTERY, MEMORY, LOAD, NETWORK, STORAGE, CLOCK, HARDWARE }

internal enum class WidgetFeed(vararg metrics: WidgetMetric) {
    PERFORMANCE(WidgetMetric.BATTERY, WidgetMetric.MEMORY, WidgetMetric.LOAD),
    HARDWARE(WidgetMetric.HARDWARE),
    STATUS(WidgetMetric.BATTERY, WidgetMetric.LOAD, WidgetMetric.CLOCK),
    BATTERY(WidgetMetric.BATTERY),
    NETWORK(WidgetMetric.NETWORK),
    CLOCK(WidgetMetric.CLOCK),
    MONITOR(WidgetMetric.BATTERY, WidgetMetric.MEMORY, WidgetMetric.NETWORK, WidgetMetric.STORAGE);

    val metrics = metrics.toSet()
}

internal data class WidgetCapacity(val total: Long = 0, val available: Long = 0) {
    val known get() = total > 0 && available in 0..total
    val used get() = if (known) total - available else 0L
    val fraction get() = if (known) used.toFloat() / total else 0f
}

internal data class WidgetReading(
    val dock: DockTelemetrySnapshot = DockTelemetrySnapshot(),
    val memory: WidgetCapacity = WidgetCapacity(),
    val storage: WidgetCapacity = WidgetCapacity(),
    val cpu: CpuTicks? = null,
    val rx: Long = -1,
    val tx: Long = -1,
    val hardware: HardwareReading = HardwareReading(),
)

internal data class HardwareReading(
    val cpuMhz: List<Int?> = emptyList(),
    val gpuMhz: Int? = null,
    val cpuC: Float? = null,
    val gpuC: Float? = null,
    val ddrC: Float? = null,
    val cameraC: Float? = null,
) {
    companion object {
        fun decode(raw: String?): HardwareReading {
            if (raw.isNullOrEmpty()) return HardwareReading()
            return runCatching {
                val json = org.json.JSONObject(raw)
                val cpu = json.optJSONArray("cpuMhz")
                fun freq(value: Int) = value.takeIf { it in 1..20_000 }
                fun temp(key: String) = json.optDouble(key).toFloat().takeIf {
                    it.isFinite() && it in -30f..160f
                }
                HardwareReading(
                    cpuMhz = List((cpu?.length() ?: 0).coerceAtMost(32)) { i ->
                        freq(cpu?.optInt(i, -1) ?: -1)
                    },
                    gpuMhz = freq(json.optInt("gpuMhz", -1)),
                    cpuC = temp("cpuC"), gpuC = temp("gpuC"), ddrC = temp("ddrC"), cameraC = temp("cameraC"),
                )
            }.getOrDefault(HardwareReading())
        }
    }
}

internal fun WidgetReading.onDisplay(hz: Float?): WidgetReading {
    val rate = hz?.takeIf { it.isFinite() && it > 0f }?.let { kotlin.math.round(it).toInt() } ?: 0
    return copy(dock = dock.copy(refreshRateHz = rate))
}

internal fun widgetRate(previous: Long, current: Long, elapsedMs: Long): Long =
    if (previous < 0 || current < previous || elapsedMs <= 0) -1
    else ((current - previous) * 1000.0 / elapsedMs).toLong()

/**
 * A single IO producer per process. Observers on different displays share raw measurements
 * but keep their own sampling windows; a 2s HUD never changes a 5s monitor's rate window.
 * No display, Activity or callback is stored in the provider.
 */
internal class WidgetTelemetryProvider(
    scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val read: (Set<WidgetMetric>) -> WidgetReading,
) {
    private data class Frame(val at: Long, val metrics: Set<WidgetMetric>, val reading: WidgetReading)

    private class Observer(val feed: WidgetFeed, seconds: Int) {
        val period = seconds.coerceIn(2, 30) * 1000L
        val channel = Channel<WidgetReading>(Channel.CONFLATED)
        var previous: Frame? = null
        var dueAt = 0L
            private set

        fun publish(frame: Frame, next: Long) {
            val before = previous
            val value = frame.reading
            val elapsed = frame.at - (before?.at ?: frame.at)
            val dock = value.dock.copy(
                cpuPercent = DockTelemetryMath.computeCpuPercent(before?.reading?.cpu, value.cpu) ?: -1,
                rxBytesPerSec = widgetRate(before?.reading?.rx ?: -1L, value.rx, elapsed),
                txBytesPerSec = widgetRate(before?.reading?.tx ?: -1L, value.tx, elapsed),
            )
            previous = frame
            dueAt = next
            channel.trySend(value.copy(dock = dock))
        }
    }

    private val observers = MutableStateFlow(emptyList<Observer>())

    init {
        scope.launch {
            while (isActive) {
                val active = observers.first { it.isNotEmpty() }
                val now = nowMs()
                // A matching live subscription is also our cache. There is nothing to clear on stop.
                for (observer in active) {
                    if (observer.previous != null) continue
                    val peer = active.firstOrNull {
                        it.period == observer.period && it.dueAt > now &&
                            it.previous?.metrics?.containsAll(observer.feed.metrics) == true
                    }
                    if (peer != null) observer.publish(checkNotNull(peer.previous), peer.dueAt)
                }
                val due = active.filter { it.dueAt <= now }
                if (due.isEmpty()) {
                    val waitMs = active.minOf { it.dueAt } - now
                    withTimeoutOrNull(waitMs) { observers.first { it !== active } }
                    continue
                }
                val metrics = due.flatMapTo(mutableSetOf()) { it.feed.metrics }
                val frame = Frame(now, metrics, optionalWidgetMetric { read(metrics) } ?: WidgetReading())
                // A newly visible page can need extra counters right away. After its first sample,
                // align it with existing observers of the same period rather than polling out of phase.
                for (observer in due) {
                    val peer = active.firstOrNull { it.period == observer.period && it.dueAt > now }
                    observer.publish(frame, peer?.dueAt ?: now + observer.period)
                }
            }
        }
    }

    fun observe(feed: WidgetFeed, seconds: Int): Flow<WidgetReading> = flow {
        val observer = Observer(feed, seconds)
        observers.update { it + observer }
        try {
            emitAll(observer.channel)
        } finally {
            observers.update { it - observer }
            observer.channel.cancel()
        }
    }
}

/** Optional Android counters can be missing or denied independently on different OEMs. */
internal inline fun <T> optionalWidgetMetric(read: () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
