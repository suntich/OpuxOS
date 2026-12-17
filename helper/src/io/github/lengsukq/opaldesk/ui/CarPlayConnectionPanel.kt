package io.github.lengsukq.opaldesk.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService as Connection
import io.github.lengsukq.opaldesk.plugins.ProjectionStatus
import io.github.lengsukq.opaldesk.plugins.openVehicleSystemSettings

@Composable
internal fun CarPlayConnectionPanel(version: Long, zh: Boolean) {
    val status by Connection.status.collectAsState()
    if (status.active && status.id != Id.CARPLAY) {
        CarPlayHint(if (zh) "请先断开当前车机连接。" else "Disconnect the current vehicle session first.")
        return
    }
    val session = status.takeIf { it.id == Id.CARPLAY } ?: ProjectionStatus()
    val context = LocalContext.current
    var settingsFailed by remember { mutableStateOf(false) }
    var wired by rememberSaveable(version) { mutableStateOf(session.wired) }
    LaunchedEffect(session.id, session.state, session.wired) {
        if (session.id == Id.CARPLAY && session.active) wired = session.wired
    }
    val bluetoothSettings: () -> Unit = {
        settingsFailed = !openVehicleSystemSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS)
    }
    val accent = when (session.state) {
        State.FAILED -> OpalPalette.AccentDanger
        State.STREAMING -> OpalPalette.AccentEmerald
        else -> OpalPalette.AccentBlue
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CarPlayGlyph(accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                OpalText(carPlayStep(session, zh), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                CarPlayHint(if (zh) "手机投向车机 · 请驻车操作" else "Phone to receiver · Set up while parked")
            }
        }
        when {
            !session.active -> CarPlayStart(version, session, zh, bluetoothSettings, wired) {
                wired = it
                settingsFailed = false
            }
            session.state == State.SCANNING -> {
                OpalButton(if (zh) "停止查找" else "Stop search", { Connection.stop() }, actionSize, filled = false)
                CarPlayReceivers(session.devices, zh, bluetoothSettings)
            }
            else -> {
                if (session.state == State.PAIRING) key(session.detail) { CarPlayPair(session.detail, zh) }
                if (session.state == State.JOINING && session.detail == "RFCOMM") {
                    CarPlayHint(if (zh) "若需车机主动连接，请在车机的无线 CarPlay 列表中选择这台手机。"
                        else "If the receiver initiates the connection, select this phone on its wireless CarPlay screen.")
                }
                OpalButton(if (session.state == State.STREAMING || session.state == State.PAUSED) {
                    if (zh) "断开连接" else "Disconnect"
                } else if (zh) "取消连接" else "Cancel", { Connection.stop() }, actionSize, filled = false)
            }
        }
        if (settingsFailed) CarPlayHint(if (zh) "请手动打开系统蓝牙设置。" else "Open Bluetooth settings manually.")
    }
}

private val actionSize = Modifier.fillMaxWidth().heightIn(min = 46.dp)

@Composable
private fun CarPlayStart(
    version: Long, status: ProjectionStatus, zh: Boolean, bluetoothSettings: () -> Unit,
    wired: Boolean, onMethod: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var requestedUsb by rememberSaveable(version) { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denied = it.isEmpty() || it.values.any { granted -> !granted }
        if (!denied) Connection.start(context, Id.CARPLAY, version, requestedUsb)
    }
    if (denied || (status.state == State.FAILED && status.wired == wired)) {
        val reason = if (denied) {
            if (zh) "请在系统设置中允许所需的附近设备或本地网络权限。" else "Allow the requested nearby device or local network permission."
        } else carPlayFailure(status.detail, zh)
        OpalText(reason, color = OpalPalette.AccentDanger, fontSize = 13.sp, lineHeight = 19.sp)
    }
    OpalSegmentedRow(listOf(if (zh) "无线" else "Wireless", if (zh) "USB 网络" else "USB network"),
        if (wired) 1 else 0, onSelect = { onMethod(it == 1); denied = false })
    if (wired) {
        CarPlayHint(if (zh) "需先由系统建立 USB 数据网络，且车机提供 AirPlay 服务。仅插入普通 CarPlay 接口或转接盒不等于已联网。"
            else "Requires an Android USB data network and an AirPlay service. A standard CarPlay port or adapter alone is not enough.")
    } else {
        CarPlayHint(if (zh) "在车机打开无线 CarPlay 配对页，开启手机蓝牙和 Wi-Fi。先在系统蓝牙中配对，再查找车机。"
            else "Open wireless CarPlay pairing on the receiver. Enable Bluetooth and Wi-Fi on the phone, then pair in Android settings before searching.")
    }
    val label = if (wired) {
        if (zh) "连接 USB 网络" else "Connect via USB network"
    } else if (zh) "查找车机" else "Find a receiver"
    OpalButton(label, {
        requestedUsb = wired
        if (!wired) permission.launch(projectionPermissions())
        else if (Build.VERSION.SDK_INT >= 37) permission.launch(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"))
        else Connection.start(context, Id.CARPLAY, version, true)
    }, actionSize)
    if (!wired) OpalButton(if (zh) "系统蓝牙配对" else "Bluetooth settings", bluetoothSettings, actionSize, filled = false)
}

@Composable
private fun CarPlayReceivers(devices: Map<String, String>, zh: Boolean, bluetoothSettings: () -> Unit) {
    val context = LocalContext.current
    val usb = devices.isNotEmpty() && devices.keys.all { it.startsWith("usb/") }
    if (!usb) {
        CarPlayHint(if (zh) "已配对的音响也可能出现。请核对车机名称及地址尾号，蓝牙配对不代表支持 CarPlay。"
            else "Paired speakers may also appear. Check the receiver name and address suffix. Pairing alone does not mean CarPlay is supported.")
        OpalButton(if (zh) "系统蓝牙配对" else "Bluetooth settings", bluetoothSettings, actionSize, filled = false)
    }
    val ordered = remember(devices) { devices.entries.sortedByDescending { Connection.remembered(it.key) } }
    var limit by remember { mutableIntStateOf(5) }
    ordered.take(limit).forEach { (device, label) ->
        key(device) {
            var known by remember { mutableStateOf(Connection.remembered(device)) }
            var confirm by remember { mutableStateOf(false) }
            // Keep the address suffix visible even when the Bluetooth name is long.
            val displayName = label.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            OpalGlassCard(Modifier.fillMaxWidth(), OpalShapes.controlRadius, contentPadding = PaddingValues(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            OpalText(displayName, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            if (known) CarPlayHint(if (zh) "已保存配对" else "Saved pairing")
                        }
                        if (!confirm) OpalButton(if (zh) "连接" else "Connect", {
                            if (!usb && needsBluetoothPairing(context, device)) bluetoothSettings()
                            else Connection.select(device)
                        }, Modifier.heightIn(min = 44.dp), compact = true, filled = known || usb)
                    }
                    if (confirm) {
                        CarPlayHint(if (zh) "下次连接需要重新验证车机。" else "The receiver must be verified again next time.")
                        OpalButton(if (zh) "确认忘记配对" else "Confirm forget", {
                            Connection.forget(device)
                            known = Connection.remembered(device)
                            confirm = false
                        }, actionSize, accent = OpalPalette.AccentDanger)
                        OpalButton(if (zh) "取消" else "Cancel", { confirm = false }, actionSize, filled = false)
                    } else if (known) {
                        OpalButton(if (zh) "忘记配对" else "Forget", { confirm = true }, actionSize, filled = false)
                    }
                }
            }
        }
    }
    if (ordered.size > limit) {
        OpalButton(if (zh) "显示更多设备" else "Show more devices", { limit += 5 }, actionSize, filled = false)
    }
}

