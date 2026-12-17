package io.github.lengsukq.opaldesk.extensions.airplay

import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Choice
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Kind
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.PluginSettings.Option
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionProvider
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionResources
import io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionSession
import java.util.function.Consumer

/**
 * Official OpalDesk AirPlay projection plugin Daemon entry (Host API 3).
 * Exposes configurable video/audio/pairing settings and creates an exclusive AirPlayDesktop session.
 */
class AirPlayExtensionImpl : ProjectionProvider {
    override fun apiVersion(): Int = 3

    override fun create(
        resources: ProjectionProvider.Resources,
        profile: ProjectionResources.VideoProfile,
        media: ParcelFileDescriptor,
        control: ParcelFileDescriptor,
        settings: Map<String, String>,
        drained: Consumer<ProjectionSession>,
    ): ProjectionProvider.Session = AirPlayDesktop(resources, profile, media, control, settings, drained)

    override fun settings(): PluginSettings = PluginSettings(
        listOf(
            Option(
                "manual_host",
                Kind.INPUT,
                "手动接收端地址（选填）",
                "Manual receiver address (optional)",
                "mDNS 组播被隔离时可直接填写 IP 或 IP:端口（默认 7000）",
                "Enter IP or IP:port (default 7000) when LAN mDNS discovery is blocked",
                "",
                emptyList(),
                0,
                64,
                0,
            ),
            Option(
                "resolution",
                Kind.SELECT,
                "目标分辨率",
                "Target resolution",
                "自动模式根据接收端 /info 能力自适应，未知时使用 1080p",
                "Auto adapts to receiver /info display capabilities (default 1080p)",
                "auto",
                listOf(
                    Choice("auto", "自动（接收端自适应）", "Auto (receiver adaptive)"),
                    Choice("1080p", "1920 × 1080 (1080p)", "1920 × 1080 (1080p)"),
                    Choice("720p", "1280 × 720 (720p)", "1280 × 720 (720p)"),
                    Choice("1440p", "2560 × 1440 (2K)", "2560 × 1440 (1440p)"),
                ),
                0,
                0,
                0,
            ),
            Option(
                "fps",
                Kind.SELECT,
                "目标帧率",
                "Target frame rate",
                "自动模式遵循接收端 maxFPS（最高 60fps）",
                "Auto follows receiver maxFPS (up to 60fps)",
                "60",
                listOf(
                    Choice("60", "60 FPS", "60 FPS"),
                    Choice("30", "30 FPS", "30 FPS"),
                ),
                0,
                0,
                0,
            ),
            Option(
                "bitrate",
                Kind.SLIDER,
                "视频码率 (Mbps)",
                "Video bitrate (Mbps)",
                "默认 16 Mbps，网络拥塞时自动降码率",
                "Default 16 Mbps with automatic congestion backoff",
                "16",
                emptyList(),
                4,
                24,
                2,
            ),
            Option(
                "pairing_mode",
                Kind.SELECT,
                "配对与加密模式",
                "Pairing & encryption",
                "优先验证已配对的设备。首次连接可临时加密配对，或输入接收端 PIN。",
                "Saved identities are always verified. New receivers use encrypted transient or PIN pairing.",
                "auto",
                listOf(
                    Choice("auto", "自动（推荐）", "Automatic (recommended)"),
                    Choice("pin", "强制 HAP PIN 配对", "Force HAP PIN pairing"),
                    Choice("transient", "仅临时加密配对", "Encrypted transient pairing only"),
                ),
                0,
                0,
                0,
            ),
            Option(
                "audio",
                Kind.SWITCH,
                "桌面应用声音",
                "Desktop audio",
                "将虚拟桌面应用音频通过 48kHz PCM 发送到 AirPlay 接收端",
                "Stream desktop app audio as 48 kHz PCM to the AirPlay receiver",
                "true",
                emptyList(),
                0,
                0,
                0,
            ),
        ),
    )
}
