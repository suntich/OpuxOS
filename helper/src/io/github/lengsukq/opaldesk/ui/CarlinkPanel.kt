package io.github.lengsukq.opaldesk.ui

import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionConnectionService as Connection
import io.github.lengsukq.opaldesk.plugins.ProjectionStatus
import io.github.lengsukq.opaldesk.plugins.openVehicleSystemSettings

@Composable
internal fun CarlinkPanel(version: Long, zh: Boolean) {
    val status by Connection.status.collectAsState()
    if (status.active && status.id != Id.ICCOA) {
        CarlinkHint(if (zh) "请先断开当前车机连接。" else "Disconnect the current vehicle session first.")
        return
    }
    val session = status.takeIf { it.id == Id.ICCOA } ?: ProjectionStatus()
    val accent = when (session.state) {
        State.STREAMING -> OpalPalette.AccentEmerald
        State.FAILED -> OpalPalette.AccentDanger
        else -> OpalPalette.AccentBlue
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ReceiverGlyph(accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                OpalText(carlinkStep(session, zh), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                CarlinkHint(if (zh) "手机投向车机 · 请驻车操作" else "Phone to receiver · Set up while parked")
            }
        }
        if (!session.active) {
            CarlinkStart(version, session, zh)
            return@Column
        }
        if (session.state == State.PAIRING) CarlinkPair(zh)
        val stopLabel = when (session.state) {
            State.SCANNING -> if (zh) "停止查找" else "Stop search"
            State.STREAMING, State.PAUSED -> if (zh) "断开连接" else "Disconnect"
            else -> if (zh) "取消连接" else "Cancel"
        }
        WorkspaceAction(stopLabel, { Connection.stop() }, Modifier.fillMaxWidth())
        if (session.state == State.SCANNING) CarlinkReceivers(session.devices, zh)
    }
}

@Composable
private fun CarlinkStart(version: Long, session: ProjectionStatus, zh: Boolean) {
    val context = LocalContext.current
    val failed = session.state == State.FAILED
    val failedUsb = session.wired || session.detail.startsWith("usb_")
    var wired by rememberSaveable(version, session.detail) { mutableStateOf(failedUsb) }
    var denied by remember { mutableStateOf(false) }
    var settingsFailed by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denied = it.isEmpty() || it.values.any { granted -> !granted }
        if (!denied) Connection.start(context, Id.ICCOA, version, false)
    }
    OpalSegmentedRow(listOf(if (zh) "无线" else "Wireless", "USB"), if (wired) 1 else 0,
        onSelect = { wired = it == 1; denied = false; settingsFailed = false })
    if (denied || (failed && failedUsb == wired)) {
        OpalText(carlinkFailure(if (denied) "permission" else session.detail, zh),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = OpalPalette.AccentDanger, fontSize = 13.sp, lineHeight = 19.sp)
    } else if (wired) {
        CarlinkHint(if (zh) "开启车机有线 CarLink，用数据线连接互联口。手机识别到 USB 配件后再继续。"
            else "Enable wired CarLink and connect the projection port with a data cable. Wait for Android to detect the USB accessory.")
    } else {
        CarlinkHint(if (zh) "在车机打开 ICCOA CarLink 配对页，开启手机蓝牙和 Wi-Fi。连接时请允许手机加入车机网络。"
            else "Open ICCOA CarLink pairing on your receiver. Enable Bluetooth and Wi-Fi on the phone and accept the network request.")
    }
    val action = if (wired) {
        if (zh) "连接 USB 配件" else "Connect USB accessory"
    } else if (zh) "查找车机" else "Find a receiver"
    WorkspaceAction(action, {
        if (wired) Connection.start(context, Id.ICCOA, version, true)
        else permission.launch(projectionPermissions())
    }, Modifier.fillMaxWidth(), primary = true)
    if (!wired && (denied || session.detail == "permission")) {
        WorkspaceAction(if (zh) "应用权限设置" else "App permissions", {
            settingsFailed = !openVehicleSystemSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null))
        }, Modifier.fillMaxWidth())
        if (settingsFailed) CarlinkHint(if (zh) "请手动打开系统设置。" else "Open Android settings manually.")
    }
}

@Composable
private fun CarlinkPair(zh: Boolean) {
    // Do not keep a pairing code across attempts, state changes or process restoration.
    var pin by remember { mutableStateOf("") }
    OpalTextInput(pin, { pin = it.filter { c -> c in '0'..'9' }.take(6) },
        if (zh) "六位验证码" else "Six-digit code", Modifier.fillMaxWidth(), password = true)
    WorkspaceAction(if (zh) "配对" else "Pair", { Connection.pair(pin); pin = "" }, Modifier.fillMaxWidth(),
        primary = true, enabled = pin.length == 6)
}

