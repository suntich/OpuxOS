package io.github.lengsukq.opaldesk.ui

import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector.State
import io.github.lengsukq.opaldesk.plugins.ProjectionStatus

internal const val CARLINK_HINT = "ICCOA · "

/** An advertised service helps narrow the list; it is never proof of identity. */
internal fun projectionCandidates(devices: Map<String, String>, airplay: Boolean) =
    if (airplay) devices.entries.toList() else devices.entries.sortedByDescending { it.value.startsWith(CARLINK_HINT) }

internal fun carlinkCandidates(devices: Map<String, String>, remembered: (String) -> Boolean) =
    projectionCandidates(devices, airplay = false).partition { it.value.startsWith(CARLINK_HINT) || remembered(it.key) }

internal fun carlinkStep(status: ProjectionStatus, zh: Boolean): String {
    fun text(cn: String, en: String) = if (zh) cn else en
    return when (status.state) {
        State.CLOSED -> text("选择连接方式", "Connect a receiver")
        State.FAILED -> text("连接未完成", "Connection incomplete")
        State.SCANNING -> if (status.devices.isEmpty()) text("正在查找车机", "Searching for receivers")
            else text("核对并选择车机", "Choose your receiver")
        State.JOINING -> when (status.detail) {
            "GATT" -> text("正在与车机通信", "Contacting the receiver")
            "GATT · 2/2" -> text("正在重试蓝牙连接", "Retrying Bluetooth")
            "Wi-Fi" -> text("请允许加入车机 Wi-Fi", "Approve the Wi-Fi request")
            "USB" -> text("请允许访问 USB 配件", "Allow USB accessory access")
            else -> text("正在连接", "Connecting")
        }
        State.PAIRING -> text("输入车机上的六位码", "Enter the six-digit code")
        State.AUTHENTICATING -> text("正在验证车机身份", "Verifying the receiver")
        State.NEGOTIATING -> text("正在协商显示参数", "Preparing the display")
        State.STREAMING -> text("正在投屏", "Streaming")
        State.PAUSED -> text("投屏已暂停", "Projection paused")
    }
}

/** Do not render arbitrary plugin detail, network identifiers or pairing material. */
internal fun carlinkFailure(code: String, zh: Boolean): String {
    fun text(cn: String, en: String) = if (zh) cn else en
    projectionLinkFailureMessage(code, zh)?.let { return it }
    return when (code) {
        "permission", "foreground", "bluetooth" -> text("请在系统设置中允许附近设备和本地网络权限。",
            "Allow nearby devices and local network access in Android settings.")
        "ble_unavailable" -> text("此设备没有可用的蓝牙适配器，可尝试 USB 连接。",
            "No Bluetooth adapter available. Try USB instead.")
        "ble_disabled" -> text("请开启蓝牙，再回到这里查找车机。", "Turn on Bluetooth and search again.")
        "ble_location" -> text("此版本的 Android 需要开启系统定位才能查找蓝牙设备。",
            "This Android version needs Location enabled to scan for Bluetooth devices.")
        "ble_scan_6" -> text("系统暂时限制了频繁扫描，请稍后再试。",
            "Android is limiting frequent scans. Wait a moment before retrying.")
        "ble_scan", "ble_scan_1", "ble_scan_2", "ble_scan_3", "ble_scan_4", "ble_scan_5", "timeout_SCANNING" ->
            text("请在车机上打开 ICCOA 配对页，确认手机蓝牙已开启，再重新查找。",
                "Open ICCOA pairing on the receiver, enable Bluetooth on your phone, then search again.")
        "ble_connect", "ble_mtu" -> text("蓝牙连接未建立，请靠近车机并重开配对页。",
            "Bluetooth connection failed. Move closer and reopen pairing.")
        "pairing", "timeout_PAIRING" -> text("配对未完成，请重新连接并在两分钟内输入车机当前显示的六位码。",
            "Reconnect and enter the current six-digit code within two minutes.")
        "saved_pair" -> text("已保存的身份不可用。核实车机身份后，可从查找结果中忘记配对，再重新连接。",
            "Saved pairing unavailable. Verify the receiver before forgetting it in search results and pairing again.")
        "usb_not_found" -> text("手机尚未识别到 USB 配件。请开启车机的有线 CarLink，使用支持数据传输的线插入车机互联口。",
            "No USB accessory detected. Enable wired CarLink and plug a data cable into the receiver's projection port.")
        "usb_mismatch" -> text("已检测到 USB 配件，但未找到唯一的 ICCOA CarLink 配件，请检查车机互联模式。",
            "No unique ICCOA CarLink accessory found. Check the receiver's connection mode.")
        "usb_permission", "usb_timeout" -> text("请重新插线，并在手机上允许 USB 访问。",
            "Reconnect the cable and approve USB access on the phone.")
        "usb_open", "usb_accessory", "usb_mux", "usb_video" -> text("USB 数据通道中断，请检查数据线和车机互联口。",
            "USB data channel interrupted. Check the cable and projection port.")
        "p2p_setup" -> text("无法加入 Wi-Fi 直连群组。请检查手机 Wi-Fi 与车机热点模式。",
            "Could not join Wi-Fi Direct. Check phone Wi-Fi and receiver hotspot mode.")
        "wifi_request", "wifi_offer", "network_lost", "timeout_JOINING" ->
            text("车机网络连接未完成。请打开 Wi-Fi，允许系统连接请求并保持车机热点可用。",
                "Turn on Wi-Fi, accept the network request and keep the receiver hotspot available.")
        "timeout_NEGOTIATING", "negotiation_timeout", "rtsp" -> text("未能协商显示参数，请重开车机互联页后重试。",
            "Display negotiation failed. Reopen the receiver's projection page and retry.")
        "control_closed", "control_write", "link_lost", "write_timeout" ->
            text("车机通道已中断。请检查连接后重试。", "Receiver link interrupted. Check the connection and retry.")
        "plugin_api", "plugin_or_device" -> text("请确认引擎已激活，主应用与 CarLink 插件版本匹配。",
            "Check that the engine is active and install matching app and CarLink plugin versions.")
        "peer_closed" -> text("车机已结束投屏。", "The receiver ended projection.")
        "desktop_closed" -> text("桌面已断开，请检查引擎和其他投屏会话。",
            "Desktop disconnected. Check the engine and other sessions.")
        else -> text("请重开车机配对页后重试。若仍无法连接，请从「日志」提交反馈。",
            "Reopen receiver pairing and retry. If it still fails, send feedback from Logs.")
    }
}