// A UI hint only. The plugin re-checks the bond and remote socket before authentication.
@SuppressLint("MissingPermission")
private fun needsBluetoothPairing(context: Context, address: String): Boolean = runCatching {
    context.getSystemService(BluetoothManager::class.java).adapter
        .getRemoteDevice(address).bondState != BluetoothDevice.BOND_BONDED
}.getOrDefault(false)

@Composable
private fun CarPlayPair(detail: String, zh: Boolean) {
    if (detail.startsWith("trust:")) {
        val trust = carPlayTrust(detail)
        if (trust == null) {
            CarPlayHint(if (zh) "车机身份信息不完整，请取消连接后重试。" else "Incomplete receiver identity. Cancel and retry.")
            return
        }
        var accepted by remember { mutableStateOf(false) }
        if (trust.label.isNotBlank()) OpalText(trust.label, fontWeight = FontWeight.SemiBold)
        CarPlayHint(if (zh) "已验证车机持有证书私钥，但未验证厂商证书链。仅在驻车且确认是自己的车机时继续；无法确认请取消连接。"
            else "The receiver proved possession of its key, but the manufacturer chain is unverified. Continue only while parked and sure this is your receiver. Cancel if unsure.")
        OpalGlassCard(Modifier.fillMaxWidth(), OpalShapes.compactRadius, contentPadding = PaddingValues(12.dp)) {
            CarPlayHint(if (zh) "证书指纹 · SHA-256" else "Certificate · SHA-256")
            OpalText(trust.fingerprint.chunked(16).joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        }
        OpalButton(if (zh) "确认首次信任" else "Confirm first-use trust", {
            if (Connection.status.value.detail == detail) {
                accepted = true
                Connection.pair(detail)
            }
        }, actionSize, enabled = !accepted)
    } else {
        var pin by remember { mutableStateOf("") }
        CarPlayHint(if (zh) "请输入车机显示的 4 至 16 位数字。" else "Enter the 4–16 digits shown on the receiver.")
        OpalTextInput(pin, { pin = it.filter { ch -> ch in '0'..'9' }.take(16) }, "PIN", Modifier.fillMaxWidth(), password = true)
        OpalButton(if (zh) "配对" else "Pair", { Connection.pair(pin); pin = "" }, actionSize, enabled = pin.length in 4..16)
    }
}

@Composable
private fun CarPlayHint(text: String) {
    OpalText(text, color = OpalPalette.TextSecondary, fontSize = 12.5.sp, lineHeight = 18.sp)
}

@Composable
private fun CarPlayGlyph(accent: Color) {
    val gradient = Brush.linearGradient(listOf(accent.copy(alpha = .18f), OpalPalette.AccentCyan.copy(alpha = .06f)))
    Canvas(Modifier.size(48.dp).clip(OpalShapes.compact).background(gradient).padding(9.dp)) {
        val unit = size.minDimension / 30f
        val pen = Stroke(width = 1.8f * unit, cap = StrokeCap.Round)
        drawRoundRect(accent, Offset(2f, 5f) * unit, Size(26f, 19f) * unit,
            CornerRadius(4f * unit), style = pen)
        drawLine(accent, Offset(11f, 20f) * unit, Offset(19f, 20f) * unit, pen.width, StrokeCap.Round)
        drawArc(accent, 225f, 90f, false, Offset(7f, 10f) * unit, Size(16f, 16f) * unit, style = pen)
        drawArc(accent, 225f, 90f, false, Offset(11f, 14f) * unit, Size(8f, 8f) * unit, style = pen)
    }
}
