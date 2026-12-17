package io.github.lengsukq.opaldesk.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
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

@Composable
internal fun AirPlayPanel(version: Long, zh: Boolean) {
    val status by Connection.status.collectAsState()
    if (status.active && status.id != Id.AIRPLAY) {
        AirPlayHint(if (zh) "请先断开当前外部投屏连接。" else "Disconnect the current external projection session first.")
        return
    }
    val session = status.takeIf { it.id == Id.AIRPLAY } ?: ProjectionStatus()
    val accent = when (session.state) {
        State.STREAMING -> OpalPalette.AccentEmerald
        State.FAILED -> OpalPalette.AccentDanger
        else -> OpalPalette.AccentBlue
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AirPlayGlyph(accent)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                OpalText(airPlayStep(session, zh), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                AirPlayHint(if (zh) "局域网 AirPlay / 乐播兼容无线投屏" else "LAN AirPlay / HappyCast wireless display")
            }
        }
        if (!session.active) {
            AirPlayStart(version, session, zh)
            return@Column
        }
        if (session.state == State.PAIRING) AirPlayPair(session.detail, zh)
        val stopLabel = when (session.state) {
            State.SCANNING -> if (zh) "停止扫描" else "Stop scan"
            State.STREAMING, State.PAUSED -> if (zh) "断开投屏" else "Disconnect"
            else -> if (zh) "取消连接" else "Cancel"
        }
        WorkspaceAction(stopLabel, { Connection.stop() }, Modifier.fillMaxWidth())
        if (session.state == State.SCANNING) AirPlayReceivers(session.devices, zh)
    }
}

@Composable
private fun AirPlayStart(version: Long, session: ProjectionStatus, zh: Boolean) {
    val context = LocalContext.current
    var denied by remember(version) { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) Connection.start(context, Id.AIRPLAY, version, false)
    }
    if (denied) {
        AirPlayHint(if (zh) "请在系统设置中允许本地网络访问后重试。" else "Allow local network access in system settings, then retry.")
    } else if (session.state == State.FAILED) {
        OpalText(airPlayFailure(session.detail, zh),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = OpalPalette.AccentDanger, fontSize = 13.sp, lineHeight = 19.sp)
    } else {
        AirPlayHint(if (zh) "确认手机与 Apple TV、Mac 或支持 AirPlay / 乐播的电视在同一局域网，点击下方按钮自动扫描。也可在下方插件设置中填写手动 IP。"
            else "Ensure this phone and your Apple TV, Mac or AirPlay receiver are on the same LAN, then scan below. You can also set a manual IP in plugin settings.")
    }
    WorkspaceAction(
        if (zh) "扫描局域网 AirPlay 设备" else "Scan LAN AirPlay receivers",
        {
            if (Build.VERSION.SDK_INT >= 37) permission.launch("android.permission.ACCESS_LOCAL_NETWORK")
            else Connection.start(context, Id.AIRPLAY, version, false)
        },
        Modifier.fillMaxWidth(),
        primary = true,
    )
}

@Composable
private fun AirPlayPair(detail: String, zh: Boolean) {
    var pin by remember { mutableStateOf("") }
    val hint = if (detail.isNotBlank() && !detail.startsWith("trust:")) {
        if (zh) "请输入「$detail」屏幕上显示的 4–8 位配对 PIN 码。" else "Enter the 4–8 digit PIN shown on $detail."
    } else {
        if (zh) "请输入接收端屏幕上显示的 4–8 位配对 PIN 码。" else "Enter the 4–8 digit PIN shown on the receiver."
    }
    AirPlayHint(hint)
    OpalTextInput(pin, { pin = it.filter { c -> c in '0'..'9' }.take(8) },
        if (zh) "屏幕 PIN 码" else "On-screen PIN", Modifier.fillMaxWidth(), password = true)
    WorkspaceAction(if (zh) "提交配对" else "Pair", { Connection.pair(pin); pin = "" },
        Modifier.fillMaxWidth(), primary = true, enabled = pin.length in 4..8)
}

