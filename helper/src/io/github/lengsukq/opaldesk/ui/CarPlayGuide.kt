package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionStatus

private val trustDetails = Regex("trust:(?:[0-9a-f]{32}:([0-9a-f]{64}):(.{1,48})|([0-9a-f]{64}))")
internal data class CarPlayTrust(val fingerprint: String, val label: String)

/** Never turn a truncated trust challenge into a PIN prompt, or render its approval token. */
internal fun carPlayTrust(detail: String): CarPlayTrust? {
    val fields = trustDetails.matchEntire(detail)?.groupValues ?: return null
    val label = fields[2]
    if (label.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
    return CarPlayTrust(fields[1].ifEmpty { fields[3] }, label)
}

internal fun carPlayFailure(code: String, zh: Boolean): String {
    fun text(cn: String, en: String) = if (zh) cn else en
    projectionLinkFailureMessage(code, zh)?.let { return it }
    return when (code) {
        "permission", "foreground", "bluetooth" -> text(
            "请开启蓝牙，并在系统设置中允许 OpalDesk 访问附近设备和本地网络。",
            "Turn on Bluetooth and allow nearby devices and local network access in Settings.")
        "bond_required", "timeout_SCANNING" -> text("请先在系统蓝牙配对车机，回到这里重新查找。",
            "Pair the receiver in Bluetooth settings, then search again.")
        "certificate_required", "certificate_peer" -> text("请核对高级设置中的证书指纹和车机蓝牙地址。",
            "Check the certificate fingerprint and receiver Bluetooth address in advanced settings.")
        "certificate_changed" -> text("车机证书已变化，连接已阻止。请核实设备身份，确认车机已重置后再忘记配对。",
            "Certificate changed. Connection blocked. Verify the receiver was reset before forgetting its identity.")
        "certificate_mismatch" -> text("车机证书与可信指纹不符，已阻止连接。请核实设备身份。",
            "The certificate does not match the trusted pin. Connection blocked. Check the receiver identity.")
        "certificate_algorithm" -> text("车机签名算法暂不支持或与高级设置不符。",
            "The signature profile is unsupported or differs from your advanced settings.")
        "timeout_PAIRING" -> text("确认超时。请重新连接，并留意车机和手机上的提示。",
            "Pairing timed out. Reconnect and check the prompts on both screens.")
        "usb_network", "wired_address" -> text("未找到匹配的 USB 网络。请确认系统已识别数据网络，必要时在高级设置填写车机 IP。",
            "No matching USB network. Check that Android sees a data network, or specify the receiver IP in advanced settings.")
        "wifi_offer", "iap2_wifi_wait" -> text("未收到可用的车机热点信息。请打开车机的无线 CarPlay 配对页并重试。",
            "No usable Wi-Fi details received. Reopen wireless CarPlay pairing on the receiver and retry.")
        "wifi_request", "timeout_JOINING" -> text("请开启 Wi-Fi，重新连接并允许系统提示的车机网络请求。",
            "Turn on Wi-Fi, reconnect and approve the receiver network request.")
        "network_lost", "network_required", "link_lost" -> text("车机连接已中断。请检查车机网络后重连。",
            "The link was lost. Check the receiver network and reconnect.")
        "airplay_port" -> text("高级设置中的端口需为 1024 至 65535 的数字。",
            "Use an AirPlay port between 1024 and 65535 in advanced settings.")
        "airplay_connect", "timeout_NEGOTIATING" -> text("未能接通车机的 AirPlay 服务。请核对车机模式与服务端口。",
            "Could not reach the receiver’s AirPlay service. Check its mode and port.")
        "airplay_identity" -> text("AirPlay 身份验证失败，连接已阻止。请核对车机及配对信息。",
            "AirPlay authentication failed. Connection blocked. Check the receiver and pairing details.")
        "airplay_media", "desktop_closed" -> text("桌面投屏未建立或已中断。请检查引擎及其他投屏会话。",
            "The desktop session failed or ended. Check the engine and other active sessions.")
        "airplay" -> text("AirPlay 会话未建立。请检查车机服务和配对状态。",
            "AirPlay could not start. Check the receiver service and pairing status.")
        "plugin_api", "plugin_or_device" -> text("请确认已激活引擎，并将主应用和 CarPlay 插件更新到匹配的版本。",
            "Check the engine and install matching versions of the app and CarPlay plugin.")
        "saved_pair" -> text("已保存的身份不可用。请核实车机身份后忘记配对，再重新连接。",
            "Saved identity unavailable. Check the receiver before forgetting and pairing again.")
        "peer_closed" -> text("车机已结束投屏。", "The receiver ended projection.")
        else -> text("未完成连接。请重开车机配对页。若仍失败，请在日志页提交反馈。",
            "Connection incomplete. Reopen receiver pairing. If it persists, send feedback from Logs.")
    }
}

internal fun carPlayStep(status: ProjectionStatus, zh: Boolean): String {
    fun text(cn: String, en: String) = if (zh) cn else en
    return when (status.state) {
        State.SCANNING -> when {
            status.devices.isEmpty() -> text("正在查找车机", "Searching for receivers")
            else -> text("选择车机", "Choose a receiver")
        }
        State.JOINING -> when (status.detail) {
            "RFCOMM" -> text("正在建立蓝牙通道", "Connecting over Bluetooth")
            "Wi-Fi" -> text("请允许加入车机 Wi-Fi", "Approve the receiver Wi-Fi request")
            "USB" -> text("正在查找 USB 网络", "Looking for a USB network")
            "AirPlay" -> text("正在查找 AirPlay 服务", "Looking for AirPlay")
            else -> text("正在连接", "Connecting")
        }
        State.AUTHENTICATING -> when (status.detail) {
            "iAP2" -> text("正在识别并验证车机", "Checking receiver identity")
            "Wi-Fi" -> text("等待车机发送热点信息", "Waiting for Wi-Fi details")
            else -> text("正在验证 AirPlay 身份", "Verifying AirPlay identity")
        }
        State.PAIRING -> if (status.detail.startsWith("trust:")) text("核对车机身份", "Check receiver identity")
            else text("输入车机配对码", "Enter the receiver code")
        State.NEGOTIATING -> text("正在协商显示参数", "Negotiating display")
        State.STREAMING -> text("正在投屏", "Projecting")
        State.PAUSED -> text("投屏已暂停", "Projection paused")
        State.FAILED -> text("连接未完成", "Connection incomplete")
        State.CLOSED -> text("连接车机", "Connect a receiver")
    }
}
