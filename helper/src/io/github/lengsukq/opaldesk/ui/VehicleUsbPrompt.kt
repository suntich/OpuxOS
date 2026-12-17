package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.ui.packText

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import io.github.lengsukq.opaldesk.plugins.VehicleUsb
import io.github.lengsukq.opaldesk.plugins.vehicleUsb
import kotlinx.coroutines.*

@Composable
internal fun VehicleUsbPrompt(versions: Map<Id, Long>, enabled: Boolean, zh: Boolean, connect: (Id) -> Unit): Boolean {
    val context = LocalContext.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var snapshot by remember { mutableStateOf<VehicleUsb?>(null) }
    var handled by remember { mutableStateOf<Id?>(null) }
    var denied by remember { mutableStateOf(false) }
    val resumed = lifecycle == Lifecycle.State.RESUMED
    // Accessory attachment is delivered to the Activity. Also cover cables already plugged
    // in on entry and USB network changes while Bluetooth discovery is inactive.
    LaunchedEffect(versions, resumed) {
        if (!resumed || versions.isEmpty()) return@LaunchedEffect
        OpalLogStore.i("Projection", "installed iccoa=${versions[Id.ICCOA]} carplay=${versions[Id.CARPLAY]}")
        while (isActive) {
            val next = withContext(Dispatchers.IO) { vehicleUsb(context) }
            if (snapshot != next) {
                OpalLogStore.i("Projection", "usb $next")
                snapshot = next
                if (next.candidate(versions.keys) == null) handled = null
            }
            delay(3000)
        }
    }
    val candidate = snapshot?.candidate(versions.keys)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && enabled && candidate == Id.CARPLAY) connect(Id.CARPLAY)
        denied = !granted
    }
    if (denied) OpalText(if (zh) "请允许本地网络访问后重试 USB 网络连接。" else "Allow local network access to retry USB.")
    if (!enabled || !resumed || candidate == null || candidate == handled) return false
    val iccoa = candidate == Id.ICCOA
    OpalPortalDialog(modalKey = "vehicle-usb", onDismissRequest = { handled = candidate }) {
        Box(Modifier.fillMaxSize().background(OpalPalette.ScrimColor).padding(20.dp), contentAlignment = Alignment.Center) {
            MacGlassSectionCard(modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OpalText(if (iccoa) "ICCOA Carlink · USB" else "CarPlay · USB")
                    OpalText(if (iccoa) {
                        if (zh) "检测到 Carlink 配件。请在驻车时确认连接并允许 USB 访问。" else "Carlink accessory detected. Confirm while parked and allow USB access."
                    } else {
                        if (zh) "发现 USB 网络。确认连接的是车机，并已在 CarPlay 设置中填写车机 IP 后再继续。" else "USB network detected. Confirm this is your receiver and its IP is saved in CarPlay settings."
                    })
                    OpalButton(packText("ui.vehicle_usb_prompt.connect.747e67db", "Connect", "连接", zh), {
                        handled = candidate
                        if (!iccoa && Build.VERSION.SDK_INT >= 37) permission.launch("android.permission.ACCESS_LOCAL_NETWORK")
                        else connect(candidate)
                    }, Modifier.fillMaxWidth())
                    OpalButton(packText("ui.vehicle_usb_prompt.dismiss.4fc5bd38", "Dismiss", "暂不连接", zh), { handled = candidate }, filled = false)
                }
            }
        }
    }
    return true
}