@Composable
private fun CarlinkReceivers(devices: Map<String, String>, zh: Boolean) {
    val cache = remember { mutableMapOf<String, Boolean>() }
    var revision by remember { mutableIntStateOf(0) }
    val known = remember(devices, revision) {
        devices.keys.associateWith { id -> cache.getOrPut(id) { Connection.remembered(id) } }
    }
    val (preferred, other) = remember(devices, known) { carlinkCandidates(devices) { known[it] == true } }
    val forget: (String) -> Unit = { id ->
        Connection.forget(id)
        cache[id] = Connection.remembered(id)
        revision++
    }
    if (preferred.isEmpty()) {
        CarlinkHint(if (zh) "暂未发现广播 ICCOA 服务的车机。请打开车机配对页；只广播名称的车机可在其他蓝牙设备中查找。"
            else "No ICCOA service seen yet. Open receiver pairing. Name-only receivers may appear under other Bluetooth devices.")
    } else {
        CarlinkHint(if (zh) "请核对名称与地址尾号。ICCOA 标记只是服务提示，不代表已验证身份。"
            else "Check the name and address suffix. An ICCOA service hint does not verify identity.")
        ReceiverList(preferred, known, forget, zh)
    }
    if (other.isEmpty()) return
    var showOthers by remember { mutableStateOf(false) }
    val toggle = if (showOthers) {
        if (zh) "收起其他蓝牙设备" else "Hide other Bluetooth devices"
    } else if (zh) "其他蓝牙设备" else "Other Bluetooth devices"
    WorkspaceAction(toggle + " · " + other.size, { showOthers = !showOthers }, Modifier.fillMaxWidth())
    if (showOthers) {
        CarlinkHint(if (zh) "这里也包含耳机、音响等非车机设备。只选择确认属于自己车机的设备。"
            else "Headphones and speakers can also appear here. Only select your own receiver.")
        ReceiverList(other, known, forget, zh)
    }
}

private const val RECEIVER_PAGE_SIZE = 5

@Composable
private fun ReceiverList(
    entries: List<Map.Entry<String, String>>, known: Map<String, Boolean>,
    forget: (String) -> Unit, zh: Boolean
) {
    var limit by remember { mutableIntStateOf(RECEIVER_PAGE_SIZE) }
    entries.take(limit).forEach { (id, label) ->
        key(id) {
            val paired = known[id] == true
            var confirm by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().workspaceGlass(OpalShapes.control).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val clean = label.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                OpalText(clean, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                if (paired) CarlinkHint(if (zh) "已保存配对" else "Saved pairing")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceAction(if (zh) "连接" else "Connect", { Connection.select(id) },
                        Modifier.weight(1f), primary = true)
                    if (paired) {
                        val title = if (confirm) {
                            if (zh) "确认忘记配对" else "Confirm forget"
                        } else if (zh) "忘记配对" else "Forget"
                        WorkspaceAction(title, { if (confirm) forget(id) else confirm = true },
                            Modifier.weight(1f), danger = confirm)
                    }
                }
            }
        }
    }
    if (entries.size > limit) {
        WorkspaceAction(if (zh) "显示更多" else "Show more", { limit += RECEIVER_PAGE_SIZE }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun CarlinkHint(text: String) {
    OpalText(text, fontSize = 13.sp, lineHeight = 19.sp, color = OpalPalette.TextSecondary)
}

@Composable
private fun ReceiverGlyph(accent: Color) {
    Canvas(Modifier.size(46.dp).workspaceGlass(OpalShapes.compact, selected = true)) {
        val u = size.minDimension / 46f
        val ink = Stroke(1.8f * u, cap = StrokeCap.Round)
        fun point(x: Int, y: Int) = Offset(x * u, y * u)
        drawArc(accent, 225f, 90f, false, point(12, 7), Size(22 * u, 22 * u), style = ink)
        drawArc(accent, 225f, 90f, false, point(17, 12), Size(12 * u, 12 * u), style = ink)
        drawPath(Path().apply {
            moveTo(12 * u, 25 * u)
            lineTo(15 * u, 19 * u)
            quadraticTo(16 * u, 17 * u, 19 * u, 17 * u)
            lineTo(27 * u, 17 * u)
            quadraticTo(30 * u, 17 * u, 31 * u, 19 * u)
            lineTo(34 * u, 25 * u)
        }, accent, style = ink)
        drawRoundRect(accent, point(10, 24), Size(26 * u, 10 * u), CornerRadius(4 * u), style = ink)
        for (x in listOf(16, 30)) {
            drawCircle(accent, 1.65f * u, point(x, 29))
            drawLine(accent, point(x, 34), point(x, 37), 3 * u, StrokeCap.Round)
        }
    }
}
