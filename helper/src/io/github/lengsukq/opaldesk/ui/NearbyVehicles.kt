package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.ui.packText

import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.plugins.VehicleCandidate
import io.github.lengsukq.opaldesk.plugins.VehicleDiscovery
import kotlinx.coroutines.delay
import io.github.lengsukq.opaldesk.plugins.openVehicleSystemSettings

internal fun projectionPermissions() = buildList {
    if (Build.VERSION.SDK_INT >= 31) {
        add("android.permission.BLUETOOTH_SCAN")
        add("android.permission.BLUETOOTH_CONNECT")
    }
    if (Build.VERSION.SDK_INT >= 33) add("android.permission.NEARBY_WIFI_DEVICES")
    else {
        add("android.permission.ACCESS_COARSE_LOCATION")
        add("android.permission.ACCESS_FINE_LOCATION")
    }
    if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
}.toTypedArray()

@Composable
internal fun NearbyVehicles(installed: Set<Id>, zh: Boolean, choose: (VehicleCandidate) -> Unit) {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var attempt by remember { mutableIntStateOf(0) }
    var dismissed by remember { mutableStateOf(false) }
    val candidates = remember(installed, attempt, lifecycle) { mutableStateMapOf<String, VehicleCandidate>() }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denied = it.isEmpty() || it.values.any { granted -> !granted }
        if (denied) OpalLogStore.w("Projection", "nearby_permission_denied") else attempt++
    }
    if (installed.isEmpty() || lifecycle != Lifecycle.State.RESUMED) return
    val granted = projectionPermissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var scanning by remember(attempt, installed, lifecycle) { mutableStateOf(true) }
    if (granted && scanning && !dismissed) {
        DisposableEffect(installed, attempt) {
            val discovery = VehicleDiscovery(context, installed) {
                val key = it.plugin.value + it.address
                if (key in candidates || candidates.size < 16) candidates[key] = it
            }
            discovery.start()
            onDispose {
                discovery.close()
                OpalLogStore.i("Projection", "nearby stop candidates=${candidates.size}")
            }
        }
        LaunchedEffect(installed, attempt) {
            delay(20000)
            scanning = false
        }
    }
    if (denied && !granted) OpalText(if (zh) "请在系统设置中允许附近设备和本地网络权限。" else "Allow nearby devices and local network access in Settings.")
    if (granted && scanning && !dismissed) {
        OpalText(if (zh) "正在查找附近车机，请打开车机互联配对页…" else "Searching nearby. Open the receiver pairing screen…")
    } else {
        OpalButton(packText("ui.nearby_vehicles.find_nearby_receivers.32d58db6", "Find nearby receivers", "查找附近车机", zh), {
            dismissed = false
            if (granted) attempt++ else permission.launch(projectionPermissions())
        }, compact = true)
    }
    if (dismissed || !granted || candidates.isEmpty()) return
    OpalPortalDialog(modalKey = "nearby-vehicles", onDismissRequest = { dismissed = true }) {
        Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor).padding(20.dp), contentAlignment = Alignment.Center) {
            NearbyReceiverChoices(candidates.values.toList(), zh, { dismissed = true }) { peer ->
                dismissed = true
                choose(peer)
            }
        }
    }
}

@Composable
internal fun NearbyReceiverChoices(
    candidates: List<VehicleCandidate>, zh: Boolean, dismiss: () -> Unit, choose: (VehicleCandidate) -> Unit
) {
    val context = LocalContext.current
    var settingsFailed by remember { mutableStateOf(false) }
    MacGlassSectionCard(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OpalText(packText("ui.nearby_vehicles.possible_receivers_nearby.8af11235", "Possible receivers nearby", "发现可能的车机", zh),
                fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            OpalText(if (zh) "请驻车后核对车机名称和地址尾号。蓝牙音响也可能出现在这里，连接时仍需验证车机身份。"
                else "While parked, check the name and address suffix. Speakers can also appear. Identity is checked during connection.",
                color = OpalPalette.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
            if (settingsFailed) {
                OpalText(if (zh) "请手动打开系统蓝牙设置进行配对。" else "Open Android Bluetooth settings manually to pair.",
                    color = OpalPalette.AccentDanger, fontSize = 13.sp)
            }
            candidates.forEach { peer ->
                key(peer.plugin, peer.address) {
                    val title = if (peer.plugin == Id.CARPLAY) "CarPlay" else "ICCOA CarLink"
                    val action = if (peer.needsBond) {
                        if (zh) "去系统配对" else "Pair in settings"
                    } else if (zh) "连接" else "Connect"
                    Column(Modifier.fillMaxWidth().workspaceGlass().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        OpalText(title + " · " + peer.address.takeLast(5), color = OpalPalette.TextSecondary, fontSize = 12.sp)
                        OpalText(peer.label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        WorkspaceAction(action, {
                            if (peer.needsBond) {
                                settingsFailed = !openVehicleSystemSettings(context, Settings.ACTION_BLUETOOTH_SETTINGS)
                            } else choose(peer)
                        }, Modifier.fillMaxWidth(), primary = !peer.needsBond)
                    }
                }
            }
            WorkspaceAction(packText("ui.nearby_vehicles.dismiss.8c06992b", "Dismiss", "暂不连接", zh), dismiss,
                Modifier.fillMaxWidth())
        }
    }
}
