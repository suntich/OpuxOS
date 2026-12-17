package io.github.lengsukq.opaldesk.ui

private val BLE_STATUS = Regex(
    "(ble_(?:link|service_status|cccd_(?:request|callback)|write_(?:request|callback)))_(0|[1-9][0-9]{0,2}|u)"
)
private val BLE_OFFER = Regex("(ble_offer_timeout|wifi_offer)_c([ulnmpa])_w[udn][qa]_f(?:0|[1-9][0-9]{0,2})_([npir])")
private val IAP2_STATUS = Regex("iap2_(socket|link|identify|verify|handoff)_(permission|timeout|closed|interrupted|crypto|invalid|io|other)")

internal fun vehicleBluetoothFailureMessage(code: String, zh: Boolean): String? {
    iap2FailureMessage(code, zh)?.let { return it }
    iccoaOfferFailureMessage(code, zh)?.let { return it }
    fun text(cn: String, en: String) = if (zh) cn else en
    val status = BLE_STATUS.matchEntire(code)
    val number = status?.groupValues?.get(2)?.toIntOrNull()
    val reported = number?.let { packText("ui.vehicle_bluetooth_failure.status_arg1.862eadf3", " (status {arg1})", "（状态 {arg1}）", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(it))) }.orEmpty()
    return when (status?.groupValues?.get(1) ?: code) {
        "not_carlink" -> text("未能确认所选设备的 CarLink 蓝牙服务。请在车机打开 ICCOA 配对页，并核对设备名称后重试。",
            "Could not confirm the selected device’s CarLink Bluetooth service. Open ICCOA pairing on the receiver and check the device name.")
        "ble_link" -> text("车机蓝牙连接未建立或中断$reported。请重开车机配对页，确认所选设备后重试。",
            "The receiver Bluetooth link failed or was interrupted$reported. Reopen pairing and check the selected device.")
        "ble_services", "ble_services_timeout", "ble_service_status" ->
            text("未能读取车机蓝牙服务$reported。请重开车机配对页，再试一次。",
                "Could not read the receiver’s Bluetooth services$reported. Reopen the pairing screen and retry.")
        "ble_service_missing" -> text("已连接蓝牙，但找不到 ICCOA CarLink 服务。请确认选中的是车机，且车机已进入 ICCOA 配对模式。",
            "Bluetooth connected, but no ICCOA CarLink service was found. Check the selected receiver and its ICCOA pairing mode.")
        "ble_client_missing", "ble_reply_missing" -> text("已找到 CarLink 服务，但缺少发送请求或接收应答的通道。请确认车机已进入 ICCOA 配对模式。",
            "The CarLink service was found, but a request or response channel is missing. Check the receiver’s ICCOA pairing mode.")
        "ble_notify_local" -> text("手机未能开启车机蓝牙通知监听。请断开后重试。",
            "The phone could not enable Bluetooth notifications. Reconnect and retry.")
        "ble_subscribe", "ble_subscribe_timeout", "ble_cccd_request", "ble_cccd_callback" ->
            packText("ui.vehicle_bluetooth_failure.bluetooth_notification_setup_cccd_di.43ca4b2f", "Bluetooth notification setup (CCCD) did not complete{arg1}. If writing CCCD is enabled, try disabling it.", "未能完成车机蓝牙通知配置（CCCD）{arg1}。若已开启「写入车机蓝牙通知配置」，可先关闭后重试。", zh, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(reported)))
        "ble_write_unsupported" -> text("车机蓝牙通道不支持写入配对请求。请确认所选设备和车机配对模式。",
            "The receiver’s Bluetooth channel does not support writing a pairing request. Check the selected device and pairing mode.")
        "ble_write", "ble_write_request", "ble_write_callback" ->
            text("未能向车机发送蓝牙配对请求$reported。请重开车机配对页后重试。",
                "Could not send the Bluetooth pairing request$reported. Reopen the receiver’s pairing screen and retry.")
        else -> null
    }
}

private fun iccoaOfferFailureMessage(code: String, zh: Boolean): String? {
    fun text(cn: String, en: String) = if (zh) cn else en
    val offer = BLE_OFFER.matchEntire(code)
    if (code != "ble_offer_timeout" && offer == null) return null
    if (offer != null && offer.groupValues[1] == "wifi_offer") {
        return if (offer.groupValues[3] == "r")
            text("已收到车机网络信息，但未能发起网络连接。请重开车机配对页后重试。",
                "Receiver network details were received, but the network connection could not start. Reopen pairing and retry.")
        else text("未能读取完整有效的车机网络信息，尚未发起 Wi-Fi 连接。请重开车机配对页后重试。",
            "Could not read complete, valid receiver network details. Wi-Fi was not requested. Reopen pairing and retry.")
    }
    if (offer?.groupValues?.get(3) == "p") return text("只收到部分车机网络信息，等待剩余信息超时。请重开配对页后重试。",
        "Only part of the receiver’s network details arrived before the timeout. Reopen pairing and retry.")
    if (offer == null || offer.groupValues[2] == "l") return text(
        "等待车机发送网络信息超时。请重开配对页；若反复超时，可在插件设置开启「写入车机蓝牙通知配置（CCCD）」后重连。",
        "No network details received. Reopen pairing. If this repeats, enable CCCD in plugin settings and retry.")
    return text("等待车机发送网络信息超时，尚未发起 Wi-Fi 连接。请重开车机配对页后重试。",
        "No receiver network details arrived before the timeout. Wi-Fi was not requested. Reopen pairing and retry.")
}

private fun iap2FailureMessage(code: String, zh: Boolean): String? {
    fun text(cn: String, en: String) = if (zh) cn else en
    val match = IAP2_STATUS.matchEntire(code) ?: return null
    if (match.groupValues[2] == "permission") return text(
        "手机系统拒绝了蓝牙操作。请检查 OpalDesk 的「附近设备」权限后重试。",
        "Android refused a Bluetooth operation. Check OpalDesk’s Nearby devices permission and retry.")
    val stage = when (match.groupValues[1]) {
        "socket" -> packText("ui.vehicle_bluetooth_failure.bluetooth_data_channel.f3c8da19", "Bluetooth data channel", "蓝牙数据通道", zh)
        "link" -> packText("ui.vehicle_bluetooth_failure.iap2_link_negotiation.4b316377", "iAP2 link negotiation", "iAP2 链路协商", zh)
        "identify" -> packText("ui.vehicle_bluetooth_failure.iap2_receiver_identification.15fdbf03", "iAP2 receiver identification", "iAP2 车机识别", zh)
        "verify" -> packText("ui.vehicle_bluetooth_failure.iap2_receiver_verification.3827340e", "iAP2 receiver verification", "iAP2 车机验证", zh)
        else -> packText("ui.vehicle_bluetooth_failure.iap2_to_wi_fi_handoff.751bf917", "iAP2-to-Wi-Fi handoff", "iAP2 到 Wi-Fi 的切换", zh)
    }
    val result = when (match.groupValues[2]) {
        "closed" -> packText("ui.vehicle_bluetooth_failure.was_interrupted.b83b8f3d", " was interrupted", "时连接中断", zh)
        "timeout" -> packText("ui.vehicle_bluetooth_failure.timed_out.b9472401", " timed out", "超时", zh)
        else -> packText("ui.vehicle_bluetooth_failure.did_not_complete.b9eb741c", " did not complete", "未完成", zh)
    }
    return stage + result + text("。请在车机上重开无线 CarPlay 配对页后重试。",
        ". Reopen the receiver’s wireless CarPlay pairing screen and retry.")
}
