package io.github.lengsukq.opaldesk.plugins

import io.github.lengsukq.opaldesk.OfficialPluginState
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.protocol.RemoteStreamStatus

/** One registration for discovery, version lookup, installation and page presentation. */
internal data class OfficialPluginDescriptor(
    val key: Id,
    val titleZh: String,
    val titleEn: String,
    val descriptionZh: String,
    val descriptionEn: String,
    val updateBlocked: (OfficialPluginState, RemoteStreamStatus) -> Boolean,
    val removalBlocked: (OfficialPluginState) -> Boolean,
) {
    val id get() = key.value
    val maxDownloadBytes get() = key.maxDownloadBytes.toLong()
    val localOnly get() = key.localOnly
    fun supported(state: OfficialPluginState) = state[key].supported
    fun version(state: OfficialPluginState) = state[key].version
    fun bundled(state: OfficialPluginState) = state[key].bundled
    fun title(zh: Boolean) = if (zh) titleZh else titleEn
    fun description(zh: Boolean) = if (zh) descriptionZh else descriptionEn
    val releaseUrl: String get() = OfficialPluginDownloads.repositoryUrl(id)
    val legacyReleaseUrl: String get() = "https://github.com/lengsukq/OpalDesk/releases/download/plugins-$id/opaldesk-$id.oplugin"
}

internal object OfficialPluginCatalog {
    val entries = listOf(
        OfficialPluginDescriptor(Id.MOONLIGHT, "Moonlight", "Moonlight",
            "局域网串流协议与原生编解码扩展", "LAN streaming protocol and native extensions",
            { state, _ -> state.restartRequired }, { it.restartRequired }),
        OfficialPluginDescriptor(Id.IPV6, "公网远程控制 (IPv6)", "Public remote access (IPv6)",
            "公网连接、二维码配对及动态域名", "Public access, QR pairing and dynamic DNS",
            { _, remote -> remote.isPublicIpv6Enabled }, { false }),
        OfficialPluginDescriptor(Id.CARPLAY, "CarPlay（实验）", "CarPlay (experimental)",
            "已配对的蓝牙车机或 USB 网络，需要车机授权", "Bonded Bluetooth or USB network, receiver authorization required",
            { _, _ -> false }, { false }),
        OfficialPluginDescriptor(Id.ICCOA, "ICCOA Carlink（实验）", "ICCOA Carlink (experimental)",
            "通过车机热点或 USB 连接独立桌面", "Independent desktop over head unit Wi-Fi or USB",
            { _, _ -> false }, { false }),
        OfficialPluginDescriptor(Id.AIRPLAY, "AirPlay 投屏（实验）", "AirPlay (experimental)",
            "局域网自动发现 Apple TV、Mac 及兼容 AirPlay / 乐播接收端",
            "LAN discovery for Apple TV, Mac and compatible AirPlay / HappyCast receivers",
            { _, _ -> false }, { false }),
    )
    private val byId = entries.associateBy { it.id }.also { require(it.size == entries.size) }
    fun find(id: String): OfficialPluginDescriptor? = byId[id]
}