@Composable
private fun AirPlayReceivers(devices: Map<String, String>, zh: Boolean) {
    val cache = remember { mutableMapOf<String, Boolean>() }
    var revision by remember { mutableIntStateOf(0) }
    val known = remember(devices, revision) {
        devices.keys.associateWith { id -> cache.getOrPut(id) { Connection.remembered(id) } }
    }
    val forget: (String) -> Unit = { id ->
        Connection.forget(id)
        cache[id] = Connection.remembered(id)
        revision++
    }
    if (devices.isEmpty()) {
        AirPlayHint(if (zh) "正在通过 mDNS 扫描 _airplay._tcp 与兼容服务… 如路由器隔离组播，可在下方设置填写「手动接收端地址」。"
            else "Scanning mDNS for _airplay._tcp and compatible services… If multicast is isolated, enter a manual receiver address in settings below.")
        return
    }
    val ordered = remember(devices, known) {
        devices.entries.sortedWith(compareByDescending<Map.Entry<String, String>> { known[it.key] == true }.thenBy { it.value.lowercase() })
    }
    ordered.forEach { (id, label) ->
        key(id) {
            val paired = known[id] == true
            var confirm by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().workspaceGlass(OpalShapes.control).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val clean = label.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                OpalText(clean, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                if (paired) AirPlayHint(if (zh) "已保存 HAP Ed25519 配对凭证" else "Saved HAP Ed25519 pairing")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceAction(if (zh) "投屏" else "Mirror", { Connection.select(id) },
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
}

internal fun airPlayStep(session: ProjectionStatus, zh: Boolean): String = when (session.state) {
    State.SCANNING -> if (zh) "正在搜索 AirPlay 接收端" else "Searching for AirPlay receivers"
    State.JOINING -> if (zh) "正在探测接收端能力" else "Probing receiver capabilities"
    State.PAIRING -> if (zh) "等待输入配对 PIN 码" else "Waiting for pairing PIN"
    State.AUTHENTICATING -> if (zh) "正在验证 AirPlay 身份" else "Authenticating with receiver"
    State.NEGOTIATING -> if (zh) "正在协商视频与音频流" else "Negotiating video & audio stream"
    State.STREAMING -> if (zh) "AirPlay 桌面投屏中" else "AirPlay mirroring active"
    State.PAUSED -> if (zh) "AirPlay 投屏已暂停" else "AirPlay mirroring paused"
    State.FAILED -> if (zh) "AirPlay 连接失败" else "AirPlay connection failed"
    State.CLOSED -> if (zh) "AirPlay 无线投屏" else "AirPlay wireless display"
}

internal fun airPlayFailure(code: String, zh: Boolean): String =
    projectionLinkFailureMessage(code, zh) ?: when (code) {
        "plugin_api" -> if (zh) "AirPlay 插件版本与宿主不兼容，请更新插件。" else "AirPlay plugin API is incompatible with this host."
        "plugin_or_device" -> if (zh) "无法加载 AirPlay 插件，请重试或重新安装插件。" else "Could not load the AirPlay plugin. Retry or reinstall."
        "foreground", "permission" -> if (zh) "系统拒绝了前台投屏服务，请检查通知权限。" else "Android blocked the foreground projection service."
        "network_lost" -> if (zh) "局域网连接已中断。" else "LAN connection was lost."
        else -> if (zh) "AirPlay 连接中断（$code）。" else "AirPlay session ended ($code)."
    }

@Composable
private fun AirPlayHint(text: String) {
    OpalText(text, fontSize = 13.sp, lineHeight = 19.sp, color = OpalPalette.TextSecondary)
}

@Composable
private fun AirPlayGlyph(accent: Color) {
    Canvas(Modifier.size(46.dp).workspaceGlass(OpalShapes.compact, selected = true)) {
        val u = size.minDimension / 46f
        val ink = Stroke(2.0f * u, cap = StrokeCap.Round)
        drawRoundRect(accent, Offset(9 * u, 11 * u), Size(28 * u, 19 * u), CornerRadius(3.5f * u), style = ink)
        drawPath(Path().apply {
            moveTo(23 * u, 25 * u)
            lineTo(15.5f * u, 36 * u)
            lineTo(30.5f * u, 36 * u)
            close()
        }, accent)
    }
}
