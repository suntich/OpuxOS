package io.github.lengsukq.opaldesk.ui

import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.external.ExternalInputRescue
import io.github.lengsukq.opaldesk.external.ExternalTrackpadBridge
import io.github.lengsukq.opaldesk.external.MonitorSide
import io.github.lengsukq.opaldesk.external.MouseCrossingController
import io.github.lengsukq.opaldesk.input.BetaPeripheralLockClient
import io.github.lengsukq.opaldesk.ui.packStringResource as stringResource

/** Shared by the host display panel and in-desktop mouse settings. */
@Composable
internal fun MouseCrossingSettings(precision: Boolean) {
    val ext by ExternalTrackpadBridge.sessionFlow.collectAsState()
    val rescue by ExternalInputRescue.session.collectAsState()
    val binding by BetaPeripheralLockClient.state.collectAsState()
    val state by MouseCrossingController.state.collectAsState()
    val unavailable = when {
        !ext.isPhysicalActive || ext.isWirelessDisplay || ext.isRemoteCastDisplay -> R.string.mouse_cross_wired
        precision || binding.global || binding.pending || rescue != null -> R.string.mouse_cross_manual
        else -> null
    }
    val devices = if (unavailable == null) rememberMice() else emptyList()
    val message = unavailable ?: when {
        devices.isEmpty() -> R.string.mouse_cross_empty
        state.failed -> R.string.mouse_cross_failed
        else -> R.string.mouse_cross_hint
    }
    val context = LocalContext.current
    OpalGlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp, contentPadding = PaddingValues(12.dp)) {
        OpalText(stringResource(R.string.mouse_cross_title), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        OpalText(stringResource(message), fontSize = 11.sp,
            color = if (message == R.string.mouse_cross_failed) OpalPalette.AccentAmber else OpalPalette.TextSecondary)
        devices.forEach { device ->
            val selected = state.selectedId == device.id
            val detail = when {
                !selected -> ""
                state.displayId == null -> stringResource(R.string.mouse_cross_checking)
                else -> stringResource(R.string.mouse_cross_active, stringResource(
                    if (state.displayId == 0) R.string.mouse_cross_host else R.string.mouse_cross_external))
            }
            OpalSwitchRow(
                title = stringResource(R.string.mouse_cross_device, device.name, device.id),
                subtitle = detail, checked = selected,
                onCheckedChange = {
                    if (it) MouseCrossingController.select(context, device) else MouseCrossingController.stop()
                },
            )
        }
        if (devices.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            OpalText(stringResource(R.string.mouse_cross_side), fontSize = 12.sp, color = OpalPalette.TextSecondary)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                DisplayPairPreview(state.side, state.displayId)
                OpalSegmentedRow(
                    options = listOf(stringResource(R.string.mouse_cross_left), stringResource(R.string.mouse_cross_right),
                        stringResource(R.string.mouse_cross_above), stringResource(R.string.mouse_cross_below)),
                    selectedIndex = state.side.ordinal,
                    onSelect = { MouseCrossingController.setSide(MonitorSide.entries[it]) },
                )
            }
        }
    }
}

@Composable
private fun rememberMice(): List<InputDevice> {
    val context = LocalContext.current
    var devices by remember { mutableStateOf(emptyList<InputDevice>()) }
    DisposableEffect(context) {
        val manager = context.getSystemService(InputManager::class.java)
        fun refresh() {
            val connected = manager?.let { m -> m.inputDeviceIds.toList().mapNotNull { m.getInputDevice(it) } }.orEmpty()
            devices = connected.filter { mouse ->
                MouseCrossingController.eligible(mouse) && connected.count { it.descriptor == mouse.descriptor } == 1
            }
        }
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = refresh()
            override fun onInputDeviceChanged(deviceId: Int) = refresh()
            override fun onInputDeviceRemoved(deviceId: Int) = refresh()
        }
        manager?.registerInputDeviceListener(listener, null)
        refresh()
        onDispose { manager?.unregisterInputDeviceListener(listener) }
    }
    return devices
}

@Composable
private fun DisplayPairPreview(side: MonitorSide, active: Int?) {
    val horizontal = side == MonitorSide.LEFT || side == MonitorSide.RIGHT
    val hostFirst = side == MonitorSide.RIGHT || side == MonitorSide.BELOW
    @Composable
    fun Panel(host: Boolean) {
        val highlight = active != null && (active == 0) == host
        val ink = if (highlight) OpalPalette.AccentBlue else OpalPalette.TextSecondary
        val shape = RoundedCornerShape(9.dp)
        Box(Modifier.widthIn(min = 78.dp).heightIn(min = 34.dp).background(ink.copy(alpha = .1f), shape)
            .border(1.dp, if (highlight) ink else OpalPalette.BorderHairline, shape)) {
            OpalText(stringResource(if (host) R.string.mouse_cross_host else R.string.mouse_cross_external),
                color = ink, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 9.dp, vertical = 4.dp))
            val edge = when (side.facing(host)) {
                MonitorSide.LEFT -> Alignment.CenterStart
                MonitorSide.RIGHT -> Alignment.CenterEnd
                MonitorSide.ABOVE -> Alignment.TopCenter
                MonitorSide.BELOW -> Alignment.BottomCenter
            }
            val line = if (horizontal) Modifier.size(3.dp, 16.dp) else Modifier.size(36.dp, 3.dp)
            Box(Modifier.align(edge).then(line).background(OpalPalette.AccentEmerald, RoundedCornerShape(2.dp)))
        }
    }
    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        if (horizontal) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Panel(hostFirst)
            Panel(!hostFirst)
        } else Column(verticalArrangement = Arrangement.spacedBy(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Panel(hostFirst)
            Panel(!hostFirst)
        }
    }
}
