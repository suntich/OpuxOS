package io.github.lengsukq.opaldesk.compositor

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs
import io.github.lengsukq.opaldesk.prefs.PerformanceHudPrefs.Metric
import io.github.lengsukq.opaldesk.protocol.CompositorWindow
import io.github.lengsukq.opaldesk.ui.OpalText
import io.github.lengsukq.opaldesk.widgets.DockTelemetryMath
import io.github.lengsukq.opaldesk.widgets.rememberDockTelemetrySnapshot
import io.github.lengsukq.opaldesk.widgets.WidgetFeed
import io.github.lengsukq.opaldesk.widgets.HardwareReading
import io.github.lengsukq.opaldesk.widgets.rememberWidgetReading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/** Opt-in HUD; presented frames and app-layer presentation are separate measurements. */
@Composable
internal fun WindowPerformanceHud(window: CompositorWindow, frames: AtomicLong, ready: Boolean, modifier: Modifier) {
    val apps by PerformanceHudPrefs.enabledApps.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!ready || !lifecycle.isAtLeast(Lifecycle.State.STARTED) ||
        !window.focused || !window.isLive || window.isMinimized || window.pkg !in apps) return
    val configured by PerformanceHudPrefs.metrics.collectAsState()
    val metrics = configured[window.pkg] ?: PerformanceHudPrefs.defaults
    if (metrics.isEmpty()) return
    val telemetry = rememberDockTelemetrySnapshot(enabled = Metric.LOAD in metrics || Metric.POWER in metrics)
    val hardware = if (Metric.FREQUENCY in metrics || Metric.TEMPERATURE in metrics) {
        rememberWidgetReading(WidgetFeed.HARDWARE).hardware
    } else HardwareReading()
    val samplePresented = Metric.PRESENTED in metrics || Metric.HISTORY in metrics
    var fps by remember(window.windowId, window.taskId, window.displayUniqueId, samplePresented) { mutableStateOf<Int?>(null) }
    var history by remember(window.windowId, window.taskId, window.displayUniqueId, Metric.HISTORY in metrics) {
        mutableStateOf<List<Int>>(emptyList())
    }
    LaunchedEffect(window.windowId, window.taskId, window.displayUniqueId, frames, samplePresented, Metric.HISTORY in metrics) {
        if (!samplePresented) return@LaunchedEffect
        var previous = frames.get()
        var time = SystemClock.elapsedRealtime()
        while (true) {
            delay(1000L)
            val now = SystemClock.elapsedRealtime()
            val current = frames.get()
            val sample = ((current - previous).coerceAtLeast(0L) * 1000.0 / (now - time).coerceAtLeast(1L)).roundToInt()
            fps = sample
            if (Metric.HISTORY in metrics) history = (history + sample).takeLast(30)
            previous = current
            time = now
        }
    }
    var layerFps by remember(window.windowId, window.taskId, window.displayUniqueId, window.taskVerified, Metric.LAYER in metrics) {
        mutableStateOf<Float?>(null)
    }
    LaunchedEffect(window.windowId, window.taskId, window.displayUniqueId, window.taskVerified, Metric.LAYER in metrics) {
        if (Metric.LAYER !in metrics || !window.taskVerified) return@LaunchedEffect
        while (true) {
            layerFps = withContext(Dispatchers.IO) { BridgeClient.fetchWindowLayerFps(window.windowId) }
            delay(2000L)
        }
    }
    fun percent(value: Int?) = value?.takeIf { it >= 0 }?.let { "$it%" } ?: "—"
    fun frequency(value: Int?) = value?.let { "$it MHz" } ?: "—"
    fun temperature(value: Float?) = value?.let { "${it.roundToInt()}°" } ?: "—"
    Column(modifier.padding(8.dp).background(Color(0xDC15171C), RoundedCornerShape(8.dp)).padding(9.dp)) {
        if (Metric.PRESENTED in metrics) OpalText("${stringResource(R.string.app_hud_presented_fps)}  ${fps?.toString() ?: "—"}", fontSize = 12.sp,
            color = Color(0xFF85E5AD), fontFamily = FontFamily.Monospace)
        if (Metric.LAYER in metrics) OpalText("${stringResource(R.string.app_hud_layer_fps)}  ${layerFps?.roundToInt()?.toString() ?: "—"}", fontSize = 11.sp,
            color = Color(0xFF85E5AD), fontFamily = FontFamily.Monospace)
        if (Metric.HISTORY in metrics) OpalText("${stringResource(R.string.app_hud_history)}  ${history.minOrNull() ?: "—"}–${history.maxOrNull() ?: "—"}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
        if (Metric.RESOLUTION in metrics) OpalText("${window.contentWidth} × ${window.contentHeight}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
        if (metrics.any { it in setOf(Metric.LOAD, Metric.POWER, Metric.FREQUENCY, Metric.TEMPERATURE) }) {
            OpalText(stringResource(R.string.app_hud_device_metrics), fontSize = 10.sp, color = Color.White)
        }
        if (Metric.LOAD in metrics) {
            OpalText("CPU ${percent(telemetry.cpuPercent)}  GPU ${percent(telemetry.gpuPercent)}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
            OpalText("RAM ${percent(telemetry.ramPercent)}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
        }
        if (Metric.FREQUENCY in metrics) {
            if (hardware.cpuMhz.isEmpty()) OpalText("CPU — MHz", fontSize = 10.sp, color = Color.White)
            hardware.cpuMhz.chunked(4).forEachIndexed { row, group ->
                OpalText(group.mapIndexed { i, mhz -> "C${row * 4 + i}:${mhz ?: "—"}" }.joinToString("  ") + " MHz",
                    fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
            }
            OpalText("GPU ${frequency(hardware.gpuMhz)}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
        }
        if (Metric.TEMPERATURE in metrics) {
            OpalText("CPU ${temperature(hardware.cpuC)}  GPU ${temperature(hardware.gpuC)}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
            OpalText("DDR ${temperature(hardware.ddrC)}  CAM ${temperature(hardware.cameraC)}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
        }
        if (Metric.POWER in metrics) OpalText("${DockTelemetryMath.formatTemp(telemetry.tempCelsius)}  ${DockTelemetryMath.formatWatts(telemetry.powerWatts, telemetry.isCharging)}", fontSize = 10.sp, color = Color.White, fontFamily = FontFamily.Monospace)
    }
}
