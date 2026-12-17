package io.github.lengsukq.opaldesk.widgets

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class WidgetTelemetryProviderTest {
    @Test fun oneReadAcrossDisplaysAndNoReplayAfterLastObserverLeaves() = runBlocking {
        val worker = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            var reads = 0
            val provider = WidgetTelemetryProvider(worker, { 1000L }) {
                reads++
                WidgetReading(rx = reads.toLong())
            }
            yield()
            assertEquals(0, reads)
            withTimeout(5000) {
                val firstDisplay = Channel<WidgetReading>(Channel.CONFLATED)
                val visible = launch { provider.observe(WidgetFeed.NETWORK, 2).collect { firstDisplay.send(it) } }
                val first = firstDisplay.receive()
                val second = provider.observe(WidgetFeed.NETWORK, 2).first()
                assertEquals(1, reads)
                assertEquals(60, first.onDisplay(59.94f).dock.refreshRateHz)
                assertEquals(120, second.onDisplay(120f).dock.refreshRateHz)
                assertEquals(0, first.dock.refreshRateHz)
                assertEquals(0, first.onDisplay(Float.NaN).dock.refreshRateHz)
                visible.cancelAndJoin()
                assertEquals(2L, provider.observe(WidgetFeed.NETWORK, 2).first().rx)
                assertEquals(2, reads)
            }
        } finally { worker.cancel() }
    }

    @Test fun subscribersKeepIndependentIntervalsAndNoUnusedSensorsArePolled() = runBlocking {
        val worker = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            var now = 100L
            val reads = mutableListOf<Set<WidgetMetric>>()
            val provider = WidgetTelemetryProvider(worker, { now }) { metrics ->
                reads.add(metrics)
                WidgetReading(rx = now * 2)
            }
            withTimeout(5000) {
                val fast = Channel<WidgetReading>(Channel.CONFLATED)
                val slow = Channel<WidgetReading>(Channel.CONFLATED)
                val a = launch(start = CoroutineStart.UNDISPATCHED) {
                    provider.observe(WidgetFeed.NETWORK, 0).collect { fast.send(it) }
                }
                val b = launch(start = CoroutineStart.UNDISPATCHED) {
                    provider.observe(WidgetFeed.MONITOR, 5).collect { slow.send(it) }
                }
                assertEquals(-1L, fast.receive().dock.rxBytesPerSec)
                assertEquals(-1L, slow.receive().dock.rxBytesPerSec)
                assertEquals(listOf(WidgetFeed.MONITOR.metrics), reads)
                // A subscriber change wakes the scheduler, so fake time can be advanced without sleep.
                now += 1999
                provider.observe(WidgetFeed.NETWORK, 2).first()
                assertEquals(1, reads.size)
                now++
                provider.observe(WidgetFeed.NETWORK, 2).first()
                assertEquals(2000L, fast.receive().dock.rxBytesPerSec)
                assertTrue(slow.tryReceive().isFailure)
                assertEquals(WidgetFeed.NETWORK.metrics, reads.last())
                a.cancelAndJoin()
                now += 3000
                provider.observe(WidgetFeed.MONITOR, 5).first()
                assertEquals(2000L, slow.receive().dock.rxBytesPerSec)
                assertEquals(3, reads.size)
                assertFalse(reads.any { WidgetMetric.LOAD in it })
                b.cancelAndJoin()
            }
        } finally { worker.cancel() }
    }

    @Test fun staggeredPagesWithDifferentSensorsJoinTheSameCadence() = runBlocking {
        val worker = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            var now = 100L
            val polls = mutableListOf<Set<WidgetMetric>>()
            val provider = WidgetTelemetryProvider(worker, { now }) { polls.add(it); WidgetReading() }
            withTimeout(5000) {
                val network = Channel<WidgetReading>(Channel.CONFLATED)
                val monitor = Channel<WidgetReading>(Channel.CONFLATED)
                val a = launch { provider.observe(WidgetFeed.NETWORK, 2).collect { network.send(it) } }
                network.receive()
                now += 500
                val b = launch { provider.observe(WidgetFeed.MONITOR, 2).collect { monitor.send(it) } }
                monitor.receive()
                assertEquals(2, polls.size)
                now += 1500
                provider.observe(WidgetFeed.NETWORK, 2).first()
                network.receive()
                monitor.receive()
                assertEquals(3, polls.size)
                assertEquals(WidgetFeed.MONITOR.metrics, polls.last())
                a.cancelAndJoin()
                b.cancelAndJoin()
            }
        } finally { worker.cancel() }
    }

    @Test fun multipleConcurrentReadersShareOneSample() = runBlocking {
        val worker = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val reads = AtomicInteger()
            val provider = WidgetTelemetryProvider(worker, { 100L }) {
                WidgetReading(rx = reads.incrementAndGet().toLong())
            }
            withTimeout(5000) {
                val ready = Channel<Unit>(1)
                val anchor = launch { provider.observe(WidgetFeed.MONITOR, 2).collect { ready.send(Unit) } }
                ready.receive()
                val collectors = List(24) { async(Dispatchers.Default) { provider.observe(WidgetFeed.NETWORK, 2).first() } }
                for (reader in collectors) assertEquals(1L, reader.await().rx)
                assertEquals(1, reads.get())
                anchor.cancelAndJoin()
            }
        } finally { worker.cancel() }
    }

    @Test fun deniedSourcesRemainUnknownAndDoNotStopFutureReads() = runBlocking {
        val worker = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            var attempts = 0
            val provider = WidgetTelemetryProvider(worker, { 1L }) {
                if (++attempts == 1) throw SecurityException()
                WidgetReading(rx = 42L)
            }
            withTimeout(5000) {
                val unknown = provider.observe(WidgetFeed.MONITOR, 2).first()
                assertEquals(-1L, unknown.rx)
                assertFalse(unknown.memory.known)
                assertNull(unknown.dock.networkOnline)
                assertTrue(unknown.dock.powerWatts.isNaN())
                assertEquals("—", unknown.dock.batteryText)
                assertEquals(42L, provider.observe(WidgetFeed.MONITOR, 2).first().rx)
            }
        } finally { worker.cancel() }
    }

    @Test fun ratesDoNotTurnUnavailableOrResetCountersIntoZero() {
        assertEquals(-1L, widgetRate(-1, 50, 2000))
        assertEquals(-1L, widgetRate(500, -1, 2000))
        assertEquals(-1L, widgetRate(500, 1, 2000))
        assertEquals(-1L, widgetRate(500, 900, 0))
        assertEquals(0L, widgetRate(500, 500, 2000))
        assertEquals(64L, widgetRate(500, 628, 2000))
        assertFalse(WidgetCapacity(100, 200).known)
        assertEquals(0.75f, WidgetCapacity(100, 25).fraction, 0f)
        assertNull(DockTelemetryMath.computeCpuPercent(CpuTicks(500, 1000), CpuTicks(100, 2000)))
    }

    @Test(expected = CancellationException::class)
    fun optionalMetricsNeverSwallowCancellation() {
        optionalWidgetMetric<Unit> { throw CancellationException() }
    }
}
